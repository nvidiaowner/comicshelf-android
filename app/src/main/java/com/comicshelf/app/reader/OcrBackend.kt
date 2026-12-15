package com.comicshelf.app.reader

import com.comicshelf.app.core.CsSettings
import com.comicshelf.app.util.AppContextHolder
import java.io.File

internal enum class OcrBackend(val key: String, val label: String) {
    VULKAN("vulkan", "显卡 · Vulkan 优先"),
    SIMD("simd", "处理器 · CPU SIMD"),
    NPU("npu", "高通 NPU 优先"),
    PP_OCR("ppocr", "轻量识字 · PP-OCRv5");

    val needsModelFolder: Boolean get() = this != PP_OCR

    fun save() {
        CsSettings.set("ocr_backend", key)
        CsSettings.save()
    }

    companion object {
        fun fromSettings(key: String, legacyGpu: Boolean): OcrBackend =
            entries.firstOrNull { it.key == key } ?: if (legacyGpu) VULKAN else SIMD

        fun load() = fromSettings(CsSettings.get("ocr_backend", ""), CsSettings.bool("ocr_gpu", true))
    }
}

internal object OcrModels {
    fun settingKey(backend: OcrBackend) = if (backend == OcrBackend.NPU) "vl_model_dir" else "ocr_ncnn_dir"

    fun find(backend: OcrBackend, custom: String = CsSettings.get(settingKey(backend), "")): File? {
        if (!backend.needsModelFolder) return null
        val npu = backend == OcrBackend.NPU
        val ext = AppContextHolder.app.getExternalFilesDir(null)
        val dirs = buildList {
            if (custom.isNotBlank()) add(File(custom))
            if (!npu) add(File(AppContextHolder.cacheDir, "models"))
            if (ext != null) add(File(ext, if (npu) "vlmodel" else "models"))
            if (!npu) add(File("/storage/emulated/0/Android/data/com.comicshelf.app/files/models"))
            add(File(if (npu) "/sdcard/ComicShelfModels/vlmodel" else "/sdcard/ComicShelfModels"))
        }
        return dirs.firstOrNull { complete(it, backend) }
    }

    fun complete(dir: File, backend: OcrBackend): Boolean {
        if (!backend.needsModelFolder) return false
        val files = if (backend == OcrBackend.NPU) {
            listOf("vl_ctx.bin", "vl_embed_f16.bin", "vl_vocab.tsv", "vl_prompt_ids.i64", "vl_mrope.i32")
        } else {
            listOf("ctd", "vl_vision", "vl_merger", "vl_prefill", "vl_step").flatMap {
                listOf("$it.ncnn.param", "$it.ncnn.bin")
            } + listOf("runtime.json", "tokenizer.json", "vl_postable.bin", "vl_embed.bin")
        }
        return files.all { File(dir, it).let { file -> file.isFile && file.length() > 0 } }
    }
}
