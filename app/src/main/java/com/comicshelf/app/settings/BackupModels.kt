package com.comicshelf.app.settings

import com.comicshelf.app.reader.OcrBackend
import com.comicshelf.app.reader.OcrModels
import com.comicshelf.app.util.AppContextHolder
import com.comicshelf.app.util.SystemDocument
import java.io.File

/** Public model paths remain unchanged; app-private files and SAF grants become portable files. */
internal object BackupModels {
    data class Prepared(val settings: String, val files: Map<String, File>)

    fun prepare(scratch: File): Prepared {
        val app = AppContextHolder.app
        val values = linkedMapOf<String, String>()
        File(app.filesDir, "data/config.ini").forEachLine(Charsets.UTF_8) { line ->
            if (!line.startsWith('#') && '=' in line) values[line.substringBefore('=')] = line.substringAfter('=')
        }
        for (backend in listOf(OcrBackend.NPU, OcrBackend.VULKAN)) {
            val key = OcrModels.settingKey(backend)
            if (values[key].isNullOrBlank()) OcrModels.find(backend)?.let { values[key] = it.absolutePath }
        }
        if (values["ctbd_model_dir"].isNullOrBlank()) {
            app.getExternalFilesDir(null)?.resolve("ctbd")?.takeIf { File(it, "ctbd_ctx.bin").isFile }
                ?.let { values["ctbd_model_dir"] = it.absolutePath }
        }
        val attachments = linkedMapOf<String, File>()
        val privateRoots = listOfNotNull(app.filesDir, app.cacheDir, app.getExternalFilesDir(null)).map { it.canonicalFile }
        try {
            for (key in listOf("llm_local_path", "vl_model_dir", "ocr_ncnn_dir", "ctbd_model_dir")) {
                val location = values[key]?.takeIf { it.isNotBlank() } ?: continue
                if (SystemDocument.isDocument(location)) {
                    val target = File(scratch, "$key.gguf")
                    SystemDocument.withFile(location) { it.copyTo(target, overwrite = true) }
                    val path = "$key/model.gguf"
                    attachments["data/models/$path"] = target
                    values[key] = "@backup-models/$path"
                } else {
                    val source = File(location).canonicalFile
                    if (privateRoots.none { source.absolutePath.startsWith(it.absolutePath + "/") }) continue
                    require(source.exists()) { "模型路径不可读：$key" }
                    if (source.isDirectory) {
                        source.walkTopDown().filter { it.isFile }.forEach {
                            attachments["data/models/$key/${it.relativeTo(source).invariantSeparatorsPath}"] = it
                        }
                        values[key] = "@backup-models/$key"
                    } else {
                        attachments["data/models/$key/${source.name}"] = source
                        values[key] = "@backup-models/$key/${source.name}"
                    }
                }
            }
        } catch (e: Exception) {
            scratch.deleteRecursively()
            throw e
        }
        return Prepared(values.entries.joinToString("\n") { "${it.key}=${it.value}" }, attachments)
    }
}
