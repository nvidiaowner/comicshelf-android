package com.comicshelf.app.reader

import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.pager.PagerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.launch

@Composable
private fun ReaderPageKeyEffect(keys: ReaderPageKeys?, turn: suspend (Int) -> Boolean) {
    if (keys == null) return
    val requests = remember(keys) { Channel<Int>(Channel.BUFFERED) }
    val latestTurn by rememberUpdatedState(turn)
    DisposableEffect(keys, requests) {
        val detach = keys.attach { requests.trySend(it) }
        onDispose(detach)
    }
    LaunchedEffect(requests) {
        // Process clicks in order. If a touch interrupts a turn, only that turn is canceled.
        // Returning true signals a book switch, draining buffered presses to avoid skipping books.
        for (delta in requests) {
            var switched = false
            launch { switched = latestTurn(delta) }.join()
            if (switched) {
                while (requests.tryReceive().isSuccess) { /* drop queued presses during book switch */ }
            }
        }
    }
}

@Composable
internal fun ReaderPagerPageKeyEffect(
    keys: ReaderPageKeys?,
    pager: PagerState,
    vm: ReaderViewModel,
    onNextBook: (() -> Unit)? = null,
) {
    val latestNextBook by rememberUpdatedState(onNextBook)
    ReaderPageKeyEffect(keys) { delta ->
        // Move by a pager slot: one page, split half, landscape spread, or EPUB section.
        when (val action = resolvePageKeyAction(pager.currentPage, pager.pageCount, delta)) {
            is PageKeyAction.Turn -> {
                if (vm.prefs.value.pageAnim) pager.animateScrollToPage(action.target)
                else pager.scrollToPage(action.target)
                false
            }
            PageKeyAction.NextBook -> {
                val cb = latestNextBook ?: return@ReaderPageKeyEffect false
                cb()
                true
            }
            PageKeyAction.None -> false
        }
    }
}

@Composable
internal fun ReaderListPageKeyEffect(
    keys: ReaderPageKeys?,
    list: LazyListState,
    vm: ReaderViewModel,
    onNextBook: (() -> Unit)? = null,
) {
    val latestNextBook by rememberUpdatedState(onNextBook)
    ReaderPageKeyEffect(keys) { delta ->
        val action = resolvePageKeyAction(
            current = list.firstVisibleItemIndex,
            count = vm.open.value.pageCount,
            delta = delta,
            canScrollForward = list.canScrollForward,
        )
        when (action) {
            is PageKeyAction.Turn -> {
                if (vm.prefs.value.pageAnim) list.animateScrollToItem(action.target)
                else list.scrollToItem(action.target)
                false
            }
            PageKeyAction.NextBook -> {
                val cb = latestNextBook ?: return@ReaderPageKeyEffect false
                cb()
                true
            }
            PageKeyAction.None -> false
        }
    }
}
