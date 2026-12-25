package com.alad.app.offline

import android.content.Context
import android.net.Uri
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.util.zip.ZipInputStream

/** Private, user-imported offline model storage. No model is bundled or downloaded by VOXO. */
class OfflineModelStore(context: Context) {
    private val appContext = context.applicationContext
    private val root = File(appContext.filesDir, "voxo-offline-models")
    val translationModel: File get() = File(root, "VoxNexus-MT-0.6B-Q4_0.gguf")

    fun speechModel(language: String): File = File(root, "vosk-$language")

    fun hasTranslationModel(): Boolean = translationModel.isFile && translationModel.length() > 1024L * 1024L
    fun hasSpeechModel(language: String): Boolean =
        language in setOf("en", "ru") && File(speechModel(language), "conf/model.conf").isFile

    suspend fun importTranslationModel(uri: Uri): File = withContext(Dispatchers.IO) {
        root.mkdirs()
        val temp = File(root, "translation.importing")
        appContext.contentResolver.openInputStream(uri)?.use { input ->
            FileOutputStream(temp).use { output -> input.copyTo(output, 1024 * 1024) }
        } ?: error("The selected model file cannot be opened.")
        require(temp.length() > 100L * 1024L * 1024L) { "The GGUF model file is unexpectedly small." }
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
