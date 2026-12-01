package com.comicshelf.app.shelf

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.FavoriteBorder
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.filled.StarBorder
import androidx.compose.material.icons.filled.StarHalf
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.Alignment
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.comicshelf.app.core.CoreDispatcher
import com.comicshelf.app.core.BookCell
import com.comicshelf.app.core.NativeBridge
import com.comicshelf.app.ehmeta.EhDisplayTitle
import com.comicshelf.app.ehmeta.EhEngine
import com.comicshelf.app.ehmeta.EhTagQuery
import com.comicshelf.app.ehmeta.ehNsLabel
import com.comicshelf.app.ehmeta.ehTagLabel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun BookDetailsScreen(
    bookId: Long,
    title: String,
    onBack: () -> Unit,
    onRead: (String) -> Unit,
    onFavoriteChanged: (Boolean) -> Unit,
    onSearchTag: (EhTagQuery.TagEntry) -> Unit,
) {
    var info by remember(bookId) { mutableStateOf<EhTagQuery.BookEhInfo?>(null) }
    var meta by remember(bookId) { mutableStateOf<IntArray?>(null) }
    var fileName by remember(bookId) { mutableStateOf("") }
    var loading by remember(bookId) { mutableStateOf(true) }
    var error by remember(bookId) { mutableStateOf<String?>(null) }
    var reload by remember(bookId) { mutableIntStateOf(0) }
    var favorite by remember(bookId) { mutableStateOf(false) }
    val titleVersion by EhEngine.titleVersion.collectAsState()
    LaunchedEffect(bookId, reload, titleVersion) {
        loading = true
        error = null
        try {
            withContext(CoreDispatcher) {
                meta = NativeBridge.bookMeta(bookId)
                fileName = NativeBridge.bookFileName(bookId)
                favorite = NativeBridge.bookFavorite(bookId)
            }
            val query = EhEngine.tagQuery()
            val path = query?.pathOfBookId(bookId)
            info = if (query != null && path != null) query.bookInfo(path) else null
            if (info?.gid == -1L && !EhEngine.isBusy && query?.hasUnindexedBooks() == true) {
                EhEngine.startMatch()
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            error = "标签读取失败：${e.message}"
        } finally {
            loading = false
        }
    }
    val displayTitle = EhDisplayTitle.resolve(title, info?.ehTitle)
    Scaffold(topBar = {
        TopAppBar(title = { Text("漫画详情") }, navigationIcon = {
            IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "返回") }
        })
    }) { padding ->
        Column(Modifier.padding(padding).fillMaxSize().verticalScroll(rememberScrollState()).padding(20.dp)) {
            val pages = meta?.getOrNull(0) ?: 0
            val lastPage = meta?.getOrNull(1) ?: 0
            Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                CoverCell(BookCell(bookId, displayTitle, favorite, meta?.getOrNull(3) ?: 0, lastPage, pages),
                          selected = false, job = null, lowFi = false, onClick = { onRead(displayTitle) },
                          onLongClick = {}, onToggleFav = {}, modifier = Modifier.width(136.dp), showTitle = false,
                          coverDescription = "直接阅读：$displayTitle")
                Column(Modifier.weight(1f)) {
                    Text(displayTitle, style = MaterialTheme.typography.headlineSmall)
                    val creators = info?.tags.orEmpty().filter { it.ns == "artist" || it.ns == "group" }
                    if (creators.isNotEmpty()) {
                        Text(creators.joinToString(" · ") { it.nameZh ?: it.name },
                             style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
                             modifier = Modifier.padding(top = 8.dp))
                    }
                    info?.category?.takeIf { it.isNotBlank() }?.let { category ->
                        Surface(color = MaterialTheme.colorScheme.primary.copy(alpha = 0.15f), shape = RoundedCornerShape(4.dp),
                                modifier = Modifier.padding(top = 12.dp)) {
                            Text(category.uppercase(Locale.ROOT), Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                                 color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.labelLarge)
                        }
                    }
                    if (fileName.isNotBlank() && fileName != displayTitle) {
                        Text(fileName, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                             modifier = Modifier.padding(top = 12.dp))
                    }
                }
            }
            Spacer(Modifier.height(16.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                OutlinedButton(enabled = !loading, onClick = {
                    favorite = !favorite
                    onFavoriteChanged(favorite)
                }, modifier = Modifier.weight(1f)) {
                    Icon(if (favorite) Icons.Filled.Favorite else Icons.Filled.FavoriteBorder, null)
                    Spacer(Modifier.width(8.dp))
                    Text(if (favorite) "已收藏" else "收藏")
                }
                Button(onClick = { onRead(displayTitle) }, modifier = Modifier.weight(1f)) {
                    Text(if (lastPage > 0) "继续阅读" else "开始阅读")
                }
            }
            FlowRow(horizontalArrangement = Arrangement.spacedBy(24.dp), verticalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.padding(vertical = 18.dp)) {
                info?.tags?.filter { it.ns == "language" }?.takeIf { it.isNotEmpty() }?.let { tags ->
                    Text(tags.joinToString(" · ") { it.nameZh ?: it.name })
                }
                if (pages > 0) Text("${(lastPage + 1).coerceAtMost(pages)} / $pages 页")
                info?.filesize?.takeIf { it > 0 }?.let { Text(String.format(Locale.getDefault(), "%.1f MiB", it / 1048576.0)) }
                info?.posted?.takeIf { it > 0 }?.let { Text(SimpleDateFormat("yyyy-MM-dd", Locale.getDefault()).format(Date(it * 1000))) }
            }
            info?.rating?.takeIf { it > 0 }?.let { rating ->
                Row(Modifier.fillMaxWidth().padding(bottom = 16.dp), horizontalArrangement = Arrangement.Center,
                    verticalAlignment = Alignment.CenterVertically) {
                    repeat(5) { star ->
                        Icon(when {
                            rating >= star + 1 -> Icons.Filled.Star
                            rating >= star + 0.5 -> Icons.Filled.StarHalf
                            else -> Icons.Filled.StarBorder
                        }, null, tint = Color(0xFFF4B94B))
                    }
                    Text(String.format(Locale.getDefault(), "  %.2f", rating), style = MaterialTheme.typography.bodyMedium)
                }
            }
            HorizontalDivider()
            Spacer(Modifier.height(16.dp))
            Text("标签", style = MaterialTheme.typography.titleMedium)
            Spacer(Modifier.height(8.dp))
            when {
                loading -> CircularProgressIndicator()
                error != null -> {
                    Text(error!!, color = MaterialTheme.colorScheme.error)
                    TextButton(onClick = { reload++ }) { Text("重试") }
                }
                info == null -> Text("未载入标签数据", color = MaterialTheme.colorScheme.onSurfaceVariant)
                info!!.gid < 0 -> Text("这本漫画尚未匹配到 E-Hentai 标签", color = MaterialTheme.colorScheme.onSurfaceVariant)
                info!!.metadataMissing -> Text("已识别 GID ${info!!.gid}，本地数据包缺少这本漫画的元数据。请更新标签数据包。",
                                               color = MaterialTheme.colorScheme.onSurfaceVariant)
                info!!.tags.isEmpty() -> Text("这本漫画没有标签记录", color = MaterialTheme.colorScheme.onSurfaceVariant)
                else -> info!!.tags.groupBy { it.ns }.forEach { (namespace, tags) ->
                  Row(Modifier.fillMaxWidth().padding(top = 12.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Column(Modifier.width(76.dp).padding(top = 12.dp)) {
                        Text(ehNsLabel(namespace), style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
                        Text(namespace, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    FlowRow(Modifier.weight(1f), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        tags.forEach { tag ->
                            FilterChip(selected = false, onClick = { onSearchTag(tag) },
                                       modifier = Modifier.semantics { contentDescription = ehTagLabel(tag.ns, tag.name, tag.nameZh) }, label = {
                                Column {
                                    Text(tag.nameZh ?: tag.name)
                                    if (!tag.nameZh.isNullOrBlank()) Text(tag.name, style = MaterialTheme.typography.bodySmall)
                                }
                            })
                        }
                    }
                  }
                }
            }
        }
    }
}
