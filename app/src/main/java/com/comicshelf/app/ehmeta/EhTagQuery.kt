package com.comicshelf.app.ehmeta

import android.database.sqlite.SQLiteDatabase
import com.comicshelf.app.core.BookCell
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.withContext
import java.io.Closeable
import java.io.File
import java.util.concurrent.Executors

/**
 * EH tag 查询层（S2）——L1（本地命中）优先，按计划 P7 的 Kotlin 侧交集模型实现。
 *
 * 数据面（三连接，全部 OPEN_READONLY）：
 *  - ehmeta.db：tag / gt（tag→gid 倒排，含全站频次 cnt）
 *  - match.db：path↔gid（本子系统自产，可能被匹配作业并发写——WAL/journal 下点查安全）
 *  - library.db：books / book_meta（B1 只读直读，V4 探针已验证）
 *
 * 性能模型（避开跨库 SQL join；mmap/索引点查为主）：
 *  1) posting(rid)：tag→gid 升序数组（(rid,gid) 索引顺序扫描；LRU ≤6 条）
 *  2) 从本地匹配索引取得候选 gid（会话缓存；匹配后失效）
 *  3) 交集 = 全部列表按大小升序 rarest-first 归并（含本地 gid 集）
 *  4) 按 gid 降序展开匹配路径，只保留当前书库里的书；总数和分页使用同一组书 ID。
 *  5) 分页按 ID 回读书架数据，不再次使用可能过期的匹配路径。
 *
 * 纪律：绝不在 CoreDispatcher 上执行（书架分页红线）；亦不复用匹配执行器；
 * 查询串行于本类专属单线程执行器（毫秒级点查，无长事务）。
 */
