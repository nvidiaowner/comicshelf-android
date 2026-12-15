package com.comicshelf.app.ehmeta

import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.runtime.mutableStateOf
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.comicshelf.app.core.BookCell
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch

/**
 * tag 视图状态机（S2）：已选 tag（有序）+ picker 字典 + L1 结果窗口（手动分页）。
 *
 * 与 ShelfViewModel 完全独立（不互调、不合并——B3"纯平行视图"，零回归面），
 * 挂点由 AppRoot 持有（会话内保持筛选状态，退出重进不丢）。
 */
class EhTagViewModel : ViewModel() {

    data class PickerState(
        val ns: String? = null,               // null = 全部命名空间
        val query: String = "",
        val tags: List<EhTagQuery.TagEntry> = emptyList(),
        val loading: Boolean = false,
    )

    data class UiState(
        val dataReady: Boolean = false,
        val selected: List<EhTagQuery.TagEntry> = emptyList(),
        val picker: PickerState = PickerState(),
        val resultTotal: Int = 0,
        val computing: Boolean = false,
        val rows: List<BookCell> = emptyList(),
        val loadingMore: Boolean = false,
        val error: String? = null,
    )

    private val _ui = MutableStateFlow(UiState())
    val ui: StateFlow<UiState> = _ui

    private var result: EhTagQuery.Result? = null
    private var nextOffset = 0
    private var resultJob: Job? = null
    private var pageJob: Job? = null
    private var matchCheck: Job? = null
    private var pickerJob: Job? = null
    private var shownMatchVersion = -1
    private var activated = false

    private val pageSize = 60

    // ---------------------------------------------------------------- UI 状态（跨组合树存活）
    // 屏幕被移出组合（进阅读器/切屏）时 remember 状态会丢；提升到 VM 后返回时
    // 滚动位置/挑选模式原样保留。照 ShelfViewModel.gridState 既有先例（S1 起）。

    /** 结果网格滚动位置 */
    val gridState = LazyGridState()

    /** 挑选区 tag 列表滚动位置 */
    val pickerListState = LazyListState()

    /** 挑选(true)/结果(false)模式；随选中状态自动切换，用户可手动回到挑选 */
    val showPicker = mutableStateOf(true)

    // ---------------------------------------------------------------- 激活/字典

    fun activate() {
        EhEngine.ensureUpToDate()
        val q = EhEngine.tagQuery() ?: run {
            _ui.value = _ui.value.copy(dataReady = false, error = "未载入 E-Hentai 数据包")
            return
        }
        _ui.value = _ui.value.copy(dataReady = true)
        if (!activated) {
            activated = true
            shownMatchVersion = EhEngine.matchVersion
            loadPicker()
        }
        if (matchCheck?.isActive != true) {
            matchCheck = viewModelScope.launch {
                try {
                    if (!EhEngine.isBusy && q.hasUnindexedBooks()) EhEngine.startMatch()
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    android.util.Log.w("EhTagUi", "无法检查标签匹配索引", e)
                }
            }
        }
    }

    fun refreshAfterMatch() {
        if (!activated || shownMatchVersion == EhEngine.matchVersion) return
        shownMatchVersion = EhEngine.matchVersion
        if (_ui.value.selected.isNotEmpty()) recompute()
    }

    fun setPickerNs(ns: String?) {
        _ui.value = _ui.value.copy(picker = _ui.value.picker.copy(ns = ns))
        loadPicker()
    }

    fun setPickerQuery(q: String) {
        _ui.value = _ui.value.copy(picker = _ui.value.picker.copy(query = q))
        loadPicker()
    }

    private fun loadPicker() {
        pickerJob?.cancel()
        val q = EhEngine.tagQuery() ?: return
        val p = _ui.value.picker
        _ui.value = _ui.value.copy(picker = p.copy(loading = true), error = null)
        pickerJob = viewModelScope.launch {
            try {
                val list = q.tags(p.ns, p.query)
                _ui.value = _ui.value.copy(picker = _ui.value.picker.copy(tags = list, loading = false))
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _ui.value = _ui.value.copy(picker = _ui.value.picker.copy(loading = false),
                    error = "tag 字典读取失败: ${e.message}")
            }
        }
    }

    // ---------------------------------------------------------------- 选择与结果

    fun toggleTag(t: EhTagQuery.TagEntry) {
        val sel = _ui.value.selected
        val next = if (sel.any { it.rid == t.rid }) sel.filterNot { it.rid == t.rid }
                   else sel + t
        _ui.value = _ui.value.copy(selected = next)
        recompute()
    }

    /** v0.5.2 长按菜单：从 EH 标签面板点击 tag = **追加进当前检索**（已选则不动；
     *  区别于 toggleTag 的"再点移除"语义——面板点击的意图是"看这个 tag"） */
    fun pickTag(t: EhTagQuery.TagEntry) {
        val sel = _ui.value.selected
        if (sel.any { it.rid == t.rid }) return
        _ui.value = _ui.value.copy(selected = sel + t)
        recompute()
    }

    fun clearTags() {
        _ui.value = _ui.value.copy(selected = emptyList())
        recompute()
    }

