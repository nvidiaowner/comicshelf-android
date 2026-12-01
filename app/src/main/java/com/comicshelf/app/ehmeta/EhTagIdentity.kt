package com.comicshelf.app.ehmeta

internal fun ehTagLabel(ns: String, name: String, nameZh: String?): String =
    "$ns:${nameZh?.takeIf { it.isNotBlank() } ?: name}"

internal data class TagPickerFilter(val where: String, val args: List<String>)

internal fun tagPickerFilter(ns: String?, query: String?): TagPickerFilter {
    val conditions = mutableListOf<String>()
    val args = mutableListOf<String>()
    if (!ns.isNullOrEmpty()) {
        conditions += "ns=?"
        args += ns
    }
    val text = query?.trim().orEmpty()
    if (text.isNotEmpty()) {
        conditions += "(name LIKE ? OR IFNULL(name_zh,'') LIKE ?)"
        args += listOf("%$text%", "%$text%")
    }
    return TagPickerFilter(if (conditions.isEmpty()) "" else " WHERE " + conditions.joinToString(" AND "), args)
}
