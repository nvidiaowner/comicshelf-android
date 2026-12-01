package com.comicshelf.app.ehmeta

internal data class EhTagPath(val gid: Long, val path: String)
internal data class EhTagHit(val bookId: Long, val gid: Long)

/** Index paths are historical; only paths still resolving to a book can contribute hits. */
internal fun liveTagHits(
    matches: List<EhTagPath>,
    bookIdsByPath: Map<String, List<Long>>,
): List<EhTagHit> = buildList {
    for ((gid, path) in matches) {
        for (id in bookIdsByPath[path].orEmpty()) add(EhTagHit(id, gid))
    }
}
