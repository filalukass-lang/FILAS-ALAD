package com.alad.app.offline

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.security.MessageDigest

private const val MIN_VOXNEXUS_TRANSLATION_BYTES = 300L * 1024L * 1024L
private const val MIN_ONNX_MODEL_FILE_BYTES = 64L * 1024L
private const val MIN_ZIPFORMER_ENCODER_BYTES = 100L * 1024L * 1024L
private const val MIN_CHUNKED_ZIPFORMER_ENCODER_BYTES = 60L * 1024L * 1024L
private const val MIN_TOKEN_FILE_BYTES = 1024L

/** Private, user-imported offline model storage. No model is bundled or downloaded by VOXO. */
class OfflineModelStore(context: Context) {
    private val appContext = context.applicationContext
    private val root = File(appContext.filesDir, "voxo-offline-models")

    init {
        // Remove obsolete offline assets from older VOXO builds. English now uses
        // the larger streaming Zipformer; Russian uses Whisper Base.
        runCatching { File(root, "EuroLLM-1.7B-Instruct-Q4_K_M.gguf").delete() }
        runCatching {
            listOf(
                "vosk-en", "vosk-ru",
                "vosk-en.importing", "vosk-ru.importing",
                "vosk-en.ready", "vosk-ru.ready"
            ).forEach { File(root, it).deleteRecursively() }
        }
    }

    val translationModel: File get() = File(root, "VoxNexus-MT-0.6B-Q4_0.gguf")
    val englishAsrDir: File get() = File(root, "asr-vox-nexus-en")
    val russianAsrDir: File get() = File(root, "asr-whisper-base-ru")

    fun hasTranslationModel(): Boolean =
        translationModel.isFile && translationModel.length() >= MIN_VOXNEXUS_TRANSLATION_BYTES

    private fun isUsableAsrFile(file: File): Boolean {
        val minimumBytes = if (file.extension.equals("onnx", ignoreCase = true)) {
            MIN_ONNX_MODEL_FILE_BYTES
        } else {
            MIN_TOKEN_FILE_BYTES
        }
        return file.isFile && file.length() >= minimumBytes
    }

    fun hasVoxNexusEnglishAsr(): Boolean {
        val encoder = File(englishAsrDir, "encoder.onnx")
        return encoder.isFile &&
            encoder.length() >= MIN_ZIPFORMER_ENCODER_BYTES &&
            listOf("decoder.onnx", "joiner.onnx", "tokens.txt")
                .all { isUsableAsrFile(File(englishAsrDir, it)) }
    }

    fun hasWhisperRussianAsr(): Boolean =
        listOf("base-encoder.int8.onnx", "base-decoder.int8.onnx", "base-tokens.txt")
            .all { isUsableAsrFile(File(russianAsrDir, it)) }

    /** Human-readable inventory with stable short SHA-256 identifiers for the UI. */
    fun statusReport(sourceLanguage: String? = null): String {
        fun describe(label: String, ready: Boolean, files: List<File>): String {
            if (!ready) return "$label: NOT INSTALLED"
            val total = files.sumOf { it.length() }
            val digest = MessageDigest.getInstance("SHA-256")
            files.sortedBy { it.name }.forEach { file ->
                digest.update(file.name.toByteArray(Charsets.UTF_8))
                file.inputStream().use { input ->
                    val buffer = ByteArray(64 * 1024)
                    while (true) {
                        val count = input.read(buffer)
                        if (count < 0) break
                        digest.update(buffer, 0, count)
                    }
                }
            }
            val id = digest.digest().take(6).joinToString("") { "%02x".format(it) }
            val mib = total / (1024.0 * 1024.0)
            return "$label: READY · %.1f MiB · ID %s".format(java.util.Locale.US, mib, id)
        }
        val enFiles = listOf("encoder.onnx", "decoder.onnx", "joiner.onnx", "tokens.txt")
            .map { File(englishAsrDir, it) }
        val ruFiles = listOf("base-encoder.int8.onnx", "base-decoder.int8.onnx", "base-tokens.txt")
            .map { File(russianAsrDir, it) }
        val rows = mutableListOf(
            describe("VoxNexus MT", hasTranslationModel(), listOf(translationModel))
        )
        if (sourceLanguage == null || sourceLanguage == "en") {
            rows += describe("English Zipformer ASR", hasVoxNexusEnglishAsr(), enFiles)
        }
        if (sourceLanguage == null || sourceLanguage == "ru") {
            rows += describe("Russian Whisper Base", hasWhisperRussianAsr(), ruFiles)
        }
        return rows.joinToString("\n")
    }

    suspend fun importTranslationModel(uri: Uri): File = withContext(Dispatchers.IO) {
        root.mkdirs()
        val temp = File(root, "translation.importing")
        appContext.contentResolver.openInputStream(uri)?.use { input ->
            FileOutputStream(temp).use { output -> input.copyTo(output, 1024 * 1024) }
        } ?: error("The selected model file cannot be opened.")
        require(temp.length() >= MIN_VOXNEXUS_TRANSLATION_BYTES) {
            "The VoxNexus Q4_0 model is incomplete or too small (expected at least 300 MiB)."
        }
        temp.inputStream().use { input ->
            val magic = ByteArray(4)
            require(input.read(magic) == 4 && magic.contentEquals(byteArrayOf(0x47, 0x47, 0x55, 0x46))) {
                "This is not a valid GGUF model."
            }
        }
        if (!temp.renameTo(translationModel)) {
            temp.copyTo(translationModel, overwrite = true)
            temp.delete()
        }
        translationModel
    }


