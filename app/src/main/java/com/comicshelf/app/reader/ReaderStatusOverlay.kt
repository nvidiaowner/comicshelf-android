package com.comicshelf.app.reader

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import androidx.core.content.ContextCompat
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

internal const val READER_HUD_AUTO_HIDE_MS = 1500L
internal const val SETTING_READER_STATUS_BAR = "reader_status_bar"

/** 纯函数（单测锁定）：进入阅读后是否满足自动隐藏 HUD 的条件。 */
internal fun shouldAutoHideHud(
    bookId: Long,
    pageCount: Int,
    chromeVisible: Boolean,
    userInteracted: Boolean,
    modalOpen: Boolean,
): Boolean = bookId != 0L && pageCount > 0 && chromeVisible && !userInteracted && !modalOpen

/** 纯函数（单测锁定）：格式化阅读角落状态信息（页码 · 时间 · 电量）。 */
internal fun formatReaderStatus(
    page: Int,
    pageCount: Int,
    timeText: String,
    batteryPct: Int?,
    charging: Boolean = false,
): String {
    val parts = ArrayList<String>(3)
    if (pageCount > 0) {
        val current = (page + 1).coerceIn(1, pageCount)
        parts.add("$current/$pageCount")
    }
    if (timeText.isNotBlank()) parts.add(timeText)
    if (batteryPct != null && batteryPct in 0..100) {
        parts.add(if (charging) "⚡$batteryPct%" else "$batteryPct%")
    }
    return parts.joinToString("  ·  ")
}

private data class SystemStatusSnapshot(
    val timeText: String,
    val batteryPct: Int?,
    val charging: Boolean,
)

private fun currentTimeText(): String =
    SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date())

private fun parseBattery(intent: Intent?): Pair<Int?, Boolean> {
    if (intent == null) return null to false
    val level = intent.getIntExtra(BatteryManager.EXTRA_LEVEL, -1)
    val scale = intent.getIntExtra(BatteryManager.EXTRA_SCALE, -1)
    val pct = if (level >= 0 && scale > 0) ((level * 100) / scale).coerceIn(0, 100) else null
    val status = intent.getIntExtra(BatteryManager.EXTRA_STATUS, -1)
    val charging = status == BatteryManager.BATTERY_STATUS_CHARGING ||
        status == BatteryManager.BATTERY_STATUS_FULL
    return pct to charging
}

/**
 * HUD 隐藏后出现的轻量状态信息条（页码 · 时间 · 电量）。
 * 仅在显示期间注册系统广播（ACTION_TIME_TICK + ACTION_BATTERY_CHANGED），零定时轮询开销；
 * 不消费点击/滑动事件，放在右下角安全区内避免遮挡对白和顶部翻译提示。
 */
@Composable
internal fun ReaderStatusOverlay(
    page: Int,
    pageCount: Int,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    var snapshot by remember {
        val initialBattery = context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        val (pct, charging) = parseBattery(initialBattery)
        mutableStateOf(SystemStatusSnapshot(currentTimeText(), pct, charging))
    }

    DisposableEffect(context) {
        val filter = IntentFilter().apply {
            addAction(Intent.ACTION_TIME_TICK)
            addAction(Intent.ACTION_TIME_CHANGED)
            addAction(Intent.ACTION_TIMEZONE_CHANGED)
            addAction(Intent.ACTION_BATTERY_CHANGED)
        }
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(ctx: Context?, intent: Intent?) {
                when (intent?.action) {
                    Intent.ACTION_BATTERY_CHANGED -> {
                        val (pct, charging) = parseBattery(intent)
                        snapshot = snapshot.copy(batteryPct = pct, charging = charging)
                    }
                    Intent.ACTION_TIME_TICK,
                    Intent.ACTION_TIME_CHANGED,
                    Intent.ACTION_TIMEZONE_CHANGED -> {
                        snapshot = snapshot.copy(timeText = currentTimeText())
                    }
                }
            }
        }
        val sticky = ContextCompat.registerReceiver(
            context, receiver, filter, ContextCompat.RECEIVER_NOT_EXPORTED,
        )
        val (pct, charging) = parseBattery(sticky)
        snapshot = SystemStatusSnapshot(
            timeText = currentTimeText(),
            batteryPct = pct ?: snapshot.batteryPct,
            charging = if (sticky != null) charging else snapshot.charging,
        )
        onDispose {
            runCatching { context.unregisterReceiver(receiver) }
        }
    }

    val text = formatReaderStatus(page, pageCount, snapshot.timeText, snapshot.batteryPct, snapshot.charging)
    if (text.isEmpty()) return

    Surface(
        color = Color.Black.copy(alpha = 0.55f),
        shape = RoundedCornerShape(6.dp),
        modifier = modifier
            .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Bottom + WindowInsetsSides.Horizontal))
            .padding(horizontal = 10.dp, vertical = 6.dp),
    ) {
        Text(
            text = text,
            color = Color.White.copy(alpha = 0.88f),
            style = TextStyle(fontSize = 11.sp, fontFeatureSettings = "tnum"),
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
        )
    }
}
