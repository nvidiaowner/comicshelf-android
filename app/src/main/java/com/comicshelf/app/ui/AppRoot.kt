package com.comicshelf.app.ui

import android.os.Environment
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.viewmodel.compose.viewModel
import com.comicshelf.app.core.CsSettings
import com.comicshelf.app.ehmeta.EhEngine
import com.comicshelf.app.ehmeta.EhPhase
import com.comicshelf.app.ehmeta.EhTagScreen
import com.comicshelf.app.ehmeta.EhTagViewModel
import com.comicshelf.app.reader.ReaderPageKeys
import com.comicshelf.app.reader.ReaderScreen
import com.comicshelf.app.reader.ReaderViewModel
import com.comicshelf.app.reader.RelatedTarget
import com.comicshelf.app.reader.SETTING_READER_STATUS_BAR
import com.comicshelf.app.reader.loadBookRelatedTargets
import com.comicshelf.app.settings.AppOrientation
import com.comicshelf.app.settings.SettingsScreen
import com.comicshelf.app.shelf.BookDetailsScreen
import com.comicshelf.app.shelf.ShelfQuery
import com.comicshelf.app.shelf.ShelfScreen
import com.comicshelf.app.shelf.ShelfViewModel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

sealed class Screen {
    data object Shelf : Screen()
    data class Reader(val bookId: Long, val title: String, val forceTranslate: Boolean) : Screen()
    data object Settings : Screen()
    /** S2：E-Hentai 标签检索（rid/label 非空 = 从书籍面板跳入并预选） */
    data class EhTags(val rid: Long?, val label: String?, val returnTo: Screen = Shelf) : Screen()
    data class Details(val bookId: Long, val title: String, val returnTo: Screen) : Screen()
}

private data class RelatedChooserState(
    val title: String,
    val sourceReader: Screen.Reader,
    val targets: List<RelatedTarget>,
)

