package xyz.asitanokibou.player.ui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import xyz.asitanokibou.player.baidu.model.BaiduFile
import xyz.asitanokibou.player.core.HlsPaths
import xyz.asitanokibou.player.data.MovieInfo
import xyz.asitanokibou.player.data.MovieRepository
import xyz.asitanokibou.player.watchlater.WatchLaterStore

/** 列表条目:网盘目录 + 影片详情(详情异步填充,可能为 null) */
data class MovieListItem(
    val dir: BaiduFile,
    val info: MovieInfo? = null,
) {
    /** 目录名即番号 */
    val fanCode: String get() = HlsPaths.toRelativePath(dir.path)

    /** 条目唯一标识(番号):列表 key、互斥展开与删除标记都用它 */
    val key: String get() = fanCode
}

class MovieListState(
    private val repository: MovieRepository,
    private val watchLaterStore: WatchLaterStore? = null,
    private val scope: CoroutineScope,
) {
    var loading by mutableStateOf(true)
        private set
    var error by mutableStateOf<String?>(null)
        private set
    var loadingMore by mutableStateOf(false)
        private set
    var loadMoreError by mutableStateOf<String?>(null)
        private set
    var items by mutableStateOf<List<MovieListItem>>(emptyList())
        private set
    var hasMore by mutableStateOf(true)
        private set
    var sortOrder by mutableStateOf("time")
        private set
    var sortDesc by mutableStateOf(true)
        private set

    /** 正在删除的目录 key（番号，用于 UI 显示 loading）；null 表示无删除进行中 */
    var deleting by mutableStateOf<String?>(null)
        private set
    /** 最近一次删除的提示（跨账号汇总，自足的一句话），UI 消费后调用 [clearDeleteNotice] 清除 */
    var deleteNotice by mutableStateOf<String?>(null)
        private set

    // ---------- 搜索态 ----------

    var searchMode by mutableStateOf(false)
        private set
    var searchQuery by mutableStateOf("")
        private set
    var searching by mutableStateOf(false)
        private set
    var searchError by mutableStateOf<String?>(null)
        private set
    var searchItems by mutableStateOf<List<MovieListItem>>(emptyList())
        private set
    var searchTotal by mutableStateOf(0)
        private set

    /** 当前模式（列表 / 搜索）下是否还有下一页；列表的 [hasMore] 不被搜索污染，退出搜索即恢复 */
    val canLoadMore: Boolean
        get() = if (searchMode) searchItems.size < searchTotal else hasMore

    private var page = 1

    /** 搜索任务句柄；[searchSeq] 递增保证过期结果不写回状态 */
    private var searchJob: Job? = null
    private var searchSeq = 0

    /** 全量匹配集(始终已按当前排序排好);搜索态分页从本地切片 */
    private var searchMatched = emptyList<MovieListItem>()

    /** 搜索态改过排序：列表已与当前排序不一致，退出搜索时按新排序重拉 */
    private var sortDirty = false

    fun loadFirstPage() {
        loading = true
        error = null
        loadMoreError = null
        items = emptyList()
        page = 1
        hasMore = true
        scope.launch {
            try {
                items = fetchPage(1)
            } catch (e: Exception) {
                error = e.message ?: e::class.java.simpleName
            } finally {
                loading = false
            }
        }
    }

    fun loadMore() {
        if (searchMode) {
            if (loadingMore || !canLoadMore) return
            // 本地切片追加下一页:searchItems 始终是 searchMatched 的有序前缀
            searchItems = searchMatched.take(searchItems.size + MovieRepository.DEFAULT_PAGE_SIZE)
            return
        }
        if (loadingMore || !hasMore) return
        loadingMore = true
        loadMoreError = null
        scope.launch {
            try {
                items = items + fetchPage(page)
            } catch (e: Exception) {
                loadMoreError = e.message ?: e::class.java.simpleName
            } finally {
                loadingMore = false
            }
        }
    }

    fun refresh(onComplete: (() -> Unit)? = null) {
        if (searchMode) {
            // 搜索态下拉刷新 = 按当前查询词重新搜一次
            val q = searchQuery.trim()
            if (q.isEmpty()) onComplete?.invoke()
            else launchSearch(q, debounceMs = 0, onComplete = onComplete)
            return
        }
        scope.launch {
            try {
                // 刷新即重新开始分页:重置页码与 hasMore,否则上一轮"已经到底"后无法再加载
                hasMore = true
                items = fetchPage(1)
                loadMoreError = null
                error = null
            } catch (e: Exception) {
                error = e.message ?: e::class.java.simpleName
            } finally {
                onComplete?.invoke()
            }
        }
    }

    /** 取第 [pageNo] 页并推进页码;详情异步回填,不阻塞列表显示 */
    private suspend fun fetchPage(pageNo: Int): List<MovieListItem> {
        val files = repository.directories(
            page = pageNo,
            limit = MovieRepository.DEFAULT_PAGE_SIZE,
            order = sortOrder,
            desc = sortDesc,
        )
        page = pageNo + 1
        if (files.size < MovieRepository.DEFAULT_PAGE_SIZE) hasMore = false
        fetchDetails(files.map { HlsPaths.toRelativePath(it.path) })
        return files.map { MovieListItem(it) }
    }

    /** 按番号批量查详情并原地回填;不阻塞列表,失败静默回退显示番号 */
    private fun fetchDetails(fanCodes: List<String>) {
        if (fanCodes.isEmpty()) return
        scope.launch {
            val infoMap = repository.movieInfo(fanCodes)
            if (infoMap.isEmpty()) return@launch
            // 按番号匹配当前列表/搜索结果原地更新;列表已刷新/重排时,过期结果自然被丢弃
            fun List<MovieListItem>.filled() = map { item ->
                val info = infoMap[item.fanCode]
                if (info != null) item.copy(info = info) else item
            }
            items = items.filled()
            searchItems = searchItems.filled()
            searchMatched = searchMatched.filled()
        }
    }

    fun changeSort(order: String) {
        if (sortOrder == order) return
        sortOrder = order
        if (searchMode) {
            sortDirty = true
            applySearchPage()
        } else {
            loadFirstPage()
        }
    }

    fun toggleSortDirection() {
        sortDesc = !sortDesc
        if (searchMode) {
            sortDirty = true
            applySearchPage()
        } else {
            loadFirstPage()
        }
    }

    // ---------- 搜索操作 ----------

    /** 进入搜索态:清空查询/结果/错误,不动目录列表与分页 */
    fun enterSearch() {
        resetSearch()
        searchMode = true
    }

    /** 退出搜索态:取消搜索并复位搜索状态;列表已加载页与滚动位置保持不动 */
    fun exitSearch() {
        resetSearch()
        searchMode = false
        // 搜索态改过排序时列表还是旧顺序,按新排序重拉一次;没改过则不重新请求
        if (sortDirty) {
            sortDirty = false
            loadFirstPage()
        }
    }

    /** 更新查询词:取消上一次任务,停顿 [SEARCH_DEBOUNCE_MS] 后搜索;空白即清空结果 */
    fun updateSearchQuery(q: String) {
        if (q.isBlank()) {
            resetSearch()
            return
        }
        searchQuery = q
        launchSearch(q.trim(), debounceMs = SEARCH_DEBOUNCE_MS)
    }

    /** 键盘回车:立即搜索当前查询词 */
    fun searchNow() {
        val q = searchQuery.trim()
        if (q.isEmpty()) return
        launchSearch(q, debounceMs = 0)
    }

    /** 搜索失败后按当前查询词重试 */
    fun retrySearch() {
        val q = searchQuery.trim()
        if (q.isEmpty()) return
        launchSearch(q, debounceMs = 0)
    }

    /**
     * 播放页删除成功后同步列表(那边不经过本状态):去掉这一项并按已加载页重拉,
     * 分页偏移才不会错位;其它账号的失败提示也在列表页展示(播放页随即关闭,Snackbar 活不过去)。
     */
    fun onDeletedElsewhere(fanCode: String, notice: String?) {
        deleteNotice = notice
        items = items.filterNot { it.fanCode == fanCode }
        dropFromSearch(fanCode)
        scope.launch { runCatching { reloadLoadedPages() } }
    }

    fun clearDeleteNotice() {
        deleteNotice = null
    }

    /**
     * 删除一个目录：网盘侧对**账号池里每个账号**都删一遍（与播放的「命中第一个就停」不同），
     * 失败的账号汇总到 [deleteNotice]；首选账号删掉后才同步删影片服务端记录、从列表移除并重拉已加载页。
     * 条目去留只看首选账号：列表就是它的视图，别的账号删失败只提示。
     * [onDone] 在接口返回后回调（true=首选账号上已删掉），供 UI 做收尾。
     */
    fun delete(item: MovieListItem, onDone: (Boolean) -> Unit = {}) {
        if (deleting != null) return
        deleting = item.key
        deleteNotice = null
        scope.launch {
            try {
                val outcome = repository.deleteEverywhere(item.fanCode)
                deleteNotice = outcome.notice
                if (outcome.preferredDeleted) {
                    // 网盘删除成功后,同步删除影片服务端记录(未配置/失败静默,不阻塞列表)
                    repository.deleteRemoteInfo(item.fanCode)
                    // 删除即从稍后再看清掉,避免僵尸条目(失败静默,不影响删除结果)
                    runCatching { watchLaterStore?.remove(item.fanCode) }
                    items = items.filterNot { it.key == item.key }
                    // 搜索结果里同样去掉这一项(搜索态删除时列表可能不可见)
                    dropFromSearch(item.key)
                    // 删除已经成功了；重拉失败只影响列表新鲜度，不该报成删除失败
                    runCatching { reloadLoadedPages() }
                }
                onDone(outcome.preferredDeleted)
            } catch (e: Exception) {
                deleteNotice = "删除失败：" + (e.message ?: e::class.java.simpleName)
                onDone(false)
            } finally {
                deleting = null
            }
        }
    }

    /** 从搜索匹配集/已展示结果里去掉一项,并同步总数 */
    private fun dropFromSearch(fanCode: String) {
        searchMatched = searchMatched.filterNot { it.key == fanCode }
        searchItems = searchItems.filterNot { it.key == fanCode }
        searchTotal = searchMatched.size
    }

    /**
     * 执行一次搜索:防抖后取全量命中,按当前排序切片第 1 页写入 [searchItems]。
     * 只有最新序号才写回状态;取消不算失败。
     */
    private fun launchSearch(q: String, debounceMs: Long, onComplete: (() -> Unit)? = null) {
        searchJob?.cancel()
        val seq = ++searchSeq
        // 立即进入搜索中:防抖窗口里不显示旧结果被标成新查询词
        searching = true
        searchError = null
        searchJob = scope.launch {
            try {
                if (debounceMs > 0) delay(debounceMs)
                if (seq != searchSeq) return@launch
                val matched = repository.searchDirectories(q).map { MovieListItem(it) }
                if (seq != searchSeq) return@launch
                searchMatched = sortSearchItems(matched, sortOrder, sortDesc)
                searchTotal = searchMatched.size
                searchItems = searchMatched.take(MovieRepository.DEFAULT_PAGE_SIZE)
                fetchDetails(searchMatched.map { it.fanCode })
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (seq == searchSeq) searchError = e.message ?: e::class.java.simpleName
            } finally {
                if (seq == searchSeq) searching = false
                // 即使被新查询取消也要回调,否则下拉刷新的 refreshing 状态会卡住
                onComplete?.invoke()
            }
        }
    }

    /** 取消在途搜索并复位搜索态字段(查询词/结果/错误/总数) */
    private fun resetSearch() {
        searchJob?.cancel()
        searchJob = null
        searchSeq++
        searchQuery = ""
        searching = false
        searchError = null
        searchItems = emptyList()
        searchTotal = 0
        searchMatched = emptyList()
    }

    /** 搜索态按当前排序重排已获取的匹配集并回到第 1 页(不重新请求) */
    private fun applySearchPage() {
        searchMatched = sortSearchItems(searchMatched, sortOrder, sortDesc)
        searchItems = searchMatched.take(MovieRepository.DEFAULT_PAGE_SIZE)
    }

    /**
     * 搜索结果排序(与 cloud 模式一致):
     * - 名称:按小写番号比较,再按原番号;降序整体反向
     * - 时间:按 server_mtime 比较,再按小写番号;没有时间的条目两个方向都排在最后
     */
    private fun sortSearchItems(
        items: List<MovieListItem>,
        order: String,
        desc: Boolean,
    ): List<MovieListItem> {
        if (order == SORT_NAME) {
            val sorted = items.sortedWith(
                compareBy({ it.fanCode.lowercase() }, { it.fanCode })
            )
            return if (desc) sorted.reversed() else sorted
        }
        val (timed, untimed) = items.partition { it.dir.serverMtime > 0 }
        val sorted = timed.sortedWith(
            compareBy({ it.dir.serverMtime }, { it.fanCode.lowercase() })
        )
        return (if (desc) sorted.reversed() else sorted) + untimed
    }

    /**
     * 删除后重拉当前已加载的各页：服务器端少了一项，若沿用旧分页偏移会错位漏项，
     * 重新按原页码拉取即可自动补位。已加载项保留旧详情避免闪烁，新顶上的项由 fetchDetails 回填。
     */
    private suspend fun reloadLoadedPages() {
        val loadedPages = page - 1
        if (loadedPages <= 0) return
        val old = items
        var reloaded = emptyList<MovieListItem>()
        var lastBatchSize = 0
        for (p in 1..loadedPages) {
            val files = repository.directories(
                page = p,
                limit = MovieRepository.DEFAULT_PAGE_SIZE,
                order = sortOrder,
                desc = sortDesc,
            )
            lastBatchSize = files.size
            reloaded += files.map { f ->
                old.firstOrNull { it.dir.fsId == f.fsId }?.copy(dir = f) ?: MovieListItem(f)
            }
        }
        hasMore = lastBatchSize >= MovieRepository.DEFAULT_PAGE_SIZE
        fetchDetails(reloaded.map { it.fanCode })
        items = reloaded
    }

    private companion object {
        /** 「名称」排序;其余(默认 "time")按时间排 */
        const val SORT_NAME = "name"
        const val SEARCH_DEBOUNCE_MS = 350L
    }
}