    /**
     * Imports official Sherpa-ONNX English streaming Zipformer archives.
     * Supports both the older 2023-06-21 filenames and the newer
     * 2023-06-26 chunk-16-left-128 filenames. Normalize either archive to
     * the stable internal names consumed by StreamingEnglish.
     */
    suspend fun importVoxNexusEnglishAsr(uris: List<Uri>): File {
        val legacy = setOf(
            "encoder-epoch-99-avg-1.int8.onnx",
            "decoder-epoch-99-avg-1.onnx",
            "joiner-epoch-99-avg-1.int8.onnx",
            "tokens.txt"
        )
        val chunked = setOf(
            "encoder-epoch-99-avg-1-chunk-16-left-128.int8.onnx",
            "decoder-epoch-99-avg-1-chunk-16-left-128.onnx",
            "joiner-epoch-99-avg-1-chunk-16-left-128.int8.onnx",
            "tokens.txt"
        )
        val selectedNames = uris.map { uri ->
            appContext.contentResolver.query(
                uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null
            )?.use { cursor ->
                if (cursor.moveToFirst()) cursor.getString(0) else null
            } ?: uri.lastPathSegment?.substringAfterLast('/')
                ?: error("Cannot read selected model filename.")
        }.toSet()
        val required = when {
            selectedNames == legacy -> legacy
            selectedNames == chunked -> chunked
            else -> error(
                "Wrong Zipformer files. Select either the complete 2023-06-21 set or the complete 2023-06-26 set, including tokens.txt."
            )
        }
        val mapping = required.associateWith { name ->
            when {
                name.startsWith("encoder-") -> "encoder.onnx"
                name.startsWith("decoder-") -> "decoder.onnx"
                name.startsWith("joiner-") -> "joiner.onnx"
                name == "tokens.txt" -> "tokens.txt"
                else -> error("Unsupported Zipformer file: $name")
            }
        }
        val minimumEncoderBytes = if (required == chunked) {
            MIN_CHUNKED_ZIPFORMER_ENCODER_BYTES
        } else {
            MIN_ZIPFORMER_ENCODER_BYTES
        }
        return importAsrFiles(
            uris,
            englishAsrDir,
            required,
            mapping,
            minimumEncoderBytes
        )
    }

    /**
     * Imports the multilingual Whisper Base INT8 encoder/decoder and token table.
     * Select base-encoder.int8.onnx, base-decoder.int8.onnx and base-tokens.txt together.
     */
    suspend fun importWhisperRussianAsr(uris: List<Uri>): File =
        importAsrFiles(uris, russianAsrDir, setOf("base-encoder.int8.onnx", "base-decoder.int8.onnx", "base-tokens.txt"))

    private suspend fun importAsrFiles(
        uris: List<Uri>,
        destination: File,
        requiredFiles: Set<String>,
        normalizedNames: Map<String, String> = requiredFiles.associateWith { it },
        minimumEncoderBytes: Long? = null
    ): File = withContext(Dispatchers.IO) {
        require(uris.size >= requiredFiles.size) { "Select all ${requiredFiles.size} model files at once." }
        root.mkdirs()
        val staging = File(root, destination.name + ".importing")
        staging.deleteRecursively()
        staging.mkdirs()
        try {
            val imported = mutableSetOf<String>()
            for (uri in uris) {
                val name = appContext.contentResolver.query(
                    uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null
                )?.use { cursor ->
                    if (cursor.moveToFirst()) cursor.getString(0) else null
                } ?: uri.lastPathSegment?.substringAfterLast('/') ?: error("Cannot read selected model filename.")
                require(name in requiredFiles) { "Unexpected model file: $name" }
                val outputName = normalizedNames[name]
                    ?: error("No internal filename mapping exists for $name.")
                val output = File(staging, outputName)
                appContext.contentResolver.openInputStream(uri)?.use { input ->
                    FileOutputStream(output).use { stream -> input.copyTo(stream, 1024 * 1024) }
                } ?: error("Cannot read model file $name.")
                val minimumBytes = when {
                    name.startsWith("encoder-") && name.endsWith(".onnx", ignoreCase = true) ->
                        minimumEncoderBytes ?: MIN_ZIPFORMER_ENCODER_BYTES
                    name.endsWith(".onnx", ignoreCase = true) ->
                        MIN_ONNX_MODEL_FILE_BYTES
                    else -> MIN_TOKEN_FILE_BYTES
                }
                require(output.length() >= minimumBytes) {
                    "Model file $name is incomplete or unexpectedly small."
                }
                imported += name
            }
            val missing = requiredFiles - imported
            require(missing.isEmpty()) { "Missing model files: ${missing.joinToString()}" }
            installStagedDirectory(staging, destination)
            destination
        } catch (e: Exception) {
            staging.deleteRecursively()
            throw e
        }
    }

    /**
     * Replace an installed ASR directory only after every new file has passed validation.
     * If the final rename fails, restore the previous working model.
     */
    private fun installStagedDirectory(staging: File, destination: File) {
        val backup = File(root, "${destination.name}.previous")
        backup.deleteRecursively()
        if (destination.exists()) {
            check(destination.renameTo(backup)) {
                "Could not protect the currently installed ASR model."
            }
        }
        if (!staging.renameTo(destination)) {
            if (backup.exists()) {
                check(backup.renameTo(destination)) {
                    "New model installation failed; the previous model remains in ${backup.name}."
                }
            }
            error("Could not finish installing the ASR model.")
        }
        backup.deleteRecursively()
    }


}