    /** A detail-page tag starts a new search; the older tag panel still appends filters. */
    fun searchTag(t: EhTagQuery.TagEntry) {
        _ui.value = _ui.value.copy(selected = listOf(t))
        showPicker.value = false
        viewModelScope.launch { gridState.scrollToItem(0) }
        recompute()
    }

    /** 书籍面板跳转：按 rid 预选 */
    fun applyPreload(rid: Long?) {
        if (rid == null || rid <= 0) return
        if (_ui.value.selected.any { it.rid == rid }) return
        val q = EhEngine.tagQuery() ?: return
        viewModelScope.launch {
            val e = q.tagsByRid(longArrayOf(rid)).firstOrNull() ?: return@launch
            _ui.value = _ui.value.copy(selected = _ui.value.selected + e)
            recompute()
        }
    }

    private fun recompute() {
        resultJob?.cancel()
        pageJob?.cancel()
        result = null
        nextOffset = 0
        val sel = _ui.value.selected
        val q = EhEngine.tagQuery()
        _ui.value = _ui.value.copy(computing = sel.isNotEmpty() && q != null,
            rows = emptyList(), resultTotal = 0, loadingMore = false,
            error = if (q == null) "未载入 E-Hentai 数据包" else null)
        if (sel.isEmpty() || q == null) return
        val rids = sel.map { it.rid }.toLongArray()
        resultJob = viewModelScope.launch {
            val t0 = System.currentTimeMillis()
            try {
                val r = q.result(rids, EhEngine.matchVersion)
                val first = q.page(r, 0, pageSize)
                result = r
                nextOffset = first.nextOffset
                val total = r.total - (first.nextOffset - first.rows.size)
                _ui.value = _ui.value.copy(computing = false, resultTotal = total, rows = first.rows)
                android.util.Log.i("EhTagUi",
                    "result rids=${rids.size} total=$total first=${first.rows.size} ms=${System.currentTimeMillis() - t0}")
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _ui.value = _ui.value.copy(computing = false, error = "查询失败: ${e.message}")
            }
        }
    }

    fun loadMore() {
        val r = result ?: return
        val st = _ui.value
        // 首页未落前不触发（避免 derivedStateOf 在空列表误报 needMore → 重复 off=0 查询）
        val q = EhEngine.tagQuery() ?: return
        if (st.rows.isEmpty() || st.loadingMore || nextOffset >= r.total) return
        _ui.value = st.copy(loadingMore = true, error = null)
        val offset = nextOffset
        pageJob = viewModelScope.launch {
            val t0 = System.currentTimeMillis()
            try {
                val page = q.page(r, offset, pageSize)
                nextOffset = page.nextOffset
                val now = _ui.value
                val removed = nextOffset - offset - page.rows.size
                _ui.value = now.copy(rows = now.rows + page.rows, loadingMore = false,
                    resultTotal = now.resultTotal - removed)
                android.util.Log.i("EhTagUi",
                    "page off=$offset n=${page.rows.size} ms=${System.currentTimeMillis() - t0}")
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _ui.value = _ui.value.copy(loadingMore = false, error = "分页读取失败: ${e.message}")
            }
        }
    }

    /** 从阅读器返回标签页：等量替换已加载行，刷新阅读徽标（页码/在读）。
     *  仅当窗口未被并发扩展/重置（长度仍 == n）时替换——防丢行/串页；
     *  失败静默（徽标刷新属尽力而为，不进 error 通道）。 */
    fun refreshLoadedRows() {
        val r = result ?: return
        val n = _ui.value.rows.size
        if (n == 0) return
        val q = EhEngine.tagQuery() ?: return
        viewModelScope.launch {
            val t0 = System.currentTimeMillis()
            runCatching { q.page(r, 0, n) }
                .onSuccess { page ->
                    val fresh = page.rows
                    android.util.Log.i("EhTagUi",
                        "refresh n=$n got=${fresh.size} ms=${System.currentTimeMillis() - t0}")
                    val st = _ui.value
                    if (result === r && st.rows.size == n && fresh.size == n &&
                        fresh.map { it.id } == st.rows.map { it.id }) {
                        _ui.value = st.copy(rows = fresh)
                    }
                }
        }
    }

    /** 返回当前标签结果集中排在 [bookId] 之后的下一本（S Pen 末页切书用）。 */
    suspend fun nextBookAfter(bookId: Long): Pair<Long, String>? {
        val r = result ?: return null
        val idx = r.books.indexOfFirst { it.bookId == bookId }
        if (idx < 0 || idx + 1 >= r.books.size) return null
        val q = EhEngine.tagQuery() ?: return null
        val next = q.page(r, idx + 1, 1).rows.firstOrNull() ?: return null
        return next.id to next.title
    }

    /** 数据包变化（导入/卸载）后调用 */
    fun onDataChanged() {
        activated = false
        resultJob?.cancel()
        pageJob?.cancel()
        matchCheck?.cancel()
        pickerJob?.cancel()
        result = null
        nextOffset = 0
        _ui.value = UiState()
    }
}
