package com.comicshelf.app.reader

import com.comicshelf.app.core.LibraryRow
import com.comicshelf.app.ehmeta.EhTagQuery
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ReaderRelatedBooksTest {

    @Test
    fun extractsAuthorSkippingLanguageAndEditionTags() {
        assertEquals("かろう", extractAuthorFromTitle("[中国翻訳] [可老家 (かろう)] 原神牧場 (原神) [DL版].cbz"))
        assertEquals("メメ50", extractAuthorFromTitle("1234567 - [メメ50] 発情警報 [無修正].zip"))
        assertEquals("张三", extractAuthorFromTitle("[个人汉化][张三] 校园日常 第1话.cbz"))
        assertNull(extractAuthorFromTitle("[Chinese] [DL版] [AI Generated] Sample.zip"))
    }

    @Test
    fun extractsSeriesStemFromMultiVolumeTitles() {
        assertEquals("校园日常", extractSeriesFromTitle("[张三] 校园日常 第03话 [汉化].cbz"))
        assertEquals("One Piece", extractSeriesFromTitle("One Piece Vol.12.cbz"))
        assertEquals("催眠性指導", extractSeriesFromTitle("[作者] 催眠性指導 2 [中国翻訳]"))
        assertEquals("某部漫画", extractSeriesFromTitle("某部漫画 上卷"))
    }

    @Test
    fun resolvesBookDirectoryAgainstLongestMatchingLibrary() {
        val libs = listOf(
            LibraryRow(1L, "/storage/emulated/0/Comics", "Comics", 10, 0),
            LibraryRow(2L, "/storage/emulated/0/Comics/EH", "EH", 5, 0),
            LibraryRow(3L, "smb://nas/manga", "NAS", 20, 0),
        )
        assertEquals(2L to "SeriesA", resolveBookDir("/storage/emulated/0/Comics/EH/SeriesA/01.cbz", libs))
        assertEquals(1L to "", resolveBookDir("/storage/emulated/0/Comics/RootBook.cbz", libs))
        assertEquals(3L to "日漫/海贼王", resolveBookDir("smb://nas/manga/日漫/海贼王/Vol1.cbz", libs))
    }

    @Test
    fun buildsRelatedTargetsPrioritizingEhTagsAndFallbacks() {
        val tags = listOf(
            EhTagQuery.TagEntry(1L, "parody", "original", "原创", 1000),
            EhTagQuery.TagEntry(2L, "parody", "genshin impact", "原神", 500),
            EhTagQuery.TagEntry(3L, "artist", "karou", "かろう", 50),
            EhTagQuery.TagEntry(4L, "group", "karouya", "可老家", 40),
        )
        val targets = buildRelatedTargets(
            tags = tags,
            title = "[可老家 (かろう)] 原神牧場",
            fileName = "[可老家 (かろう)] 原神牧場.cbz",
            bookDir = 1L to "原神同人",
            fallbackLibId = 1L,
            siblingFolderCount = 5L,
        )
        // Original parody ignored; genshin impact + sibling folder both offered
        assertEquals(2, targets.series.size)
        assertTrue(targets.series[0] is RelatedTarget.EhTag)
        assertEquals("原作：原神", targets.series[0].label)
        assertTrue(targets.series[1] is RelatedTarget.ShelfFolder)
        assertEquals("同目录：原神同人", targets.series[1].label)

        // Artist first, then group
        assertEquals(2, targets.authors.size)
        assertEquals("画师：かろう", targets.authors[0].label)
        assertEquals("社团：可老家", targets.authors[1].label)
    }

    @Test
    fun fallsBackToTitleSeriesAndAuthorWhenNoEhMetadata() {
        val targets = buildRelatedTargets(
            tags = emptyList(),
            title = "[张三] 冒险物语 Vol.2",
            fileName = "[张三] 冒险物语 Vol.2.cbz",
            bookDir = 1L to "",
            fallbackLibId = 1L,
            siblingFolderCount = 0L,
        )
        assertEquals(listOf(RelatedTarget.ShelfSearch("系列：冒险物语", 1L, "冒险物语")), targets.series)
        assertEquals(listOf(RelatedTarget.ShelfSearch("作者：张三", 1L, "张三")), targets.authors)
    }
}
