package com.comicshelf.app.reader

import com.comicshelf.app.core.CoreDispatcher
import com.comicshelf.app.core.LibraryRow
import com.comicshelf.app.core.NativeBridge
import com.comicshelf.app.ehmeta.EhDisplayTitle
import com.comicshelf.app.ehmeta.EhEngine
import com.comicshelf.app.ehmeta.EhTagQuery
import com.comicshelf.app.ehmeta.EhV3
import kotlinx.coroutines.withContext
import java.util.Locale

internal sealed class RelatedTarget {
    abstract val label: String

    data class EhTag(
        override val label: String,
        val tag: EhTagQuery.TagEntry,
    ) : RelatedTarget()

    data class ShelfFolder(
        override val label: String,
        val libId: Long,
        val dirRel: String,
    ) : RelatedTarget()

    data class ShelfSearch(
        override val label: String,
        val libId: Long,
        val query: String,
    ) : RelatedTarget()
}

internal data class BookRelatedTargets(
    val series: List<RelatedTarget>,
    val authors: List<RelatedTarget>,
)

private val NON_AUTHOR_MARKERS = setOf(
    "chinese", "english", "japanese", "korean", "translated", "rewrite",
    "dl", "dl版", "digital", "decensored", "uncensored", "censored",
    "ai generated", "ai", "pixiv", "fanbox", "fantia", "patreon", "twitter",
    "cg", "full color", "color", "ongoing", "complete", "anthology",
    "无修正", "無修正", "汉化", "漢化", "中国翻訳", "中国翻译", "中文",
    "翻译", "翻譯", "全彩", "彩页", "彩頁", "修正", "扫图", "掃圖", "自扫",
    "搬运", "個人漢化", "个人汉化", "机翻", "機翻", "嵌字", "デジタル",
)

private val EVENT_CODE_REGEX = Regex("""^(?:c\d{2,3}|comic1☆?\d*|sc\d+|ff\d+|pf\d+|\d{4}(?:[-./]\d{1,2})?)$""", RegexOption.IGNORE_CASE)
private val INNER_PAREN_REGEX = Regex("""[（(]([^()（）]+)[)）]""")
private val SERIES_SUFFIX_REGEX = Regex(
    """(?:\s*[-_~:：·]*\s*(?:(?:vol\.?|v|ch\.?|chapter|part|ep\.?|episode|no\.?|#)\s*\d+(?:\.\d+)?|第\s*[0-9一二三四五六七八九十百]+\s*[话話卷集部回章节章篇册冊]|[上下中前后前後][卷篇部册冊]|(?<=\s|[-_~#])\d+(?:\.\d+)?))+$""",
    RegexOption.IGNORE_CASE,
)

private fun isNonAuthorTag(text: String): Boolean {
    val norm = text.trim().lowercase(Locale.ROOT)
    if (norm.isEmpty()) return true
    if (norm in NON_AUTHOR_MARKERS) return true
    if (EVENT_CODE_REGEX.matches(norm)) return true
    if (norm.contains("汉化") || norm.contains("漢化") || norm.contains("翻訳") ||
        norm.contains("翻译") || norm.contains("翻译组") || norm.contains("漢化組") ||
        norm.contains("汉化组") || norm.contains("扫图") || norm.contains("掃圖")) {
        return true
    }
    return false
}

/** 从书名/文件名括号前缀提取作者或社团名（兜底用，优先 EH artist/group 标签）。 */
internal fun extractAuthorFromTitle(raw: String): String? {
    val cleaned = EhDisplayTitle.resolve(EhV3.stripExt(raw)).trim()
    if (cleaned.isEmpty()) return null
    for (seg in EhV3.segments(cleaned)) {
        if (seg.kind != 'B') continue
        val open = seg.text.firstOrNull() ?: continue
        if (open != '[' && open != '［' && open != '【') continue
        val inner = seg.text.substring(1, seg.text.length - 1).trim()
        if (isNonAuthorTag(inner)) continue
        val paren = INNER_PAREN_REGEX.find(inner)?.groupValues?.get(1)?.trim()
        if (!paren.isNullOrBlank() && !isNonAuthorTag(paren)) return paren
        val outer = inner.substringBefore('(').substringBefore('（').trim()
        if (outer.isNotEmpty() && !isNonAuthorTag(outer)) return outer
    }
    return null
}

