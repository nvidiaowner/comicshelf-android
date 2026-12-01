package com.comicshelf.app.ehmeta

import org.junit.Assert.assertEquals
import org.junit.Test

class EhTagHitsTest {
    @Test
    fun oldPathsDoNotInflateResultsAndRenamedBooksReturnAfterMatching() {
        val oldPath = "smb://nas.example/manga/Title.zip"
        val currentPath = "smb://nas.example/manga/123-Title.zip"
        val live = mapOf(currentPath to listOf(7L))

        assertEquals(emptyList<EhTagHit>(), liveTagHits(listOf(EhTagPath(123L, oldPath)), live))
        assertEquals(listOf(EhTagHit(7L, 123L)),
            liveTagHits(listOf(EhTagPath(123L, oldPath), EhTagPath(123L, currentPath)), live))
    }

    @Test
    fun filteringKeepsGalleryOrderAndIncludesEveryLiveBookCopy() {
        val matches = listOf(EhTagPath(200, "deleted"), EhTagPath(199, "shared"), EhTagPath(90, "single"))
        val live = mapOf("shared" to listOf(4L, 12L), "single" to listOf(8L))

        assertEquals(listOf(EhTagHit(4L, 199L), EhTagHit(12L, 199L), EhTagHit(8L, 90L)),
            liveTagHits(matches, live))
    }
}
