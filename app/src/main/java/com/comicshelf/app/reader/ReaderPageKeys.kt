package com.comicshelf.app.reader

import android.view.KeyEvent

/** Samsung Air Actions sends these keys to the Activity, without requiring reader focus. */
internal class ReaderPageKeys {
    private var turn: ((Int) -> Unit)? = null

    fun attach(onTurn: (Int) -> Unit): () -> Unit {
        turn = onTurn
        return { if (turn === onTurn) turn = null }
    }

    fun onKeyDown(keyCode: Int, repeatCount: Int): Boolean {
        val onTurn = turn ?: return false
        val delta = when (keyCode) {
            KeyEvent.KEYCODE_F9 -> 1
            KeyEvent.KEYCODE_F10 -> -1
            else -> return false
        }
        if (repeatCount == 0) onTurn(delta)
        return true
    }
}

internal sealed interface PageKeyAction {
    data class Turn(val target: Int) : PageKeyAction
    data object NextBook : PageKeyAction
    data object None : PageKeyAction
}

internal fun pageTurnTarget(current: Int, count: Int, delta: Int): Int? =
    (current + delta).takeIf { it in 0 until count }

/**
 * 解析 S Pen 翻页键动作：
 *  - 未达边界 → 按页翻动；
 *  - 正向翻页（delta > 0）且已位于最后一页或连续流已到底部 → 触发下一本（含随机模式）；
 *  - 反向越界或空书 → 无动作。
 */
internal fun resolvePageKeyAction(
    current: Int,
    count: Int,
    delta: Int,
    canScrollForward: Boolean = true,
): PageKeyAction {
    if (count <= 0) return PageKeyAction.None
    if (delta > 0 && !canScrollForward) return PageKeyAction.NextBook
    val target = pageTurnTarget(current, count, delta)
    return when {
        target != null -> PageKeyAction.Turn(target)
        delta > 0 && current >= count - 1 -> PageKeyAction.NextBook
        else -> PageKeyAction.None
    }
}
