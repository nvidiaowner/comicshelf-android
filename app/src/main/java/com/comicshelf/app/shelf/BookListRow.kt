package com.comicshelf.app.shelf

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.comicshelf.app.core.BookCell
import com.comicshelf.app.reader.BookTranslateJob

@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun BookListRow(
    cell: BookCell,
    selected: Boolean,
    job: BookTranslateJob.State?,
    lowFi: Boolean,
    onRead: () -> Unit,
    onDetails: () -> Unit,
    onLongClick: () -> Unit,
    onToggleFav: () -> Unit,
) {
    Row(Modifier.fillMaxWidth().background(
        if (selected) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surface,
        RoundedCornerShape(6.dp),
    ).padding(4.dp)) {
        CoverCell(cell, selected = false, job = job, lowFi = lowFi,
                  onClick = onRead, onLongClick = onLongClick, onToggleFav = onToggleFav,
                  modifier = Modifier.width(92.dp), showTitle = false,
                  coverDescription = "直接阅读：${cell.title}")
        Column(
            Modifier.weight(1f).heightIn(min = 128.dp)
                .semantics { contentDescription = "漫画详情：${cell.title}" }
                .combinedClickable(onClick = onDetails, onLongClick = onLongClick)
                .padding(horizontal = 12.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(cell.title, style = MaterialTheme.typography.titleMedium,
                 maxLines = 3, overflow = TextOverflow.Ellipsis)
            Text(buildList {
                add(when (cell.readState) { 2 -> "已读完"; 1 -> "在读"; else -> "未读" })
                if (cell.pages > 0) add(if (cell.lastPage > 0) "${cell.lastPage + 1} / ${cell.pages} 页" else "${cell.pages} 页")
                if (cell.favorite) add("已收藏")
                job?.let { add("翻译 ${it.done}/${it.total}" + if (it.paused) " · 已暂停" else "") }
            }.joinToString("  ·  "), style = MaterialTheme.typography.bodyMedium,
                 color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}
