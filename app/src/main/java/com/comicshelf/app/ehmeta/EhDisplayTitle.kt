package com.comicshelf.app.ehmeta

internal object EhDisplayTitle {
    // 仅识别 EH 的 5–9 位 gid 加连字符；保留年份、卷号、纯数字和没有书名的文件名。
    private val namedGid = Regex("""([1-9][0-9]{4,8})\s*-\s*(\S.*)""")

    fun candidate(title: String, fileName: String): Long? {
        for (name in listOf(fileName, title)) {
            EhV3.gidFromName(name).takeIf { it > 0 }?.let { return it.toLong() }
        }
        return null
    }

    fun resolve(fileTitle: String, metadataTitle: String? = null): String {
        val title = metadataTitle?.trim()?.takeIf { it.isNotEmpty() } ?: fileTitle
        return namedGid.matchEntire(title.trim())?.groupValues?.get(2) ?: title
    }
}
