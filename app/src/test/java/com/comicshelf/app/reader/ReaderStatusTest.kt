package com.comicshelf.app.reader

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ReaderStatusTest {

    @Test
    fun formatsPageTimeAndBatteryCleanly() {
        assertEquals("1/20  ·  22:36  ·  85%", formatReaderStatus(0, 20, "22:36", 85, charging = false))
        assertEquals("20/20  ·  09:05  ·  ⚡100%", formatReaderStatus(19, 20, "09:05", 100, charging = true))
        assertEquals("3/10  ·  14:20", formatReaderStatus(2, 10, "14:20", null, charging = false))
        // Out-of-range page index clamps safely
        assertEquals("10/10  ·  14:20  ·  50%", formatReaderStatus(99, 10, "14:20", 50))
    }

    @Test
    fun autoHideHudPolicyGuardsLoadingModalsAndInteraction() {
        assertTrue(shouldAutoHideHud(bookId = 7L, pageCount = 12, chromeVisible = true, userInteracted = false, modalOpen = false))
        assertFalse(shouldAutoHideHud(bookId = 0L, pageCount = 12, chromeVisible = true, userInteracted = false, modalOpen = false))
        assertFalse(shouldAutoHideHud(bookId = 7L, pageCount = 0, chromeVisible = true, userInteracted = false, modalOpen = false))
        assertFalse(shouldAutoHideHud(bookId = 7L, pageCount = 12, chromeVisible = false, userInteracted = false, modalOpen = false))
        assertFalse(shouldAutoHideHud(bookId = 7L, pageCount = 12, chromeVisible = true, userInteracted = true, modalOpen = false))
        assertFalse(shouldAutoHideHud(bookId = 7L, pageCount = 12, chromeVisible = true, userInteracted = false, modalOpen = true))
    }
}
