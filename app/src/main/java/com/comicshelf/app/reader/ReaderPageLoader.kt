package com.comicshelf.app.reader

import android.graphics.Bitmap
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.withTimeoutOrNull

/**
 * 组合项持有的页位图及缓存的 [ImageBitmap]（书号/页号随值走——槽位复用绝不显示他页，
 * 且避免在 Canvas 每帧重绘时重复分配 AndroidImageBitmap 包装对象）。
 */
internal class DecodedPage(
    val bookId: Long,
    val page: Int,
    val bmp: Bitmap,
    val image: ImageBitmap = bmp.asImageBitmap(),
)

internal class PageDisplayState(
    val original: Bitmap?,
    val bmp: Bitmap?,
    val image: ImageBitmap?,
)

/**
 * 按页容器（ZoomablePage）与连续滚动容器（ScrollPageItem）共用的单页解码与译文叠加状态：
 *  - 位图由组合项持有（进入窗口即解码，离开窗口协程取消 → 位图自然释放）；
 *  - 译文叠加通过 [ReaderViewModel.trCacheVersion] 事件驱动刷新，零空转轮询；
 *  - [ImageBitmap] 仅在位图实例变更时创建一次，避免绘制期每帧分配。
 */
@Composable
internal fun rememberReaderPageDisplay(
    vm: ReaderViewModel,
    bookId: Long,
    raw: Int,
    half: Int,
    capBytes: Long,
    isCurrent: Boolean,
    restartOnCurrentChange: Boolean,
    translateEnabled: Boolean,
): PageDisplayState {
    val currentKey: Any = if (restartOnCurrentChange) isCurrent else Unit
    val decoded by produceState<DecodedPage?>(null, bookId, raw, capBytes, currentKey) {
        if (value?.let { it.bookId == bookId && it.page == raw } == true) {
            return@produceState
        }
        var attempt = 0
        while (attempt < MAX_LOAD_ATTEMPTS) {
            vm.awaitAdmission(raw)
            val job = async {
                vm.decodePageItem(bookId, raw, half, capBytes, foreground = isCurrent)
            }
            val b = withTimeoutOrNull(STUCK_LOAD_MS) { job.await() }
            if (b == null) {
                job.cancel()
            } else {
                value = DecodedPage(bookId, raw, b)
                vm.onItemDecoded(raw, b)
                return@produceState
            }
            attempt++
            if (attempt < MAX_LOAD_ATTEMPTS) delay(RETRY_DELAY_MS)
        }
    }
    LaunchedEffect(isCurrent, raw) {
        if (isCurrent) vm.noteVisiblePage(raw)
    }
    DisposableEffect(bookId, raw) {
        onDispose { vm.unregisterBorrowed(raw, decoded?.bmp) }
    }

    val validDecoded = decoded?.takeIf { it.bookId == bookId && it.page == raw }
    val original = validDecoded?.bmp
    val translated = if (translateEnabled) {
        val trVersion by vm.trCacheVersion.collectAsState()
        remember(raw, trVersion) { vm.translatedAt(raw) }
    } else null
    val translatedImage = remember(translated) { translated?.asImageBitmap() }
    val bmp = if (translateEnabled && translated != null) translated else original
    val image = if (translateEnabled && translatedImage != null) translatedImage else validDecoded?.image
    return PageDisplayState(original, bmp, image)
}
