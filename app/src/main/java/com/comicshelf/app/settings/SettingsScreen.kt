package com.comicshelf.app.settings

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.material3.OutlinedButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.comicshelf.app.core.ArchiveCache
import com.comicshelf.app.core.CoreDispatcher
import com.comicshelf.app.core.CsSettings
import com.comicshelf.app.core.NativeBridge
import com.comicshelf.app.reader.OcrBackend
import com.comicshelf.app.reader.OcrModels
import com.comicshelf.app.reader.OnnxOcr
import com.comicshelf.app.reader.ReaderMode
import com.comicshelf.app.shelf.ShelfViewModel
import com.comicshelf.app.util.SystemDocument
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(
    onBack: () -> Unit,
    onOrientationChanged: (AppOrientation) -> Unit,
    fullscreenReading: Boolean,
    onFullscreenReadingChanged: (Boolean) -> Unit,
    showReaderStatus: Boolean,
    onShowReaderStatusChanged: (Boolean) -> Unit,
    shelfVm: ShelfViewModel,
) {
    val scope = rememberCoroutineScope()
    var selftestReport by remember { mutableStateOf<String?>(null) }
    var selftestScale by remember { mutableStateOf("200000") }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("设置") },
                navigationIcon = {
                    IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "返回") }
                },
            )
        },
    ) { pad ->
        Column(
            Modifier
                .padding(pad)
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp),
        ) {
            SettingsSection("显示") {
                var orientation by remember { mutableStateOf(AppOrientation.load()) }
                SettingsChoice(
                    title = "应用屏幕方向",
                    options = AppOrientation.entries.map { it to it.label },
                    selected = orientation,
                    onSelect = {
                        it.save()
                        orientation = it
                        onOrientationChanged(it)
                    },
                )
            }
            SettingsSection("阅读") {
                SettingRow("全屏阅读") {
                    Switch(checked = fullscreenReading, onCheckedChange = onFullscreenReadingChanged)
                }
                Text("隐藏状态栏和导航栏，从屏幕边缘滑动可临时显示。", style = MaterialTheme.typography.bodySmall)
                SettingRow("阅读时显示页码、时间和电量") {
                    Switch(checked = showReaderStatus, onCheckedChange = onShowReaderStatusChanged)
                }
                Text("工具栏隐藏后，在右下角始终显示当前页码、时间与电量。", style = MaterialTheme.typography.bodySmall)
                var direction by remember { mutableStateOf(ReaderMode.defaultDirection()) }
                SettingsChoice(
                    title = "默认阅读方向",
                    options = ReaderMode.directionOptions,
                    selected = direction,
                    onSelect = {
                        ReaderMode.saveDefaultDirection(it)
                        direction = it
                    },
                )
                Text("用于未单独设置方向的书籍。", style = MaterialTheme.typography.bodySmall)
            }
            SettingsSection("数据导入与导出") {
                BackupSection()
            }
            SettingsSection("漫画翻译") {
                TranslateSection()
            }
            SettingsSection("网络书库（SMB / NAS）") {
                SmbSection(shelfVm)
            }
            SettingsSection("翻译与封面缓存") {
                TranslationCacheSection()
            }
            SettingsSection("E-Hentai 数据") {
                com.comicshelf.app.ehmeta.EhSettingsSection()
            }
            SettingsSection("性能自检") {
                OutlinedTextField(
                    selftestScale, { selftestScale = it },
                    label = { Text("规模（行数）") }, singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                Spacer(Modifier.height(8.dp))
                Button(onClick = {
                    scope.launch(Dispatchers.IO) {
                        selftestReport = try {
                            NativeBridge.selftest(
                                selftestScale.toIntOrNull() ?: 200000,
                                File(contextCacheDir(), "").absolutePath)
                        } catch (t: Throwable) {
                            "selftest crashed: ${t.message}"
                        }
                    }
                }) { Text("运行数据库自检") }
                selftestReport?.let {
                    Spacer(Modifier.height(8.dp))
                    Text(it, style = MaterialTheme.typography.bodySmall)
                }
            }
            SettingsSection("关于") {
                Text("${stringResource(com.comicshelf.app.R.string.app_name)} for Android\n核心与 Windows 版同源（SQLite WAL · 增量扫描 · 三级封面缓存 · miniz/UnRAR · stb/WebP/AVIF 解码链）。",
                     style = MaterialTheme.typography.bodySmall)
            }
            Spacer(Modifier.height(32.dp))
        }
    }
}

