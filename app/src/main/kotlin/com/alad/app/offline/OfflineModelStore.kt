package com.alad.app.offline

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.security.MessageDigest
import java.util.zip.ZipInputStream

private const val MIN_VOXNEXUS_TRANSLATION_BYTES = 300L * 1024L * 1024L
private const val MIN_EUROLLM_BYTES = 500L * 1024L * 1024L
private const val MIN_ONNX_MODEL_FILE_BYTES = 64L * 1024L
private const val MIN_TOKEN_FILE_BYTES = 1024L

/** Private, user-imported offline model storage. No model is bundled or downloaded by VOXO. */
class OfflineModelStore(context: Context) {
    private val appContext = context.applicationContext
    private val root = File(appContext.filesDir, "voxo-offline-models")
    val translationModel: File get() = File(root, "VoxNexus-MT-0.6B-Q4_0.gguf")
    val euroLlmModel: File get() = File(root, "EuroLLM-1.7B-Instruct-Q4_K_M.gguf")
    val englishAsrDir: File get() = File(root, "asr-vox-nexus-en")
    val russianAsrDir: File get() = File(root, "asr-whisper-base-ru")

    fun speechModel(language: String): File = File(root, "vosk-$language")

    fun hasTranslationModel(): Boolean =
        translationModel.isFile && translationModel.length() >= MIN_VOXNEXUS_TRANSLATION_BYTES

    fun hasEuroLlmModel(): Boolean =
        euroLlmModel.isFile && euroLlmModel.length() >= MIN_EUROLLM_BYTES

    private fun isUsableAsrFile(file: File): Boolean {
        val minimumBytes = if (file.extension.equals("onnx", ignoreCase = true)) {
            MIN_ONNX_MODEL_FILE_BYTES
        } else {
            MIN_TOKEN_FILE_BYTES
        }
        return file.isFile && file.length() >= minimumBytes
    }

    fun hasVoxNexusEnglishAsr(): Boolean =
        listOf("encoder.onnx", "decoder.onnx", "joiner.onnx", "tokens.txt")
            .all { isUsableAsrFile(File(englishAsrDir, it)) }

    fun hasWhisperRussianAsr(): Boolean =
        listOf("base-encoder.int8.onnx", "base-decoder.int8.onnx", "base-tokens.txt")
            .all { isUsableAsrFile(File(russianAsrDir, it)) }

    fun hasSpeechModel(language: String): Boolean =
        language in setOf("en", "ru") && File(speechModel(language), "conf/model.conf").isFile

