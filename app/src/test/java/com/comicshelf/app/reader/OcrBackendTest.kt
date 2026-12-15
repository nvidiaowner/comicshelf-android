package com.comicshelf.app.reader

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class OcrBackendTest {
    @Test fun vulkanIsDefaultButLegacyCpuChoiceIsKept() {
        assertEquals(OcrBackend.VULKAN, OcrBackend.fromSettings("", legacyGpu = true))
        assertEquals(OcrBackend.SIMD, OcrBackend.fromSettings("", legacyGpu = false))
    }

    @Test fun savedModuleTakesPriority() {
        assertEquals(OcrBackend.SIMD, OcrBackend.fromSettings("simd", legacyGpu = true))
        assertEquals(OcrBackend.VULKAN, OcrBackend.fromSettings("vulkan", legacyGpu = false))
        assertEquals(OcrBackend.NPU, OcrBackend.fromSettings("npu", legacyGpu = false))
    }

    @Test fun bundledPpOcrIsExplicitAndDoesNotUseAnExternalPack() {
        assertEquals(OcrBackend.PP_OCR, OcrBackend.fromSettings("ppocr", legacyGpu = true))
        assertFalse(OcrBackend.PP_OCR.needsModelFolder)
        assertTrue(OcrBackend.VULKAN.needsModelFolder)
        assertTrue(OcrBackend.SIMD.needsModelFolder)
        assertTrue(OcrBackend.NPU.needsModelFolder)
    }
}
