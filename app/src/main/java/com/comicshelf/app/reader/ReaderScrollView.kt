package com.comicshelf.app.reader

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.roundToInt

/**
 * 连续滚动容器（READER_VERTICAL_SCROLL_PLAN P-V4/P-V5）：
 * 竖向 = LazyColumn（上→下瀑布）；横向 = LazyRow（左→右 / 右→左连续，reverseLayout）。
 * 进入即定位 open.page；落定回写 / 外部跳转 = 双守卫（结构照抄 ReaderPager，防环）。
 * 页项 = ScrollPageItem：复用 [rememberReaderPageDisplay]，与 ZoomablePage 共享解码与缓存语义。
 */
@Composable
internal fun ReaderScrollView(
    vm: ReaderViewModel,
    open: ReaderOpenState,
    mode: ReaderMode,
    splitOn: Boolean,
    fit: Int,
    rotation: Int,
    pageKeys: ReaderPageKeys?,
    onNextBook: (() -> Unit)?,
    onToggleChrome: () -> Unit,
) {
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val vw = constraints.maxWidth
        val vh = constraints.maxHeight
        val vertical = mode.vertical
        val rtl = mode.rtl
        val context = LocalContext.current
        val budget = remember(open.bookId) { PageBudget.budgetBytes(context) }
        LaunchedEffect(budget) { vm.updateBudget(budget) }   // P-R8 断言口径
        // cap 沿用按页单页口径（windowPages(1)=6；组合窗口 ≤ pager，见计划 §7.2-4）
        val capBytes = remember(budget) { PageBudget.perPageCap(budget, PageBudget.windowPages(1)) }

        val list = rememberLazyListState(initialFirstVisibleItemIndex = open.page)
        ReaderListPageKeyEffect(pageKeys, list, vm, onNextBook)

        // 落定回写（守卫结构与 pager 同构）：settle 才 goto（persist），防环
        LaunchedEffect(list.firstVisibleItemIndex, list.isScrollInProgress) {
            if (!list.isScrollInProgress) {
                val v = list.firstVisibleItemIndex
                if (v != vm.open.value.page) vm.goto(v)
            }
        }
        // 外部跳转（滑块/书签/模式切换锚定）→ 列表（守卫防环）
        LaunchedEffect(open.page) {
            if (open.page != list.firstVisibleItemIndex && !list.isScrollInProgress) {
                if (vm.prefs.value.pageAnim) list.animateScrollToItem(open.page)
                else list.scrollToItem(open.page)
            }
        }

        val itemContent: @Composable (Int) -> Unit = { v ->
            ScrollPageItem(
                vm, open, v, splitOn, rtl, vertical, fit, rotation, capBytes,
                isTopmost = list.firstVisibleItemIndex == v,   // P-R5：仅置顶项转圈
                vw = vw, vh = vh,
            )
        }
        // 点按分区：按视口三分为准；中 1/3=工具栏，起点侧=上一页。
        val tapMod = Modifier.pointerInput(vertical, rtl, vw, vh) {
            detectTapGestures(onTap = { pos ->
                val v0 = vm.open.value.page
                if (vertical) {
                    val third = vh / 3f
                    when {
                        pos.y < third -> vm.goto(v0 - 1)
                        pos.y > 2 * third -> vm.goto(v0 + 1)
                        else -> onToggleChrome()
                    }
                } else {
                    val third = vw / 3f
                    when {
                        pos.x < third -> if (rtl) vm.goto(v0 + 1) else vm.goto(v0 - 1)
                        pos.x > 2 * third -> if (rtl) vm.goto(v0 - 1) else vm.goto(v0 + 1)
                        else -> onToggleChrome()
                    }
                }
            })
        }
        if (vertical) {
            LazyColumn(state = list, modifier = Modifier.fillMaxSize().then(tapMod)) {
                items(open.pageCount, key = { it }) { v -> itemContent(v) }
            }
        } else {
            CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
                LazyRow(state = list, reverseLayout = rtl,
                        modifier = Modifier.fillMaxSize().then(tapMod)) {
                    items(open.pageCount, key = { it }) { v -> itemContent(v) }
                }
            }
        }
    }
}

/**
 * 连续流页项（P-V5）。几何（7.3-B）：渲染矩形 = 视觉几何 × fitScale；
 * 主轴方向取全尺寸（滚动可达）、横截轴 min(渲染, 视口) 由外层 clipToBounds 居中裁切。
 * 占位（D-V9）：dims 缓存命中 → 精确主轴尺寸；未命中 → 一屏长（视口），到达后生长一次。
 */