    /** Human-readable inventory with stable short SHA-256 identifiers for the UI. */
    fun statusReport(): String {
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
        val voskEn = speechModel("en").walkTopDown().filter { it.isFile }.toList()
        val voskRu = speechModel("ru").walkTopDown().filter { it.isFile }.toList()
        return listOf(
            describe("VoxNexus MT", hasTranslationModel(), listOf(translationModel)),
            describe("EuroLLM", hasEuroLlmModel(), listOf(euroLlmModel)),
            describe("English Zipformer ASR", hasVoxNexusEnglishAsr(), enFiles),
            describe("Russian Whisper Base", hasWhisperRussianAsr(), ruFiles),
            describe("Legacy Vosk EN", hasSpeechModel("en"), voskEn),
            describe("Legacy Vosk RU", hasSpeechModel("ru"), voskRu)
        ).joinToString("\n")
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


    suspend fun importEuroLlmModel(uri: Uri): File = withContext(Dispatchers.IO) {
        importGguf(uri, euroLlmModel, MIN_EUROLLM_BYTES)
    }

    /**
     * Imports the official sherpa-onnx streaming Zipformer English model
     * (2023-06-21). The upstream release uses versioned filenames; normalize
     * them to the stable internal names consumed by StreamingEnglish.
     *
     * Select encoder-epoch-99-avg-1.int8.onnx, decoder-epoch-99-avg-1.onnx,
     * joiner-epoch-99-avg-1.int8.onnx and tokens.txt together.
     */
    suspend fun importVoxNexusEnglishAsr(uris: List<Uri>): File =
        importAsrFiles(
            uris,
            englishAsrDir,
            setOf(
                "encoder-epoch-99-avg-1.int8.onnx",
                "decoder-epoch-99-avg-1.onnx",
                "joiner-epoch-99-avg-1.int8.onnx",
                "tokens.txt"
            ),
            mapOf(
                "encoder-epoch-99-avg-1.int8.onnx" to "encoder.onnx",
                "decoder-epoch-99-avg-1.onnx" to "decoder.onnx",
                "joiner-epoch-99-avg-1.int8.onnx" to "joiner.onnx",
                "tokens.txt" to "tokens.txt"
            )
        )

    /**
     * Imports the multilingual Whisper Base INT8 encoder/decoder and token table.
     * Select base-encoder.int8.onnx, base-decoder.int8.onnx and base-tokens.txt together.
     */
    suspend fun importWhisperRussianAsr(uris: List<Uri>): File =
        importAsrFiles(uris, russianAsrDir, setOf("base-encoder.int8.onnx", "base-decoder.int8.onnx", "base-tokens.txt"))

    private suspend fun importGguf(uri: Uri, destination: File, minimumBytes: Long): File {
        root.mkdirs()
        val temp = File(root, destination.name + ".importing")
        appContext.contentResolver.openInputStream(uri)?.use { input ->
            FileOutputStream(temp).use { output -> input.copyTo(output, 1024 * 1024) }
        } ?: error("The selected model file cannot be opened.")
        require(temp.length() >= minimumBytes) { "The GGUF file is too small to be a valid model." }
        temp.inputStream().use { input ->
            val magic = ByteArray(4)
            require(input.read(magic) == 4 && magic.contentEquals(byteArrayOf(0x47, 0x47, 0x55, 0x46))) {
                "This is not a valid GGUF model."
            }
        }
        check(temp.renameTo(destination) || run {
            temp.copyTo(destination, overwrite = true)
            temp.delete()
        }) { "Could not install the GGUF model." }
        return destination
    }

    private suspend fun importAsrFiles(
        uris: List<Uri>,
        destination: File,
        requiredFiles: Set<String>,
        normalizedNames: Map<String, String> = requiredFiles.associateWith { it }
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
                val minimumBytes = if (name.endsWith(".onnx", ignoreCase = true)) {
                    MIN_ONNX_MODEL_FILE_BYTES
                } else {
                    MIN_TOKEN_FILE_BYTES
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

    suspend fun importSpeechModel(uri: Uri, language: String): File = withContext(Dispatchers.IO) {
        require(language == "en" || language == "ru") { "Only English and Russian Vosk models are supported." }
        root.mkdirs()
        val destination = File(root, "vosk-$language")
        val staging = File(root, "vosk-$language.importing")
        staging.deleteRecursively()
        staging.mkdirs()
        var extractedBytes = 0L
        try {
            val stream = appContext.contentResolver.openInputStream(uri)
                ?: error("The selected speech model archive cannot be opened.")
            stream.use { raw ->
                ZipInputStream(raw).use { zip ->
                    while (true) {
                        val entry = zip.nextEntry ?: break
                        val relative = entry.name.replace('\\', '/').trimStart('/')
                        require(relative.isNotBlank() && relative.split('/').none { it == ".." }) {
                            "Unsafe path in model archive."
                        }
                        val output = File(staging, relative).canonicalFile
                        require(output.path.startsWith(staging.canonicalPath + File.separator)) {
                            "Unsafe path in model archive."
                        }
                        if (entry.isDirectory) {
                            output.mkdirs()
                        } else {
                            output.parentFile?.mkdirs()
                            FileOutputStream(output).use { out ->
                                val buffer = ByteArray(64 * 1024)
                                while (true) {
                                    val count = zip.read(buffer)
                                    if (count < 0) break
                                    extractedBytes += count
                                    require(extractedBytes <= 700L * 1024L * 1024L) {
                                        "Speech model archive is larger than the 700 MB safety limit."
                                    }
                                    out.write(buffer, 0, count)
                                }
                            }
                        }
                        zip.closeEntry()
                    }
                }
            }
            val modelRoot = findModelRoot(staging)
                ?: error("The archive does not contain a valid Vosk model (missing conf/model.conf or am/final.mdl).")
            val normalized = File(root, "vosk-$language.ready")
            normalized.deleteRecursively()
            if (modelRoot == staging) {
                if (!staging.renameTo(normalized)) {
                    staging.copyRecursively(normalized, overwrite = true)
                    staging.deleteRecursively()
                }
            } else {
                modelRoot.copyRecursively(normalized, overwrite = true)
            }
            destination.deleteRecursively()
            check(normalized.renameTo(destination)) { "Could not finish installing the speech model." }
            destination
        } catch (e: Exception) {
            staging.deleteRecursively()
            throw e
        }
    }

    private fun findModelRoot(folder: File): File? {
        if (File(folder, "conf/model.conf").isFile && File(folder, "am/final.mdl").isFile) return folder
        return folder.walkTopDown().maxDepth(4).firstOrNull {
            it.isDirectory && File(it, "conf/model.conf").isFile && File(it, "am/final.mdl").isFile
        }
    }
}
