package com.comicshelf.app.settings

import android.database.sqlite.SQLiteDatabase
import android.net.Uri
import androidx.activity.compose.LocalActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import com.comicshelf.app.ComicShelfApp
import com.comicshelf.app.core.CsSettings
import com.comicshelf.app.core.DataBackup
import com.comicshelf.app.core.NativeBridge
import com.comicshelf.app.ehmeta.EhEngine
import com.comicshelf.app.ehmeta.EhMetaManager
import com.comicshelf.app.reader.BookTranslateJob
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Composable
internal fun BackupSection() {
    val context = LocalContext.current
    val activity = LocalActivity.current
    val scope = rememberCoroutineScope()
    var busy by remember { mutableStateOf<String?>(null) }
    var status by remember { mutableStateOf(if ((context.applicationContext as ComicShelfApp).restoredBackup) "备份已导入。" else "") }
    var confirmImport by remember { mutableStateOf<Uri?>(null) }
    var imported by remember { mutableStateOf(false) }

    fun transfer(uri: Uri, restore: Boolean) {
        busy = if (restore) "正在校验并准备导入…" else "正在导出备份…"
        status = ""
        scope.launch {
            try {
                withContext(Dispatchers.IO) {
                    check(!EhEngine.isBusy) { "请等待 E-Hentai 数据处理完成后再操作" }
                    check(NativeBridge.scanProgress()?.firstOrNull() != 1L) { "请等待扫描完成后再操作" }
                    check(!BookTranslateJob.state.value.running) { "请先暂停后台翻译" }
                    val resolver = context.contentResolver
                    if (restore) {
                        val input = resolver.openInputStream(uri) ?: throw IOException("无法读取所选备份")
                        input.use {
                            DataBackup.stage(it, context.filesDir, EhMetaManager.ehDir()) { database ->
                                SQLiteDatabase.openDatabase(database.path, null, SQLiteDatabase.OPEN_READONLY).use { db ->
                                    db.rawQuery("PRAGMA quick_check", null).use { rows ->
                                        check(rows.moveToFirst() && rows.getString(0) == "ok") { "数据库已损坏：${database.name}" }
                                    }
                                }
                            }
                        }
                    } else {
                        CsSettings.save()
                        val scratch = File(context.cacheDir, "data-backup").apply { mkdirs() }
                        val models = BackupModels.prepare(scratch)
                        val output = resolver.openOutputStream(uri, "wt") ?: throw IOException("无法写入所选位置")
                        output.use {
                            DataBackup.export(context.filesDir, EhMetaManager.ehDir(), scratch, it,
                                              settings = models.settings, models = models.files) { source, target ->
                                NativeBridge.backupDatabase(source.path, target.path)
                            }
                        }
                    }
                }
                if (restore) imported = true else status = "备份已导出。可在 ComicShelf 或 sgoucomic 中导入。"
            } catch (e: Exception) {
                if (e is CancellationException) throw e
                status = "${if (restore) "导入" else "导出"}失败：${e.message}"
            } finally {
                busy = null
            }
        }
    }

    val export = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/zip")) { uri ->
        uri?.let { transfer(it, restore = false) }
    }
    val selectImport = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        confirmImport = uri
    }
    Text("备份书库、进度、收藏、书签、全部设置、译文和 EH 数据。模型路径自动接续，私有模型随备份打包；不含漫画原文件或可重建缓存。",
         style = MaterialTheme.typography.bodySmall)
    Text("备份包含 NAS 登录信息和网关密钥，请保存在可信位置。", style = MaterialTheme.typography.bodySmall)
    OutlinedButton(onClick = {
        val date = SimpleDateFormat("yyyyMMdd-HHmmss", Locale.ROOT).format(Date())
        export.launch("${context.getString(com.comicshelf.app.R.string.app_name)}-backup-$date.zip")
    }) { Text("导出数据") }
    OutlinedButton(onClick = { selectImport.launch(arrayOf("application/zip", "application/octet-stream")) }) { Text("导入数据") }
    if (status.isNotEmpty()) Text(status, style = MaterialTheme.typography.bodySmall)

    confirmImport?.let { uri ->
        AlertDialog(
            onDismissRequest = { confirmImport = null },
            title = { Text("用备份替换当前数据？") },
            text = { Text("会替换书库、设置和标签数据，不会删除漫画原文件。模型路径会自动接续，无需重新选择。导入前会完整校验；完成后需退出并重新打开应用。") },
            confirmButton = { TextButton(onClick = { confirmImport = null; transfer(uri, restore = true) }) { Text("导入并替换") } },
            dismissButton = { TextButton(onClick = { confirmImport = null }) { Text("取消") } },
        )
    }
    busy?.let { message ->
        AlertDialog(onDismissRequest = {}, title = { Text(message) },
                    text = { Column { CircularProgressIndicator(); Text("请保持应用打开。") } }, confirmButton = {})
    }
    if (imported) {
        AlertDialog(
            onDismissRequest = {},
            title = { Text("备份校验完成") },
            text = { Text("退出后重新打开应用，即可使用导入的数据。") },
            confirmButton = { TextButton(onClick = {
                activity?.finishAffinity()
                android.os.Process.killProcess(android.os.Process.myPid())
            }) { Text("退出并应用") } },
        )
    }
}