@Composable
private fun ScrollPageItem(
    vm: ReaderViewModel,
    open: ReaderOpenState,
    v: Int,
    splitOn: Boolean,
    rtl: Boolean,
    vertical: Boolean,
    fit: Int,
    rotation: Int,
    capBytes: Long,
    isTopmost: Boolean,
    vw: Int,
    vh: Int,
) {
    val bookId = open.bookId
    val raw = SplitMode.rawOf(v, splitOn)
    val half = SplitMode.halfOf(v, splitOn)

    // 解码键不含 isTopmost——滚动中置顶翻转不得取消/重启解码
    val display = rememberReaderPageDisplay(
        vm = vm,
        bookId = bookId,
        raw = raw,
        half = half,
        capBytes = capBytes,
        isCurrent = isTopmost,
        restartOnCurrentChange = false,
        translateEnabled = open.translateEnabled,
    )
    val bmp = display.bmp
    val anim = rememberAnimSlot(vm, bookId, raw, capBytes, isTopmost, splitOn, display.original)
    val imageState = rememberUpdatedState(display.image)

    // 主轴尺寸（px）：真实位图 → dims 缓存 → 一屏占位
    val dim = if (bmp != null) (bmp.width to bmp.height) else vm.pageDimsOf(raw)
    val mainPx: Int = if (dim != null && dim.first > 0 && dim.second > 0) {
        val eW = SplitMode.effWidth(half, rtl, dim.first)
        val (wV, hV) = visualDims(eW.toFloat(), dim.second.toFloat(), rotation)
        val s = fitScale(fit, rotation, vw.toFloat(), vh.toFloat(), eW.toFloat(), dim.second.toFloat())
        (if (vertical) hV * s else wV * s).roundToInt().coerceAtLeast(1)
    } else {
        if (vertical) vh else vw
    }
    val density = LocalDensity.current
    val boxMod = if (vertical) Modifier.fillMaxWidth().height(with(density) { mainPx.toDp() })
                 else Modifier.fillMaxHeight().width(with(density) { mainPx.toDp() })

    Box(
        modifier = boxMod
            .clipToBounds()   // 横截溢出 = 居中裁切（7.3-B）
            .pointerInput(v) {
                // 单指拖动留给 LazyColumn/LazyRow；仅多指按住时阻断容器防误滚。
                awaitEachGesture {
                    awaitFirstDown(requireUnconsumed = false)
                    do {
                        val event = awaitPointerEvent()
                        if (event.changes.count { it.pressed } > 1) {
                            event.changes.forEach { it.consume() }
                        }
                    } while (event.changes.any { it.pressed })
                }
            },
        contentAlignment = Alignment.Center,
    ) {
        if (bmp != null) {
            Canvas(
                Modifier.fillMaxSize()
                    .semantics { contentDescription = "第 ${v + 1} 页" }
                    .graphicsLayer { rotationZ = rotation.toFloat() },
            ) {
                val img = imageState.value ?: return@Canvas
                val eW = SplitMode.effWidth(half, rtl, img.width)
                val s = fitScale(fit, rotation, vw.toFloat(), vh.toFloat(),
                                 eW.toFloat(), img.height.toFloat())
                val dW = (eW * s).roundToInt().coerceAtLeast(1)
                val dH = (img.height * s).roundToInt().coerceAtLeast(1)
                val dx = ((size.width - dW) / 2f).roundToInt()
                val dy = ((size.height - dH) / 2f).roundToInt()
                val animD = anim.state?.d
                if (animD != null) {
                    anim.tick.value
                    drawIntoCanvas { c ->
                        animD.setBounds(dx, dy, dx + dW, dy + dH)
                        animD.draw(c.nativeCanvas)
                    }
                } else {
                    val (sx, sw) = SplitMode.srcXWidth(half, rtl, img.width)
                    drawImage(
                        image = img,
                        srcOffset = IntOffset(sx, 0),
                        srcSize = IntSize(sw, img.height),
                        dstOffset = IntOffset(dx, dy),
                        dstSize = IntSize(dW, dH),
                        filterQuality = FilterQuality.Low,
                    )
                }
            }
        } else {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                if (isTopmost) {
                    CircularProgressIndicator(Modifier.size(22.dp), strokeWidth = 2.dp,
                                              color = Color.White.copy(alpha = 0.7f))
                    Spacer(Modifier.height(6.dp))
                }
                Text("第 ${v + 1} 页", fontSize = 11.sp, color = Color.White.copy(alpha = 0.7f))
            }
        }
    }
}
