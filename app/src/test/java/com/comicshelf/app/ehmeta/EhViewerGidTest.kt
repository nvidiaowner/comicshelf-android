package com.comicshelf.app.ehmeta

import java.nio.ByteBuffer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class EhViewerGidTest {
    @Test fun versionTwoText() {
        assertEquals(900000001, ehViewerGid("VERSION2\n00000000\n900000001\n0123456789\n1\n2\n40\n80\n".toByteArray()))
    }
    @Test fun legacyTextAndCrLf() {
        assertEquals(900000002, ehViewerGid("00000000\r\n900000002\r\n0123456789\r\n".toByteArray()))
        assertEquals(900000003, ehViewerGid("VERSION2\r\n00000000\r\n900000003\r\n0123456789\r\n".toByteArray()))
    }
    private fun gidField(gid: Int) = byteArrayOf(0x63, 0x67, 0x69, 0x64, 0x1a) + ByteBuffer.allocate(4).putInt(gid).array()
    @Test fun cborDefiniteMap() {
        assertEquals(900000001, ehViewerGid(byteArrayOf(0xa1.toByte()) + gidField(900000001)))
    }
    @Test fun cborIndefiniteMapUsedByEhViewer() {
        assertEquals(900000002, ehViewerGid(byteArrayOf(0xbf.toByte()) + gidField(900000002) + byteArrayOf(0xff.toByte())))
    }
    @Test fun cborSkipsFieldsBeforeGid() {
        // {"pages": [2, {"a": "b"}], "gid": 900000003}
        val prefix = byteArrayOf(0xa2.toByte(), 0x65) + "pages".toByteArray() +
            byteArrayOf(0x82.toByte(), 2, 0xa1.toByte(), 0x61, 0x61, 0x61, 0x62)
        assertEquals(900000003, ehViewerGid(prefix + gidField(900000003)))
    }
    @Test fun missingOrInvalidMetadataUsesFilenameFallback() {
        for (bytes in listOf(null, byteArrayOf(), "VERSION3\n0\n900000001\n".toByteArray(),
                "VERSION2\n0\n-1\n".toByteArray(), byteArrayOf(0xbf.toByte(), 0x63, 0x67))) {
            assertNull(ehViewerGid(bytes))
        }
        assertNull(ehViewerGid(byteArrayOf(0xa1.toByte()) + gidField(0)))
    }
}