@Composable
private fun LocalLlmSection() {
    val scope = rememberCoroutineScope()
    var remoteFallback by remember { mutableStateOf(CsSettings.bool("llm_remote_fallback", true)) }
    var path by remember {
        mutableStateOf(CsSettings.get("llm_local_path",
            com.comicshelf.app.reader.OnDeviceTranslator.DEFAULT_LOCAL_MODEL))
    }
    var threads by remember { mutableStateOf(CsSettings.int("llm_local_threads", 4).toString()) }
    var busy by remember { mutableStateOf(false) }
    var status by remember { mutableStateOf("") }
    var sample by remember { mutableStateOf("") }
    var selectedName by remember { mutableStateOf<String?>(null) }
    var selectionError by remember { mutableStateOf<String?>(null) }

    fun refreshStatus() {
        scope.launch {
            val location = path
            val (name, detail) = withContext(Dispatchers.IO) {
                val documentName = if (SystemDocument.isDocument(location)) {
                    runCatching { SystemDocument.displayName(android.net.Uri.parse(location)) }.getOrNull()
                } else null
                val info = NativeBridge.llmLocalInfo()
                val size = runCatching { SystemDocument.withFile(location) { it.length() } }.getOrDefault(0)
                val sizeText = if (size > 0) fmtSize(size) else "文件不可读"
                documentName to "$info\n模型：${documentName ?: location}（$sizeText）"
            }
            if (location == path) {
                selectedName = name
                status = detail
            }
        }
    }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            busy = true
            selectionError = null
            val picked = withContext(Dispatchers.IO) {
                runCatching {
                    val name = SystemDocument.displayName(uri) ?: ""
                    require(name.endsWith(".gguf", ignoreCase = true)) { "请选择 .gguf 模型文件" }
                    SystemDocument.withFile(uri.toString()) {
                        require(it.canRead()) { "文件无法读取，请从本地存储选择" }
                    }
                    SystemDocument.persistRead(uri)
                    val old = CsSettings.get("llm_local_path", "")
                    if (uri.toString() != old) NativeBridge.llmLocalUnload()
                    CsSettings.set("llm_local_path", uri.toString())
                    CsSettings.save()
                    name
                }
            }
            picked.onSuccess {
                path = uri.toString()
                selectedName = it
                refreshStatus()
            }.onFailure { selectionError = it.message ?: "无法读取所选模型" }
            busy = false
        }
    }
    LaunchedEffect(Unit) { refreshStatus() }

    Column {
        Text(
            "在设备上生成译文。下载 Hy-MT2 GGUF（约 1.1 GB），用「选择 GGUF 文件」选取，可点「加载模型」确认。",
            style = MaterialTheme.typography.bodySmall,
        )
        Spacer(Modifier.height(8.dp))
        if (CsSettings.get("llm_url", "").isNotBlank()) {
            SettingRow("本机失败时改用已配置的网关") {
                Switch(checked = remoteFallback, onCheckedChange = {
                    remoteFallback = it
                    CsSettings.setBool("llm_remote_fallback", it)
                    CsSettings.save()
                })
            }
        }
        Spacer(Modifier.height(6.dp))
        OutlinedTextField(
            selectedName ?: path, { path = it; selectedName = null },
            Modifier.fillMaxWidth(), singleLine = true, label = { Text("GGUF 模型文件") },
            enabled = !busy, readOnly = selectedName != null,
        )
        if (selectedName != null) {
            TextButton(enabled = !busy, onClick = {
                path = com.comicshelf.app.reader.OnDeviceTranslator.DEFAULT_LOCAL_MODEL
                selectedName = null
            }) { Text("手动输入路径") }
        }
        OutlinedButton(enabled = !busy, onClick = {
            runCatching { picker.launch(arrayOf("*/*")) }
                .onFailure { selectionError = "无法打开系统文件选择器" }
        }) { Text("选择 GGUF 文件") }
        ModelDownloadButton("下载 Hy-MT2 GGUF",
            "https://huggingface.co/tencent/Hy-MT2-1.8B-GGUF/blob/main/Hy-MT2-1.8B-Q4_K_M.gguf")
        selectionError?.let { Text(it, color = MaterialTheme.colorScheme.error) }
        Spacer(Modifier.height(6.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            OutlinedTextField(threads, { threads = it }, Modifier.width(120.dp), singleLine = true,
                              label = { Text("线程数") })
            Spacer(Modifier.width(8.dp))
            OutlinedButton(enabled = !busy, onClick = {
                CsSettings.set("llm_local_path", path)
                CsSettings.setInt("llm_local_threads", threads.toIntOrNull() ?: 4)
                CsSettings.save()
                busy = true
                scope.launch {
                    val ok = withContext(Dispatchers.IO) {
                        NativeBridge.llmLocalLoad(path, threads.toIntOrNull() ?: 4, 4096)
                    }
                    status = if (ok) "加载成功" else "加载失败（检查路径/存储空间）"
                    refreshStatus()
                    busy = false
                }
            }) { Text(if (busy) "加载中…" else "加载模型") }
            Spacer(Modifier.width(8.dp))
            OutlinedButton(enabled = !busy, onClick = {
                busy = true
                scope.launch {
                    withContext(Dispatchers.IO) { NativeBridge.llmLocalUnload() }
                    refreshStatus()
                    busy = false
                }
            }) { Text("卸载") }
        }
        Spacer(Modifier.height(8.dp))
        OutlinedButton(enabled = !busy, onClick = {
            busy = true
            sample = ""
            scope.launch {
                val t0 = System.nanoTime()
                val r = withContext(Dispatchers.IO) {
                    if (!NativeBridge.llmLocalLoaded() &&
                        !NativeBridge.llmLocalLoad(path, threads.toIntOrNull() ?: 4, 4096)) {
                        return@withContext "（模型未加载）"
                    }
                    NativeBridge.llmLocalChat(
                        com.comicshelf.app.reader.OnDeviceTranslator.DEFAULT_LOCAL_SYS,
                        "1. あっ、先輩！おはようございます！\n2. だって今日は特別な日ですから！",
                        200, 0.7f, 0.8f, 20)
                }
                val ms = (System.nanoTime() - t0) / 1e6
                sample = r + "\n（${"%.0f".format(ms)} ms）"
                refreshStatus()
                busy = false
            }
        }) { Text("试翻一句") }
        if (sample.isNotEmpty()) {
            Spacer(Modifier.height(6.dp))
            Text(sample, style = MaterialTheme.typography.bodySmall)
        }
        if (status.isNotEmpty()) {
            Spacer(Modifier.height(6.dp))
            Text(status, style = MaterialTheme.typography.bodySmall,
                 color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
private fun SmbSection(shelfVm: ShelfViewModel) {
    val scope = rememberCoroutineScope()
    val libraries by shelfVm.libraries.collectAsState()
    val scan by shelfVm.scan.collectAsState()
    val smb = libraries.filter { it.root.startsWith("smb://", ignoreCase = true) }
    var status by remember { mutableStateOf("正在读取同步状态…") }
    var busy by remember { mutableStateOf(false) }
    var recheck by remember { mutableStateOf(0) }
    LaunchedEffect(recheck) {
        status = withContext(Dispatchers.IO) { NativeBridge.autoSyncStatus(recheck > 0) }
        busy = false
        while (true) {
            delay(1000)
            status = withContext(Dispatchers.IO) { NativeBridge.autoSyncStatus() }
        }
    }
    Column {
        Text(
            "SMB 书库支持：\n" +
                "· 目录浏览/扫描/读压缩包 全部按需随机读，不会整档下载（RAR 例外，首次会缓存）\n" +
                "· 实时同步断线后会自动重连。离线期间漏同步的文件，可在这里重扫。",
            style = MaterialTheme.typography.bodySmall,
        )
        Spacer(Modifier.height(8.dp))
        if (smb.isNotEmpty()) {
            OutlinedButton(enabled = !busy, onClick = {
                busy = true
                recheck++
            }) { Text(if (busy) "检测中…" else "重新检测") }
        }
        Text(status, style = MaterialTheme.typography.bodySmall,
             color = MaterialTheme.colorScheme.onSurfaceVariant)
        for (library in smb) {
            val scanning = scan?.running == true && scan?.libId == library.id
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text(library.name, Modifier.weight(1f))
                Spacer(Modifier.width(12.dp))
                TextButton(enabled = scan?.running != true && scan?.paused != true,
                           onClick = { shelfVm.rescan(library.id) }) {
                    Text(if (scanning) "正在重扫…" else "重扫")
                }
            }
        }
        Spacer(Modifier.height(12.dp))
        // ---- RAR 整档缓存: 占用 + 一键释放（smb:// RAR 首次打开整档落盘, 无上限）----
        var cacheTick by remember { mutableStateOf(0) }
        var confirmRelease by remember { mutableStateOf(false) }
        var releaseNote by remember { mutableStateOf<String?>(null) }
        val filesDir = remember { com.comicshelf.app.util.AppContextHolder.app.filesDir }
        val cacheStats = remember(cacheTick) { ArchiveCache.stats(filesDir) }
        Text("RAR 本地缓存：${cacheStats.files} 个文件 · ${fmtSize(cacheStats.bytes)}",
             style = MaterialTheme.typography.bodySmall)
        releaseNote?.let {
            Text(it, style = MaterialTheme.typography.bodySmall,
                 color = MaterialTheme.colorScheme.primary)
        }
        Spacer(Modifier.height(6.dp))
        OutlinedButton(onClick = { confirmRelease = true }) { Text("释放 RAR 缓存") }
        if (confirmRelease) {
            AlertDialog(
                onDismissRequest = { confirmRelease = false },
                title = { Text("释放 RAR 本地缓存？") },
                text = {
                    Column {
                        Text("将删除 SMB 远程 RAR 的本地缓存" +
                             "（${cacheStats.files} 个文件，${fmtSize(cacheStats.bytes)}）。",
                             style = MaterialTheme.typography.bodySmall)
                        Spacer(Modifier.height(8.dp))
                        Text("书库、阅读进度、翻译与封面不受影响；" +
                             "正在阅读的远程 RAR 会在再次打开时自动重新缓存。",
                             style = MaterialTheme.typography.bodySmall,
                             color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                },
                confirmButton = {
                    TextButton(onClick = {
                        scope.launch {
                            val r = withContext(Dispatchers.IO) { ArchiveCache.release(filesDir) }
                            withContext(Dispatchers.Main) {
                                cacheTick++
                                releaseNote = if (r.ok) "已释放：${r.files} 个文件（${fmtSize(r.bytes)}）"
                                              else "部分文件未能删除（已释放 ${r.files} 个）"
                                confirmRelease = false
                            }
                        }
                    }) { Text("释放", color = MaterialTheme.colorScheme.error) }
                },
                dismissButton = { TextButton(onClick = { confirmRelease = false }) { Text("取消") } },
            )
        }
    }
}

@Composable
private fun OfflineOcrSection() {
    val scope = rememberCoroutineScope()
    var backend by remember { mutableStateOf(OcrBackend.load()) }
    var modelDir by remember(backend) { mutableStateOf<File?>(null) }
    var bundledAvailable by remember { mutableStateOf<Boolean?>(null) }
    var refresh by remember { mutableStateOf(0) }
    var notice by remember { mutableStateOf<String?>(null) }
    fun selectBackend(choice: OcrBackend) {
        if (choice == backend) return
        choice.save()
        backend = choice
        notice = "已保存。重启应用后切换识字方式。"
    }
    val folderPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        val path = SystemDocument.localDirectory(uri)
        val selected = backend
        scope.launch {
            val folder = withContext(Dispatchers.IO) {
                path?.let(::File)?.takeIf { OcrModels.complete(it, selected) }?.also {
                    CsSettings.set(OcrModels.settingKey(selected), it.absolutePath)
                    CsSettings.save()
                }
            }
            if (backend == selected && folder != null) modelDir = folder
            notice = when {
                path == null -> "请选择本机存储中的模型文件夹"
                folder == null -> "所选文件夹缺少当前 OCR 模块的模型文件"
                else -> "已保存模型文件夹；重启应用后生效"
            }
        }
    }
    LaunchedEffect(backend, refresh) {
        val selected = backend
        val (folder, bundled) = withContext(Dispatchers.IO) {
            OcrModels.find(selected) to OnnxOcr.hasBundledModels()
        }
        modelDir = folder
        bundledAvailable = bundled
    }
    Column {
        val options = OcrBackend.entries.filter {
            it.needsModelFolder || bundledAvailable == true || it == backend
        }
        SettingsChoice("用什么识别", options.map { it to it.label }, backend, ::selectBackend)
        val summary = when {
            bundledAvailable == null -> "正在检查模型…"
            backend == OcrBackend.PP_OCR && bundledAvailable == true ->
                "轻量识字（PP-OCRv5）已内置，不用下载或选择文件夹。"
            backend == OcrBackend.PP_OCR -> "此安装包未内置 PP-OCRv5，请改选其他识字方式。"
            modelDir != null -> "已找到专用模型包：${modelDir?.absolutePath}"
            backend == OcrBackend.VULKAN -> "未安装 Vulkan 专用漫画模型包（ncnn 格式）。"
            backend == OcrBackend.SIMD -> "未安装 CPU SIMD 专用漫画模型包（ncnn 格式）。"
            else -> "未安装高通 NPU 专用漫画模型包（含 vl_ctx.bin）。"
        }
        Text(summary, style = MaterialTheme.typography.bodySmall)
        if (backend.needsModelFolder && bundledAvailable == true && modelDir == null) {
            Text(
                if (backend == OcrBackend.SIMD) "现在可改用内置的轻量识字，无需选文件。"
                else "缺少专用模型时可用内置的轻量识字，也可以直接选定它。",
                style = MaterialTheme.typography.bodySmall,
            )
            TextButton(onClick = { selectBackend(OcrBackend.PP_OCR) }) {
                Text("改用内置轻量识字")
            }
        }
        val detail = when (backend) {
            OcrBackend.VULKAN -> "加载专用模型后优先用显卡；显卡不可用时用 CPU。"
            OcrBackend.SIMD -> "只用 CPU，和 Vulkan 共用同一种专用包。"
            OcrBackend.NPU -> "需要支持 QNN 的安装包，以及适配设备的专用模型包。"
            OcrBackend.PP_OCR -> "适合清晰文字；复杂漫画字可能有错漏。"
        }
        Text(
            detail, style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        if (backend.needsModelFolder) {
            OutlinedButton(onClick = {
                runCatching { folderPicker.launch(null) }.onFailure { notice = "无法打开系统文件选择器" }
            }) { Text("选择专用模型文件夹") }
            TextButton(onClick = { refresh++ }) { Text("重新检测") }
            ModelDownloadButton("下载 OCR 原始模型", "https://huggingface.co/jzhang533/PaddleOCR-VL-For-Manga/tree/main")
            Text("原始权重需转换后才能用于平板。", style = MaterialTheme.typography.bodySmall)
        }
        notice?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
    }
}

@Composable
private fun ModelDownloadButton(label: String, url: String) {
    val handler = LocalUriHandler.current
    var failed by remember(url) { mutableStateOf(false) }
    TextButton(onClick = { failed = runCatching { handler.openUri(url) }.isFailure }) { Text(label) }
    if (failed) Text("无法打开下载页，请检查是否安装了浏览器。", color = MaterialTheme.colorScheme.error)
}

private fun contextCacheDir(): File =
    com.comicshelf.app.util.AppContextHolder.cacheDir

@Composable
private fun SettingsSection(title: String, content: @Composable () -> Unit) {
    Spacer(Modifier.height(20.dp))
    Text(title, style = MaterialTheme.typography.titleSmall,
         color = MaterialTheme.colorScheme.primary)
    Spacer(Modifier.height(8.dp))
    content()
}

@Composable
private fun TranslateSection() {
    val modes = listOf(
        "ondevice" to "设备识别文字",
        "backend" to "电脑处理整页",
        "sidecar" to "旧版翻译服务",
    )
    var mode by remember {
        mutableStateOf(CsSettings.get("translate_engine", "sidecar")
            .let { saved -> if (modes.any { it.first == saved }) saved else "ondevice" })
    }
    Text("选好处理方式后，在阅读时点「翻译」为这本书开启。", style = MaterialTheme.typography.bodySmall)
    SettingsChoice("由谁处理", modes, mode) {
        mode = it
        CsSettings.set("translate_engine", it)
        CsSettings.save()
    }
    when (mode) {
        "ondevice" -> {
            Text("手机或平板识别漫画里的文字。接下来选由谁把文字翻译出来。",
                 style = MaterialTheme.typography.bodySmall)
            var local by remember { mutableStateOf(CsSettings.bool("llm_local_enabled", false)) }
            SettingsChoice(
                "生成译文",
                listOf(false to "网关（如 LiteLLM）", true to "设备上的模型"),
                local,
            ) {
                if (it && !local) CsSettings.setBool("llm_remote_fallback", false)
                local = it
                CsSettings.setBool("llm_local_enabled", it)
                CsSettings.save()
            }
            Spacer(Modifier.height(6.dp))
            if (local) LocalLlmSection() else LlmGatewaySection()
            SettingsSection("文字识别（OCR）") { OfflineOcrSection() }
        }
        "backend" -> ComputerTranslationSection()
        "sidecar" -> LegacyTranslationSection()
    }
}

@Composable
private fun ComputerTranslationSection() {
    val scope = rememberCoroutineScope()
    var url by remember { mutableStateOf(CsSettings.get("backend_url", "")) }
    var status by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    Text("设备把整页发到电脑识字和翻译。这里填 ComicShelf 的 cs-backend 地址（默认 8787），不填 LiteLLM 地址。",
         style = MaterialTheme.typography.bodySmall)
    OutlinedTextField(url, { url = it; status = null }, label = { Text("电脑翻译服务地址") },
        placeholder = { Text("http://电脑的局域网IP:8787") },
        enabled = !busy, singleLine = true, modifier = Modifier.fillMaxWidth())
    Spacer(Modifier.height(8.dp))
    Row {
        Button(enabled = !busy, onClick = {
            url = com.comicshelf.app.reader.OnDeviceTranslator.normalizedBackend(url)
            CsSettings.set("backend_url", url)
            CsSettings.save()
            status = "电脑服务地址已保存"
        }) { Text("保存地址") }
        Spacer(Modifier.width(8.dp))
        TextButton(enabled = !busy && url.isNotBlank(), onClick = {
            val address = com.comicshelf.app.reader.OnDeviceTranslator.normalizedBackend(url)
            busy = true
            scope.launch {
                status = withContext(Dispatchers.IO) {
                    runCatching {
                        val conn = java.net.URL("$address/health").openConnection() as java.net.HttpURLConnection
                        try {
                            conn.connectTimeout = 4000
                            conn.readTimeout = 4000
                            val health = org.json.JSONObject(conn.inputStream.bufferedReader().use { it.readText() })
                            when {
                                !health.optBoolean("ok") -> "地址可访问，但不是可用的 ComicShelf 翻译服务"
                                health.optJSONObject("ocr")?.optBoolean("ready") == false ->
                                    "已连接，电脑端的文字识别模型还没就绪"
                                health.optJSONObject("llm")?.optBoolean("ok") == false ->
                                    "已连接，电脑端的翻译模型还没就绪"
                                else -> "已连接，电脑翻译服务可用"
                            }
                        } finally {
                            conn.disconnect()
                        }
                    }.getOrElse { "连接失败：请检查服务是否已启动、地址是否正确" }
                }
                busy = false
            }
        }) { Text(if (busy) "检测中…" else "检测连接") }
    }
    status?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
}

@Composable
private fun LegacyTranslationSection() {
    val scope = rememberCoroutineScope()
    var url by remember { mutableStateOf(CsSettings.get("translate_service_url", "")) }
    var src by remember { mutableStateOf(CsSettings.get("source_lang", "日本語")) }
    var dst by remember { mutableStateOf(CsSettings.get("target_lang", "简体中文")) }
    var status by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    Text("已在电脑上使用旧版 ComicShelf 翻译服务时选这一项。LiteLLM 请用「设备识别文字」。",
         style = MaterialTheme.typography.bodySmall)
    OutlinedTextField(url, { url = it; status = null }, label = { Text("旧版服务地址") },
        placeholder = { Text("http://电脑的局域网IP:8674") },
        enabled = !busy, singleLine = true, modifier = Modifier.fillMaxWidth())
    Row {
        OutlinedTextField(src, { src = it }, label = { Text("原文语言") },
            enabled = !busy, singleLine = true, modifier = Modifier.weight(1f))
        Spacer(Modifier.width(8.dp))
        OutlinedTextField(dst, { dst = it }, label = { Text("译文语言") },
            enabled = !busy, singleLine = true, modifier = Modifier.weight(1f))
    }
    Spacer(Modifier.height(8.dp))
    Button(enabled = !busy && url.isNotBlank(), onClick = {
        val (address, source, target) = Triple(url.trim(), src, dst)
        busy = true
        scope.launch {
            status = withContext(Dispatchers.IO) {
                runCatching {
                    NativeBridge.translateConfigure(address, source, target, -1, -1, -1,
                        CsSettings.bool("translate_enabled", false))
                    CsSettings.save()
                    val probe = org.json.JSONObject(NativeBridge.translateHealth(4000))
                    if (probe.optBoolean("ok")) "配置已保存，服务可用"
                    else "配置已保存，连接失败：${probe.optString("error")}"
                }.getOrElse { "检测失败：请检查旧版服务地址" }
            }
            busy = false
        }
    }) { Text(if (busy) "检测中…" else "保存并检测") }
    status?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
}

@Composable
private fun TranslationCacheSection() {
    val scope = rememberCoroutineScope()
    // ---- 存储占用 + 一键释放（翻译档案 + 封面缓存；均为无上限的本地缓存）---------
    var storageTick by remember { mutableStateOf(0) }
    var confirmRelease by remember { mutableStateOf(false) }
    var releaseResult by remember { mutableStateOf<String?>(null) }
    val coversDir = remember {
        java.io.File(com.comicshelf.app.util.AppContextHolder.app.filesDir, "data/covers")
    }
    val archiveKb = remember(storageTick) { NativeBridge.translateArchiveBytes() / 1024 }
    val coversKb = remember(storageTick) {
        (coversDir.listFiles()?.sumOf { it.length() } ?: 0L) / 1024
    }
    Text("翻译文本档案 $archiveKb KB · 封面缓存 $coversKb KB",
         style = MaterialTheme.typography.bodySmall)
    releaseResult?.let {
        Text(it, style = MaterialTheme.typography.bodySmall,
             color = MaterialTheme.colorScheme.primary)
    }
    Spacer(Modifier.height(6.dp))
    Button(onClick = { confirmRelease = true }) { Text("释放全部翻译与封面") }
    if (confirmRelease) {
        AlertDialog(
            onDismissRequest = { confirmRelease = false },
            title = { Text("释放全部翻译与封面？") },
            text = {
                Column {
                    Text("将删除：", style = MaterialTheme.typography.bodyMedium)
                    Text("· 翻译文本档案（$archiveKb KB，所有书的译文）",
                         style = MaterialTheme.typography.bodySmall)
                    Text("· 封面缓存（$coversKb KB）",
                         style = MaterialTheme.typography.bodySmall)
                    Spacer(Modifier.height(8.dp))
                    Text("书籍原文不受影响；已翻译的书再次打开/翻页时会按需重新翻译" +
                         "（后端模式约数秒/页），封面会自动重新生成。",
                         style = MaterialTheme.typography.bodySmall,
                         color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    scope.launch(Dispatchers.IO) {
                        com.comicshelf.app.reader.BookTranslateJob.cancel()  // 释放后队列重扫
                        val rows = NativeBridge.clearAllTextArchive()
                        NativeBridge.clearAllCovers()
                        com.comicshelf.app.core.CoverStore.clear()
                        withContext(Dispatchers.Main) {
                            storageTick++
                            releaseResult = "已释放：翻译档案 $rows 本 · " +
                                "封面 $coversKb KB（页面内位图缓存将在离开后失效）"
                            confirmRelease = false
                        }
                    }
                }) { Text("释放", color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = {
                TextButton(onClick = { confirmRelease = false }) { Text("取消") }
            },
        )
    }
}

@Composable
private fun SettingRow(label: String, trailing: @Composable () -> Unit) {
    Row(
        Modifier.fillMaxWidth().padding(vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(label, Modifier.weight(1f))
        trailing()
    }
}

private fun fmtSize(b: Long): String = when {
    b >= 1L shl 30 -> "%.2fGB".format(b / 1073741824.0)
    b >= 1L shl 20 -> "%.0fMB".format(b / 1048576.0)
    b >= 1L shl 10 -> "%.0fKB".format(b / 1024.0)
    else -> "$b B"
}