/** 剥离括号与卷/话后缀，提取系列核心名（兜底用，优先 EH parody 与同目录）。 */
internal fun extractSeriesFromTitle(raw: String): String? {
    val cleaned = EhDisplayTitle.resolve(EhV3.stripExt(raw)).trim()
    if (cleaned.isEmpty()) return null
    val body = EhV3.segments(cleaned)
        .filter { it.kind == 'T' }
        .joinToString(" ") { it.text.trim() }
        .replace(Regex("""\s+"""), " ")
        .trim()
        .trim('-', '_', '~', '·', ':', '：')
    if (body.length < 2) return null
    val stripped = SERIES_SUFFIX_REGEX.replace(body, "")
        .trim()
        .trim('-', '_', '~', '·', ':', '：')
    val stem = if (stripped.length >= 2) stripped else body
    return stem.takeIf { it.length >= 2 }
}

/** 根据书库根路径推导本书所在的 (libId, relDir)。 */
internal fun resolveBookDir(bookPath: String, libraries: List<LibraryRow>): Pair<Long, String>? {
    if (bookPath.isBlank() || libraries.isEmpty()) return null
    val normPath = bookPath.replace('\\', '/').trimEnd('/')
    val match = libraries
        .map { it.id to it.root.replace('\\', '/').trimEnd('/') }
        .filter { (_, root) -> root.isNotEmpty() && normPath.startsWith("$root/") }
        .maxByOrNull { (_, root) -> root.length }
        ?: return null
    val rel = normPath.removePrefix("${match.second}/")
    val relDir = rel.substringBeforeLast('/', "")
    return match.first to relDir
}

/** 纯函数（单测锁定）：组合 EH 标签、目录与书名提取出“同系列”与“同作者”候选目标。 */
internal fun buildRelatedTargets(
    tags: List<EhTagQuery.TagEntry>,
    title: String,
    fileName: String,
    bookDir: Pair<Long, String>?,
    fallbackLibId: Long,
    siblingFolderCount: Long,
): BookRelatedTargets {
    val libId = bookDir?.first ?: fallbackLibId

    val authorTargets = ArrayList<RelatedTarget>()
    tags.filter { it.ns == "artist" }.forEach { t ->
        authorTargets.add(RelatedTarget.EhTag("画师：${t.nameZh ?: t.name}", t))
    }
    tags.filter { it.ns == "group" }.forEach { t ->
        authorTargets.add(RelatedTarget.EhTag("社团：${t.nameZh ?: t.name}", t))
    }
    if (authorTargets.isEmpty()) {
        val fallbackAuthor = extractAuthorFromTitle(fileName) ?: extractAuthorFromTitle(title)
        if (!fallbackAuthor.isNullOrBlank()) {
            authorTargets.add(RelatedTarget.ShelfSearch("作者：$fallbackAuthor", libId, fallbackAuthor))
        }
    }

    val seriesTargets = ArrayList<RelatedTarget>()
    tags.filter { it.ns == "parody" && !it.name.equals("original", ignoreCase = true) }.forEach { t ->
        seriesTargets.add(RelatedTarget.EhTag("原作：${t.nameZh ?: t.name}", t))
    }
    if (bookDir != null && bookDir.second.isNotEmpty() && siblingFolderCount > 1L) {
        val dirName = bookDir.second.substringAfterLast('/')
        seriesTargets.add(RelatedTarget.ShelfFolder("同目录：$dirName", bookDir.first, bookDir.second))
    }
    if (seriesTargets.isEmpty()) {
        val stem = extractSeriesFromTitle(title) ?: extractSeriesFromTitle(fileName)
        if (!stem.isNullOrBlank()) {
            seriesTargets.add(RelatedTarget.ShelfSearch("系列：$stem", libId, stem))
        }
    }

    return BookRelatedTargets(series = seriesTargets, authors = authorTargets)
}

internal suspend fun loadBookRelatedTargets(
    bookId: Long,
    title: String,
    libraries: List<LibraryRow>,
    fallbackLibId: Long,
): BookRelatedTargets {
    val (path, fileName) = withContext(CoreDispatcher) {
        NativeBridge.bookPath(bookId).orEmpty() to NativeBridge.bookFileName(bookId)
    }
    val bookDir = resolveBookDir(path, libraries)
    val siblingCount = if (bookDir != null && bookDir.second.isNotEmpty()) {
        withContext(CoreDispatcher) {
            NativeBridge.count(bookDir.first, "", bookDir.second, false, false, -1)
        }
    } else 0L
    val ehTags = EhEngine.tagQuery()?.let { q ->
        val lookupPath = path.ifEmpty { q.pathOfBookId(bookId).orEmpty() }
        if (lookupPath.isNotEmpty()) runCatching { q.bookInfo(lookupPath).tags }.getOrNull()
        else null
    }.orEmpty()
    return buildRelatedTargets(
        tags = ehTags,
        title = title,
        fileName = fileName,
        bookDir = bookDir,
        fallbackLibId = fallbackLibId,
        siblingFolderCount = siblingCount,
    )
}
