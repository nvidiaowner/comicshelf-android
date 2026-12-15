package com.comicshelf.app.util

import android.content.Intent
import android.net.Uri
import android.provider.DocumentsContract
import android.provider.OpenableColumns
import android.system.Os
import android.system.OsConstants
import java.io.File
import java.io.IOException

/** SAF selections for native consumers that need a seekable file or an actual local directory. */
internal object SystemDocument {
    private val resolver get() = AppContextHolder.app.contentResolver

    fun displayName(uri: Uri): String? =
        resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use {
            if (it.moveToFirst()) it.getString(0) else null
        }

    fun persistRead(uri: Uri) = resolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)

    fun isDocument(location: String) = location.startsWith("content://")

    /** Keep the descriptor open until ZipFile/native mmap has opened the same file. No large-file copy. */
    fun <T> withFile(location: String, block: (File) -> T): T {
        if (!isDocument(location)) return block(File(location))
        val fd = resolver.openFileDescriptor(Uri.parse(location), "r") ?: throw IOException("文件无法读取")
        return fd.use {
            try {
                Os.lseek(it.fileDescriptor, 0L, OsConstants.SEEK_SET)
            } catch (_: android.system.ErrnoException) {
                throw IOException("请先把文件下载到设备，再从本地存储选择")
            }
            block(File("/proc/self/fd/${it.fd}"))
        }
    }

    fun localDirectory(uri: Uri): String? {
        if (uri.authority != "com.android.externalstorage.documents") return null
        val id = DocumentsContract.getTreeDocumentId(uri)
        val volume = id.substringBefore(':', "")
        val sub = id.substringAfter(':', "").trim('/')
        val base = when {
            volume == "primary" -> android.os.Environment.getExternalStorageDirectory().absolutePath
            volume.matches(Regex("[0-9A-Fa-f]{4}-[0-9A-Fa-f]{4}")) -> "/storage/$volume"
            else -> return null
        }
        return if (sub.isEmpty()) base else "$base/$sub"
    }
}
