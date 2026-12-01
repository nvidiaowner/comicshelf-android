package com.comicshelf.app.ehmeta

import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteException
import android.util.Log
import com.comicshelf.app.util.AppContextHolder
import java.io.File

/** 只改当前分页的显示名，不写 library.db，也不在 CoreDispatcher 上查元数据。 */
internal object EhShelfTitles {
    private data class BookPath(val id: Long, val path: String)

    fun lookup(books: Map<Long, String>): Map<Long, String> {
        if (books.isEmpty()) return emptyMap()
        val dir = EhMetaManager.ehDir()
        val meta = File(dir, EhMetaManager.DB_NAME)
        if (!meta.isFile) return emptyMap()
        val library = File(AppContextHolder.app.filesDir, "data/library.db")
        val match = File(dir, "match.db")
        return try {
            meta.readOnly().use { metaDb ->
                library.readOnly().use { libraryDb ->
                    // 刚导入时 match.db 可能还不存在；带 gid 的书仍然能取名。
                    (if (match.isFile) match.readOnly() else null).use { matchDb ->
                        books.keys.chunked(256).flatMap { ids ->
                            val paths = bookPaths(libraryDb, ids)
                            val matches = matchDb?.let { matchedGids(it, paths) }.orEmpty()
                            val idsByBook = paths.mapNotNull { book ->
                                val gid = matches[book.path] ?: EhDisplayTitle.candidate(
                                    books.getValue(book.id), book.path.substringAfterLast('/'),
                                )
                                gid?.let { book.id to it }
                            }
                            val titles = metadataTitles(metaDb, idsByBook.map { it.second }.distinct())
                            idsByBook.mapNotNull { (id, gid) -> titles[gid]?.let { id to it } }
                        }.toMap()
                    }
                }
            }
        } catch (e: SQLiteException) {
            // 数据包可能正在替换/卸载；书架仍显示本地名称，变更完成后会重新取名。
            Log.w("EhShelfTitles", "无法读取 EH 标题", e)
            emptyMap()
        }
    }

    private fun bookPaths(db: SQLiteDatabase, ids: List<Long>): List<BookPath> =
        db.rawQuery(
            "SELECT b.id, b.path FROM books b " +
                "WHERE b.id IN (${placeholders(ids.size)})",
            ids.map(Long::toString).toTypedArray(),
        ).use { c ->
            buildList { while (c.moveToNext()) add(BookPath(c.getLong(0), c.getString(1))) }
        }

    private fun matchedGids(db: SQLiteDatabase, paths: List<BookPath>): Map<String, Long> {
        if (paths.isEmpty()) return emptyMap()
        return db.rawQuery(
            "SELECT path, gid FROM matches WHERE gid IS NOT NULL AND path IN (${placeholders(paths.size)})",
            paths.map { it.path }.toTypedArray(),
        ).use { c -> buildMap { while (c.moveToNext()) put(c.getString(0), c.getLong(1)) } }
    }

    private fun File.readOnly() =
        SQLiteDatabase.openDatabase(path, null, SQLiteDatabase.OPEN_READONLY)
}

// ehmeta/1 的标题表存的是别名集，没有主标题列。与标签详情保持同一选择顺序。
internal fun metadataTitles(db: SQLiteDatabase, gids: List<Long>): Map<Long, String> {
    return buildMap {
        for (batch in gids.chunked(256)) {
            db.rawQuery(
                "SELECT gid, MIN(text) FROM title WHERE gid IN (${placeholders(batch.size)}) " +
                    "AND length(trim(text)) > 0 GROUP BY gid",
                batch.map(Long::toString).toTypedArray(),
            ).use { c -> while (c.moveToNext()) put(c.getLong(0), c.getString(1)) }
        }
    }
}

private fun placeholders(size: Int) = List(size) { "?" }.joinToString(",")
