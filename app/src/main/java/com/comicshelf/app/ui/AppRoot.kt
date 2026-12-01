package com.comicshelf.app.ui

import android.os.Environment
import android.widget.Toast
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.activity.compose.BackHandler
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.viewmodel.compose.viewModel
import com.comicshelf.app.core.CsSettings
import com.comicshelf.app.ehmeta.EhEngine
import com.comicshelf.app.ehmeta.EhPhase
import com.comicshelf.app.ehmeta.EhTagScreen
import com.comicshelf.app.ehmeta.EhTagViewModel
import com.comicshelf.app.reader.ReaderScreen
import com.comicshelf.app.reader.ReaderViewModel
import com.comicshelf.app.settings.SettingsScreen
import com.comicshelf.app.shelf.ShelfScreen
import com.comicshelf.app.shelf.ShelfViewModel
import com.comicshelf.app.shelf.BookDetailsScreen
import com.comicshelf.app.shelf.ShelfQuery
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

sealed class Screen {
    data object Shelf : Screen()
    data class Reader(val bookId: Long, val title: String, val forceTranslate: Boolean) : Screen()
    data object Settings : Screen()
    /** S2：E-Hentai 标签检索（rid/label 非空 = 从书籍面板跳入并预选） */
    data class EhTags(val rid: Long?, val label: String?, val returnTo: Screen = Shelf) : Screen()
    data class Details(val bookId: Long, val title: String, val returnTo: Screen) : Screen()
}

@Composable
internal fun AppRoot(
    onOpenAllFilesAccess: () -> Unit,
    onReaderFullscreenChanged: (Boolean) -> Unit,
) {
    var screen by remember { mutableStateOf<Screen>(Screen.Shelf) }
    var fullscreenReading by remember { mutableStateOf(CsSettings.bool("reader_fullscreen", true)) }
    val setFullscreenReading: (Boolean) -> Unit = {
        CsSettings.setBool("reader_fullscreen", it)
        CsSettings.save()
        fullscreenReading = it
    }
    androidx.compose.runtime.LaunchedEffect(screen is Screen.Reader, fullscreenReading) {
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
    var randomBusy by remember { mutableStateOf(false) }

    fun openRandom(query: ShelfQuery, excludeId: Long) {
        if (randomBusy) return
        randomBusy = true
        randomQuery = query
        if (excludeId == 0L) readerOrigin = Screen.Shelf
        scope.launch {
            try {
                val next = shelfVm.randomBook(query, excludeId)
                if (randomQuery != query) return@launch
                if (next == null) {
                    if (excludeId == 0L) randomQuery = null
                    Toast.makeText(context, if (excludeId == 0L) "当前范围没有漫画" else "当前范围没有其他漫画", Toast.LENGTH_SHORT).show()
                } else {
                    val previous = readerVm.open.value.bookId
                    if (previous != 0L) {
                        readerVm.closeBook()
                        shelfVm.refreshAfterRead(previous)
                    }
                    screen = Screen.Reader(next.first, next.second, false)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Toast.makeText(context, "随机阅读失败：${e.message}", Toast.LENGTH_LONG).show()
            } finally {
                randomBusy = false
            }
        }
    }

    // S2：E-Hentai 入口可见性（仅数据就绪时出现；刷新一次取磁盘状态）
    val ehPhase by EhEngine.phase.collectAsState()
    androidx.compose.runtime.LaunchedEffect(Unit) {
        EhEngine.refresh()
        EhEngine.ensureUpToDate()
    }
    val ehReady = ehPhase is EhPhase.Ready || ehPhase is EhPhase.Matching

    // 系统返回键（手势/三键）与界面返回按钮走同一条路径（此前系统返回无人处理，
    // 阅读器/设置里按返回会直接退到桌面）。书架主屏不拦截：保持"退出应用"的默认行为。
    val closeReader: () -> Unit = {
        randomQuery = null
        // closeBook 末尾会重置 open；先捕获当前书 id（失败/未打开=0）
        val st = readerVm.open.value
        readerVm.closeBook()
        // 刷新阅读徽标/页数；普通查询只 patch 这一本，不重建 Pager
        shelfVm.refreshAfterRead(st.bookId)
        // 来源是标签检索页时：等量刷新其已加载行的阅读徽标（滚动位/模式由该页 VM 状态保持）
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

    val hasAllFiles = remember {
        mutableStateOf(Environment.isExternalStorageManager())
    }
    androidx.compose.runtime.LaunchedEffect(Unit) {
        while (true) {
            hasAllFiles.value = Environment.isExternalStorageManager()
            kotlinx.coroutines.delay(2000)
        }
    }

    val current = screen
    androidx.compose.animation.AnimatedContent(
        current,
        // Switching random books replaces the reader instead of composing two page decoders during a fade.
        contentKey = { if (it is Screen.Reader) "reader" else it },
        transitionSpec = {
            if (targetState is Screen.Reader) {
                (fadeIn(androidx.compose.animation.core.tween(180))) togetherWith
                    (fadeOut(androidx.compose.animation.core.tween(180)))
            } else {
                (fadeIn(androidx.compose.animation.core.tween(180))) togetherWith
                    (fadeOut(androidx.compose.animation.core.tween(180)))
            }
        },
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
                randomBusy = randomBusy,
                onOpenEhTags = if (ehReady) {
                    { rid, label ->
                        randomQuery = null
                        // 预选 = 一次性导航意图，必须在点击时刻执行；不可退回 EhTagScreen 的组合副作用
                        // （阅读器返回重进组合树会重放，把用户已删的预载 tag 加回来）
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
                androidx.compose.runtime.LaunchedEffect(s.bookId) {
                    if (opened.bookId != s.bookId) {
                        readerVm.openBook(s.bookId, s.title, s.forceTranslate)
                    }
                }
                ReaderScreen(
                    vm = readerVm,
                    onBack = closeReader,
                    fullscreenReading = fullscreenReading,
                    onFullscreenReadingChanged = setFullscreenReading,
                    onRandomNext = randomQuery?.let { query -> { openRandom(query, s.bookId) } },
                    randomBusy = randomBusy,
                )
              }
            }
            is Screen.Settings -> SettingsScreen(
                onBack = closeSettings,
                fullscreenReading = fullscreenReading,
                onFullscreenReadingChanged = setFullscreenReading,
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
}