@Composable
internal fun AppRoot(
    onOpenAllFilesAccess: () -> Unit,
    onOrientationChanged: (AppOrientation) -> Unit,
    onReaderFullscreenChanged: (Boolean) -> Unit,
    readerPageKeys: ReaderPageKeys,
) {
    var screen by remember { mutableStateOf<Screen>(Screen.Shelf) }
    var fullscreenReading by remember { mutableStateOf(CsSettings.bool("reader_fullscreen", true)) }
    val setFullscreenReading: (Boolean) -> Unit = {
        CsSettings.setBool("reader_fullscreen", it)
        CsSettings.save()
        fullscreenReading = it
    }
    var showReaderStatus by remember { mutableStateOf(CsSettings.bool(SETTING_READER_STATUS_BAR, false)) }
    val setShowReaderStatus: (Boolean) -> Unit = {
        CsSettings.setBool(SETTING_READER_STATUS_BAR, it)
        CsSettings.save()
        showReaderStatus = it
    }
    LaunchedEffect(screen is Screen.Reader, fullscreenReading) {
        onReaderFullscreenChanged(screen is Screen.Reader && fullscreenReading)
    }
    // 阅读器返回打开它的页面（书架、详情或标签结果）。
    var readerOrigin by remember { mutableStateOf<Screen>(Screen.Shelf) }

    val shelfVm: ShelfViewModel = viewModel()
    val readerVm: ReaderViewModel = viewModel()
    val ehTagVm: EhTagViewModel = viewModel()
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var randomQuery by remember { mutableStateOf<ShelfQuery?>(null) }
    var bookSwitchBusy by remember { mutableStateOf(false) }
    var relatedBusy by remember { mutableStateOf(false) }
    var relatedChooser by remember { mutableStateOf<RelatedChooserState?>(null) }

    fun closeCurrentBookForSwitch() {
        val previous = readerVm.open.value.bookId
        if (previous != 0L) {
            readerVm.closeBook()
            shelfVm.refreshAfterRead(previous)
        }
    }

    fun openRandom(query: ShelfQuery, excludeId: Long) {
        if (bookSwitchBusy) return
        bookSwitchBusy = true
        randomQuery = query
        if (excludeId == 0L) readerOrigin = Screen.Shelf
        scope.launch {
            try {
                val next = shelfVm.randomBook(query, excludeId)
                if (randomQuery != query) return@launch
                if (next == null) {
                    if (excludeId == 0L) randomQuery = null
                    Toast.makeText(
                        context,
                        if (excludeId == 0L) "当前范围没有漫画" else "当前范围没有其他漫画",
                        Toast.LENGTH_SHORT,
                    ).show()
                } else {
                    closeCurrentBookForSwitch()
                    screen = Screen.Reader(next.first, next.second, false)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Toast.makeText(context, "随机阅读失败：${e.message}", Toast.LENGTH_LONG).show()
            } finally {
                bookSwitchBusy = false
            }
        }
    }

    fun openNextBook(currentReader: Screen.Reader) {
        val activeRandom = randomQuery
        if (activeRandom != null) {
            openRandom(activeRandom, currentReader.bookId)
            return
        }
        if (bookSwitchBusy) return
        bookSwitchBusy = true
        val origin = readerOrigin
        val fromEhTags = origin is Screen.EhTags || (origin as? Screen.Details)?.returnTo is Screen.EhTags
        val querySnapshot = shelfVm.query.value
        scope.launch {
            try {
                val next = if (fromEhTags) {
                    ehTagVm.nextBookAfter(currentReader.bookId)
                } else {
                    shelfVm.nextBook(querySnapshot, currentReader.bookId)
                }
                if (screen != currentReader) return@launch
                if (next == null) {
                    Toast.makeText(context, "已经是最后一本", Toast.LENGTH_SHORT).show()
                } else {
                    closeCurrentBookForSwitch()
                    if (fromEhTags) ehTagVm.refreshLoadedRows()
                    if (origin is Screen.Details) {
                        readerOrigin = origin.copy(bookId = next.first, title = next.second)
                    }
                    screen = Screen.Reader(next.first, next.second, false)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Toast.makeText(context, "切换下一本失败：${e.message}", Toast.LENGTH_SHORT).show()
            } finally {
                bookSwitchBusy = false
            }
        }
    }

    fun navigateToRelated(target: RelatedTarget, sourceReader: Screen.Reader) {
        relatedChooser = null
        closeCurrentBookForSwitch()
        when (target) {
            is RelatedTarget.EhTag -> {
                ehTagVm.searchTag(target.tag)
                screen = Screen.EhTags(target.tag.rid, target.tag.nameZh ?: target.tag.name, sourceReader)
            }
            is RelatedTarget.ShelfFolder -> {
                randomQuery = null
                shelfVm.showFolder(target.libId, target.dirRel)
                screen = Screen.Shelf
            }
            is RelatedTarget.ShelfSearch -> {
                randomQuery = null
                shelfVm.showSearch(target.libId, target.query)
                screen = Screen.Shelf
            }
        }
    }

    fun openRelatedFromRandom(sourceReader: Screen.Reader, wantSeries: Boolean) {
        if (relatedBusy || bookSwitchBusy) return
        relatedBusy = true
        scope.launch {
            try {
                val targets = loadBookRelatedTargets(
                    bookId = sourceReader.bookId,
                    title = sourceReader.title,
                    libraries = shelfVm.libraries.value,
                    fallbackLibId = randomQuery?.libId ?: shelfVm.query.value.libId,
                )
                if (screen != sourceReader) return@launch
                val list = if (wantSeries) targets.series else targets.authors
                when {
                    list.isEmpty() -> Toast.makeText(
                        context,
                        if (wantSeries) "未找到同系列漫画" else "未找到同作者信息",
                        Toast.LENGTH_SHORT,
                    ).show()
                    list.size == 1 -> navigateToRelated(list[0], sourceReader)
                    else -> relatedChooser = RelatedChooserState(
                        title = if (wantSeries) "查看同系列" else "查看同作者",
                        sourceReader = sourceReader,
                        targets = list,
                    )
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Toast.makeText(context, "查询失败：${e.message}", Toast.LENGTH_SHORT).show()
            } finally {
                relatedBusy = false
            }
        }
    }

    // S2：E-Hentai 入口可见性（仅数据就绪时出现；刷新一次取磁盘状态）
    val ehPhase by EhEngine.phase.collectAsState()
    LaunchedEffect(Unit) {
        EhEngine.refresh()
        EhEngine.ensureUpToDate()
    }
    val ehReady = ehPhase is EhPhase.Ready || ehPhase is EhPhase.Matching

    // 系统返回键（手势/三键）与界面返回按钮走同一条路径。书架主屏不拦截：保持"退出应用"的默认行为。
    val closeReader: () -> Unit = {
        randomQuery = null
        relatedChooser = null
        val st = readerVm.open.value
        readerVm.closeBook()
        shelfVm.refreshAfterRead(st.bookId)
        if (readerOrigin is Screen.EhTags || (readerOrigin as? Screen.Details)?.returnTo is Screen.EhTags) {
            ehTagVm.refreshLoadedRows()
        }
        screen = readerOrigin
    }
    val closeSettings: () -> Unit = { screen = Screen.Shelf }
    BackHandler(enabled = screen is Screen.Reader) { closeReader() }
    BackHandler(enabled = screen is Screen.Settings) { closeSettings() }
    val tagScreen = screen as? Screen.EhTags
    val detailsScreen = screen as? Screen.Details
    BackHandler(enabled = tagScreen != null) { tagScreen?.let { screen = it.returnTo } }
    BackHandler(enabled = detailsScreen != null) { detailsScreen?.let { screen = it.returnTo } }

    val hasAllFiles = remember { mutableStateOf(Environment.isExternalStorageManager()) }
    // 仅在尚未授权时低频轮询；已授权即停止协程，避免常驻空转。
    LaunchedEffect(hasAllFiles.value) {
        while (!hasAllFiles.value) {
            delay(1500)
            hasAllFiles.value = Environment.isExternalStorageManager()
        }
    }

    val current = screen
    AnimatedContent(
        current,
        // Switching books replaces the reader instead of composing two page decoders during a fade.
        contentKey = { if (it is Screen.Reader) "reader" else it },
        transitionSpec = { fadeIn(tween(180)) togetherWith fadeOut(tween(180)) },
        label = "screen",
    ) { s ->
        when (s) {
            is Screen.Shelf -> ShelfScreen(
                vm = shelfVm,
                hasAllFilesAccess = hasAllFiles.value,
                onOpenAllFilesAccess = onOpenAllFilesAccess,
                onOpenSettings = { randomQuery = null; screen = Screen.Settings },
                onOpenBook = { id, title, translate ->
                    randomQuery = null
                    readerOrigin = Screen.Shelf
                    screen = Screen.Reader(id, title, translate)
                },
                onBookDetails = { id, title -> randomQuery = null; screen = Screen.Details(id, title, Screen.Shelf) },
                onRandomRead = { openRandom(shelfVm.query.value, 0L) },
                randomBusy = bookSwitchBusy,
                onOpenEhTags = if (ehReady) {
                    { rid, label ->
                        randomQuery = null
                        ehTagVm.applyPreload(rid)
                        screen = Screen.EhTags(rid, label)
                    }
                } else null,
            )
            is Screen.Details -> BookDetailsScreen(
                bookId = s.bookId,
                title = s.title,
                onBack = { screen = s.returnTo },
                onFavoriteChanged = { favorite ->
                    scope.launch {
                        shelfVm.setFavorite(s.bookId, favorite).join()
                        if (s.returnTo is Screen.EhTags) ehTagVm.refreshLoadedRows()
                    }
                },
                onRead = { title ->
                    randomQuery = null
                    readerOrigin = s
                    screen = Screen.Reader(s.bookId, title, false)
                },
                onSearchTag = { tag ->
                    ehTagVm.searchTag(tag)
                    screen = Screen.EhTags(tag.rid, tag.name, s)
                },
            )
            is Screen.Reader -> {
                key(s.bookId) {
                    val opened by readerVm.open.collectAsState()
                    LaunchedEffect(s.bookId) {
                        if (opened.bookId != s.bookId) {
                            readerVm.openBook(s.bookId, s.title, s.forceTranslate)
                        }
                    }
                    ReaderScreen(
                        vm = readerVm,
                        onBack = closeReader,
                        fullscreenReading = fullscreenReading,
                        onFullscreenReadingChanged = setFullscreenReading,
                        showReaderStatus = showReaderStatus,
                        onShowReaderStatusChanged = setShowReaderStatus,
                        onNextBook = { openNextBook(s) },
                        onRandomNext = randomQuery?.let { query -> { openRandom(query, s.bookId) } },
                        randomBusy = bookSwitchBusy,
                        onViewSameSeries = randomQuery?.let { { openRelatedFromRandom(s, wantSeries = true) } },
                        onViewSameAuthor = randomQuery?.let { { openRelatedFromRandom(s, wantSeries = false) } },
                        relatedBusy = relatedBusy,
                        pageKeys = readerPageKeys.takeIf {
                            s == current && opened.bookId == s.bookId && !bookSwitchBusy && relatedChooser == null
                        },
                    )
                }
            }
            is Screen.Settings -> SettingsScreen(
                onBack = closeSettings,
                onOrientationChanged = onOrientationChanged,
                fullscreenReading = fullscreenReading,
                onFullscreenReadingChanged = setFullscreenReading,
                showReaderStatus = showReaderStatus,
                onShowReaderStatusChanged = setShowReaderStatus,
                shelfVm = shelfVm,
            )
            is Screen.EhTags -> EhTagScreen(
                vm = ehTagVm,
                shelfVm = shelfVm,
                onBack = { screen = s.returnTo },
                onOpenBook = { id, title, translate ->
                    randomQuery = null
                    readerOrigin = s
                    screen = Screen.Reader(id, title, translate)
                },
                onBookDetails = { id, title -> randomQuery = null; screen = Screen.Details(id, title, s) },
            )
        }
    }

    relatedChooser?.let { chooser ->
        AlertDialog(
            onDismissRequest = { relatedChooser = null },
            title = { Text(chooser.title) },
            text = {
                Column(Modifier.fillMaxWidth()) {
                    chooser.targets.forEach { target ->
                        TextButton(
                            onClick = { navigateToRelated(target, chooser.sourceReader) },
                            modifier = Modifier.fillMaxWidth(),
                        ) { Text(target.label) }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { relatedChooser = null }) { Text("取消") }
            },
        )
    }
}
