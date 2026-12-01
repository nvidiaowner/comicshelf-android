package com.comicshelf.app.ehmeta

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class EhDisplayTitleTest {
    @Test fun matchedTitleWinsOverFilename() {
        assertEquals("元数据漫画名", EhDisplayTitle.resolve("123456-下载标题", "元数据漫画名"))
        assertEquals("元数据漫画名", EhDisplayTitle.resolve("普通文件名", "元数据漫画名"))
        assertEquals("元数据漫画名", EhDisplayTitle.resolve("123456", "123456-元数据漫画名"))
    }

    @Test fun missingTitleFallsBackToTheNamedGidSuffix() {
        assertEquals("漫画 - 第 2 卷", EhDisplayTitle.resolve("123456-漫画 - 第 2 卷"))
        assertEquals("漫画", EhDisplayTitle.resolve("123456 - 漫画", " "))
        for (name in listOf("2024-漫画", "01-第一话", "123456", "123456-", "1234567890-漫画", "普通漫画")) {
            assertEquals(name, EhDisplayTitle.resolve(name))
        }
    }

    @Test fun filenameGidWorksInEveryLibrary() {
        assertEquals(123456L, EhDisplayTitle.candidate("123456-漫画", "123456-漫画.cbz"))
        assertEquals(123456L, EhDisplayTitle.candidate("封面目录名", "123456-漫画.cbz"))
        assertEquals(123456L, EhDisplayTitle.candidate("封面目录名", "123456.cbz"))
        assertEquals(123456L, EhDisplayTitle.candidate("123456", "123456.cbz"))
        assertEquals(123456L, EhDisplayTitle.candidate("123456-", "123456-.cbz"))
        assertNull(EhDisplayTitle.candidate("2024-漫画", "2024-漫画.cbz"))
        assertEquals(900000002L, EhDisplayTitle.candidate("900000005-旧显示名", "900000002.cbz"))
    }
}
