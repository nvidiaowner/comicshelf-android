package com.comicshelf.app.ehmeta

/** Download identity in EhViewer's VERSION1/2 text or CBOR map; no page-token parsing. */
internal fun ehViewerGid(bytes: ByteArray?): Int? {
    if (bytes == null || bytes.isEmpty()) return null
    val gid = if ((bytes[0].toInt() and 0xe0) == 0xa0) {
        try { EhViewerCbor(bytes).gid() } catch (_: IllegalArgumentException) { null }
    } else {
        val lines = bytes.decodeToString().lineSequence().take(4).map { it.trim() }.toList()
        val index = when {
            lines.firstOrNull() == "VERSION2" -> 2
            lines.firstOrNull()?.startsWith("VERSION") == true -> return null
            else -> 1
        }
        lines.getOrNull(index)?.toLongOrNull()
    }
    return gid?.takeIf { it in 1..Int.MAX_VALUE.toLong() }?.toInt()
}

/** Reads just the gid field and skips preceding CBOR fields (including indefinite collections). */
private class EhViewerCbor(private val bytes: ByteArray) {
    private var pos = 0
    private fun byte(): Int {
        require(pos < bytes.size)
        return bytes[pos++].toInt() and 255
    }
    private fun length(head: Int): Long {
        val n = head and 31
        if (n < 24) return n.toLong()
        if (n == 31) return -1
        require(n in 24..27)
        var result = 0L
        repeat(1 shl (n - 24)) { result = (result shl 8) or byte().toLong() }
        require(result >= 0)
        return result
    }
    private fun advance(n: Long) {
        require(n in 0..(bytes.size - pos).toLong())
        pos += n.toInt()
    }
    private fun text(): String {
        val head = byte()
        require(head shr 5 == 3)
        val n = length(head)
        val start = pos
        advance(n)
        return bytes.decodeToString(start, pos)
    }
    private fun skip() {
        val head = byte()
        val major = head shr 5
        val n = length(head)
        when (major) {
            0, 1, 7 -> require(n >= 0)
            2, 3 -> if (n >= 0) advance(n) else collection(-1, 1)
            4 -> collection(n, 1)
            5 -> collection(n, 2)
            6 -> skip()
            else -> throw IllegalArgumentException("Invalid CBOR item")
        }
    }
    private fun collection(n: Long, width: Int) {
        if (n < 0) {
            while (true) {
                require(pos < bytes.size)
                if ((bytes[pos].toInt() and 255) == 255) { pos++; return }
                repeat(width) { skip() }
            }
        }
        require(n <= bytes.size)
        repeat(n.toInt()) { repeat(width) { skip() } }
    }
    fun gid(): Long? {
        val head = byte()
        require(head shr 5 == 5)
        val count = length(head)
        var i = 0L
        while (count < 0 || i < count) {
            require(pos < bytes.size)
            if (count < 0 && (bytes[pos].toInt() and 255) == 255) return null
            if (text() == "gid") {
                val value = byte()
                require(value shr 5 == 0)
                return length(value)
            }
            skip()
            i++
        }
        return null
    }
}