class EhTagQuery(
    private val metaFile: File,
    private val matchFile: File,
    private val libFile: File,
) : Closeable {

    data class TagEntry(
        val rid: Long, val ns: String, val name: String,
        val nameZh: String?, val cnt: Long,
    )

    class Result internal constructor(internal val books: List<EhTagHit>) {
        val total: Int get() = books.size
    }

    data class Page(val rows: List<BookCell>, val nextOffset: Int)

    private val exec = Executors.newSingleThreadExecutor { r ->
        Thread(r, "eh-query").apply { priority = Thread.NORM_PRIORITY }
    }
    private val disp = exec.asCoroutineDispatcher()

    private val meta: SQLiteDatabase =
        SQLiteDatabase.openDatabase(metaFile.path, null, SQLiteDatabase.OPEN_READONLY)
    private val match: SQLiteDatabase =
        SQLiteDatabase.openDatabase(matchFile.path, null, SQLiteDatabase.OPEN_READONLY)
    private val lib: SQLiteDatabase =
        SQLiteDatabase.openDatabase(libFile.path, null, SQLiteDatabase.OPEN_READONLY)

    // ---- 会话缓存 ----
    private var localGids: LongArray = LongArray(0)
    private var localVersion = -1
    private val postingCache = LinkedHashMap<Long, LongArray>(8, 0.75f, true)

    /** 版本容错：旧包（无 cnt 列）→ 频次按 0（列表退化按名称序，功能可用而非报错） */
    private val hasCnt: Boolean = runCatching {
        var found = false
        meta.rawQuery("PRAGMA table_info(tag)", null).use { c ->
            while (c.moveToNext()) {
                if (c.getString(1) == "cnt") { found = true; break }
            }
        }
        found
    }.getOrDefault(false)
    private val cntCol: String get() = if (hasCnt) "IFNULL(cnt,0)" else "0"
    private val cntColT: String get() = if (hasCnt) "IFNULL(t.cnt,0)" else "0"

    private suspend fun <T> io(block: () -> T): T = withContext(disp) { block() }

    // ---------------------------------------------------------------- tag 字典（picker）

    fun nsLabel(ns: String): String = ehNsLabel(ns)

    /** (ns, 该 ns 的 tag 数)，按显示序 */
    suspend fun namespaces(): List<Pair<String, Long>> = io {
        val cnt = HashMap<String, Long>()
        meta.rawQuery("SELECT ns, COUNT(*) FROM tag GROUP BY ns", null).use { c ->
            while (c.moveToNext()) cnt[c.getString(0)] = c.getLong(1)
        }
        val out = ArrayList<Pair<String, Long>>(cnt.size)
        for ((ns, _) in EH_NS_ORDER) cnt[ns]?.let { out.add(ns to it) }
        for ((ns, n) in cnt) if (EH_NS_ORDER.none { it.first == ns }) out.add(ns to n)
        out
    }

    /** tag 列表（picker）：ns 过滤（null/"" = 全部）+ 名称模糊（原名/中文）+ 频次降序 */
    suspend fun tags(ns: String?, query: String?, limit: Int = 300): List<TagEntry> = io {
        val sb = StringBuilder(
            "SELECT rid, ns, name, IFNULL(name_zh,''), $cntCol FROM tag"
        )
        val filter = tagPickerFilter(ns, query)
        sb.append(filter.where)
        // 频次降序（旧包无 cnt → 退化为名称序；注意 "ORDER BY 0" 非法，须换整个子句）
        sb.append(" ORDER BY ").append(if (hasCnt) "$cntCol DESC, name" else "name")
            .append(" LIMIT ").append(limit.coerceIn(1, 2000))
        val out = ArrayList<TagEntry>(minOf(limit, 512))
        meta.rawQuery(sb.toString(), filter.args.toTypedArray()).use { c ->
            while (c.moveToNext()) {
                out.add(TagEntry(c.getLong(0), c.getString(1), c.getString(2),
                    c.getString(3).ifEmpty { null }, c.getLong(4)))
            }
        }
        out
    }

    /** 按 rid 取若干 tag（已选 chips / 面板跳转用） */
    suspend fun tagsByRid(rids: LongArray): List<TagEntry> = io {
        val out = ArrayList<TagEntry>(rids.size)
        for (r in rids) {
            meta.rawQuery(
                "SELECT rid, ns, name, IFNULL(name_zh,''), $cntCol FROM tag WHERE rid=?",
                arrayOf(r.toString()),
            ).use { c ->
                if (c.moveToFirst()) out.add(TagEntry(c.getLong(0), c.getString(1), c.getString(2),
                    c.getString(3).ifEmpty { null }, c.getLong(4)))
            }
        }
        out
    }

    // ---------------------------------------------------------------- L1 结果集

    /** 计算 tag 集（AND）的本地结果，只计入当前书库中确实存在的书。 */
    suspend fun result(rids: LongArray, version: Int): Result = io {
        ensureLocal(version)
        if (rids.isEmpty() || localGids.isEmpty()) return@io Result(emptyList())
        // rarest-first：全部列表（各 tag posting + 本地 gid 集）按大小升序归并求交
        val lists = ArrayList<LongArray>(rids.size + 1)
        for (r in rids) lists.add(posting(r))
        lists.add(localGids)
        lists.sortBy { it.size }
        var acc = lists[0]
        for (i in 1 until lists.size) {
            acc = intersect(acc, lists[i])
            if (acc.isEmpty()) return@io Result(emptyList())
        }
        val hits = ArrayList<EhTagHit>()
        for (batch in acc.reversed().chunked(256)) {
            val candidates = match.rawQuery(
                "SELECT gid, path FROM matches WHERE gid IN (${placeholders(batch.size)}) " +
                    "ORDER BY gid DESC, path",
                batch.map(Long::toString).toTypedArray(),
            ).use { c -> buildList { while (c.moveToNext()) add(EhTagPath(c.getLong(0), c.getString(1))) } }
            val live = HashMap<String, MutableList<Long>>()
            for (paths in candidates.map { it.path }.chunked(256)) {
                lib.rawQuery(
                    "SELECT path, id FROM books WHERE path IN (${placeholders(paths.size)}) ORDER BY id",
                    paths.toTypedArray(),
                ).use { c ->
                    while (c.moveToNext()) live.getOrPut(c.getString(0)) { ArrayList(1) }.add(c.getLong(1))
                }
            }
            hits.addAll(liveTagHits(candidates, live))
        }
        Result(hits)
    }

    /** 书库改名/新增后做增量匹配；gid 为 NULL 的已检查路径也算已入索引。 */
    suspend fun hasUnindexedBooks(): Boolean = io {
        lib.rawQuery("SELECT DISTINCT path FROM books", null).use { c ->
            while (c.moveToNext()) {
                val paths = ArrayList<String>(256)
                do { paths.add(c.getString(0)) } while (paths.size < 256 && c.moveToNext())
                val known = match.rawQuery(
                    "SELECT COUNT(*) FROM matches WHERE path IN (${placeholders(paths.size)})",
                    paths.toTypedArray(),
                ).use { it.moveToFirst(); it.getInt(0) }
                if (known < paths.size) return@io true
            }
        }
        false
    }

    /** 按已消费的 ID 续页；查询后又有文件删掉时也不会重复读同一页。 */
    suspend fun page(res: Result, offset: Int, limit: Int): Page = io {
        val out = ArrayList<Pair<BookCell, Long>>(limit + 4)
        var next = offset
        while (next < res.total && out.size < limit) {
            val hit = res.books[next++]
            rowOfBook(hit.bookId)?.let { out.add(it to hit.gid) }
        }
        val titles = metadataTitles(meta, out.map { it.second }.distinct())
        Page(out.map { (cell, gid) ->
            cell.copy(title = EhDisplayTitle.resolve(cell.title, titles[gid]))
        }, next)
    }

    // ---------------------------------------------------------------- 书籍面板

    /** 一本书的 E-Hentai 匹配信息（gid / 图库标题 / 全部 tag） */
    data class BookEhInfo(
        val gid: Long, val ehTitle: String?, val tags: List<TagEntry>,
        val category: String? = null, val rating: Double? = null,
        val posted: Long? = null, val filesize: Long? = null,
        val metadataMissing: Boolean = false,
    )

    suspend fun pathOfBookId(bookId: Long): String? = io {
        lib.rawQuery("SELECT path FROM books WHERE id=?", arrayOf(bookId.toString())).use { c ->
            if (c.moveToFirst()) c.getString(0) else null
        }
    }

    /** 复用已打开的只读连接批量解析书架显示名，避免每次分页反复开关 3 个 SQLite 文件。 */
    suspend fun resolveShelfTitles(books: Map<Long, String>): Map<Long, String> = io {
        lookupShelfTitles(books, meta, lib, match)
    }

    /** 一本书（按 path）的匹配 gid 与其全部 EH tag */
    suspend fun bookInfo(path: String): BookEhInfo = io {
        var gid = -1L
        match.rawQuery("SELECT IFNULL(gid,-1) FROM matches WHERE path=?", arrayOf(path)).use { c ->
            if (c.moveToFirst()) gid = c.getLong(0)
        }
        if (gid < 0) return@io BookEhInfo(-1, null, emptyList())
        val ehTitle = metadataTitles(meta, listOf(gid))[gid]
        val gallery = meta.rawQuery("SELECT category,rating,posted,filesize FROM gallery WHERE gid=?",
            arrayOf(gid.toString())).use { cursor ->
            if (cursor.moveToFirst()) BookEhInfo(gid, ehTitle, emptyList(),
                cursor.getString(0), if (cursor.isNull(1)) null else cursor.getDouble(1),
                if (cursor.isNull(2)) null else cursor.getLong(2), if (cursor.isNull(3)) null else cursor.getLong(3))
            else BookEhInfo(gid, ehTitle, emptyList(), metadataMissing = true)
        }
        val out = ArrayList<TagEntry>(32)
        meta.rawQuery(
            "SELECT t.rid, t.ns, t.name, IFNULL(t.name_zh,''), $cntColT " +
                "FROM gt g JOIN tag t ON t.rid=g.rid WHERE g.gid=?",
            arrayOf(gid.toString()),
        ).use { c ->
            while (c.moveToNext()) {
                out.add(TagEntry(c.getLong(0), c.getString(1), c.getString(2),
                    c.getString(3).ifEmpty { null }, c.getLong(4)))
            }
        }
        // 排序：命名空间显示序 + 频次降序
        val nsIdx = HashMap<String, Int>(EH_NS_ORDER.size * 2)
        EH_NS_ORDER.forEachIndexed { i, p -> nsIdx[p.first] = i }
        out.sortWith(compareBy({ nsIdx[it.ns] ?: 99 }, { -it.cnt }))
        gallery.copy(tags = out)
    }

    // ---------------------------------------------------------------- 内部

    private fun ensureLocal(version: Int) {
        if (version == localVersion && localGids.isNotEmpty()) return
        // 快路径：localstats.bin（匹配作业尾部落盘；mtime ≥ match.db 才可信）
        tryLoadLocalStats()?.let { g ->
            localGids = g
            localVersion = version
            return
        }
        val g = ArrayList<Long>(512)
        match.rawQuery(
            "SELECT DISTINCT gid FROM matches WHERE gid IS NOT NULL ORDER BY gid",
            null,
        ).use { cur ->
            while (cur.moveToNext()) g.add(cur.getLong(0))
        }
        localGids = g.toLongArray()
        localVersion = version
    }

    /** 读 localstats.bin（[magic 'ELS1'][u64 gid LE][u32 cnt LE] ×N） */
    private fun tryLoadLocalStats(): LongArray? = runCatching {
        val f = File(matchFile.parentFile, "localstats.bin")
        if (!f.isFile || f.lastModified() < matchFile.lastModified()) return null
        val bytes = f.readBytes()
        if (bytes.size < 4 || bytes[0] != 0x45.toByte()) return null
        val n = (bytes.size - 4) / 12
        if (n == 0) return null
        val bb = java.nio.ByteBuffer.wrap(bytes).order(java.nio.ByteOrder.LITTLE_ENDIAN)
        LongArray(n) { i -> bb.getLong(4 + i * 12) }
    }.getOrNull()

    private fun posting(rid: Long): LongArray {
        postingCache[rid]?.let { return it }
        val out = ArrayList<Long>(256)
        meta.rawQuery("SELECT gid FROM gt WHERE rid=? ORDER BY gid", arrayOf(rid.toString())).use { c ->
            while (c.moveToNext()) out.add(c.getLong(0))
        }
        val arr = out.toLongArray()
        postingCache[rid] = arr
        if (postingCache.size > 6) {
            val it = postingCache.keys.iterator()
            if (it.hasNext()) { it.next(); it.remove() }
        }
        return arr
    }

    private fun intersect(a: LongArray, b: LongArray): LongArray {
        var i = 0; var j = 0
        val out = ArrayList<Long>(minOf(a.size, b.size))
        while (i < a.size && j < b.size) {
            val x = a[i]; val y = b[j]
            when {
                x < y -> i++
                x > y -> j++
                else -> { out.add(x); i++; j++ }
            }
        }
        return out.toLongArray()
    }

    private fun placeholders(size: Int) = List(size) { "?" }.joinToString(",")

    /** 单行书架数据（含 book_meta 徽标字段） */
    private fun rowOfBook(id: Long): BookCell? {
        lib.rawQuery(
            "SELECT b.id, b.title, IFNULL(bm.favorite,0), IFNULL(bm.read_state,0), " +
                "IFNULL(bm.last_page,0), b.pages " +
                "FROM books b LEFT JOIN book_meta bm ON bm.book_id=b.id WHERE b.id=?",
            arrayOf(id.toString()),
        ).use { c ->
            if (!c.moveToFirst()) return null
            return BookCell(c.getLong(0), c.getString(1), c.getLong(2) != 0L,
                c.getInt(3), c.getInt(4), c.getInt(5))
        }
    }

    override fun close() {
        runCatching { meta.close() }
        runCatching { match.close() }
        runCatching { lib.close() }
        runCatching { exec.shutdownNow() }
    }
}
