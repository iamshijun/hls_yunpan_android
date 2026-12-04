package xyz.asitanokibou.player.ui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.CoroutineScope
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

    /** 正在删除的目录 fsId（用于 UI 显示 loading）；null 表示无删除进行中 */
    var deleting by mutableStateOf<Long?>(null)
        private set
    /** 最近一次删除的提示（跨账号汇总，自足的一句话），UI 消费后调用 [clearDeleteNotice] 清除 */
    var deleteNotice by mutableStateOf<String?>(null)
        private set

    private var page = 1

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
            // 按 fsId 匹配当前列表原地更新;列表已刷新/重排时,过期结果自然被丢弃
            items = items.map { item ->
                val info = infoMap[item.fanCode]
                if (info != null) item.copy(info = info) else item
            }
        }
    }

    fun changeSort(order: String) {
        if (sortOrder != order) {
            sortOrder = order
            loadFirstPage()
        }
    }

    fun toggleSortDirection() {
        sortDesc = !sortDesc
        loadFirstPage()
    }

    /**
     * 播放页删除成功后同步列表(那边不经过本状态):去掉这一项并按已加载页重拉,
     * 分页偏移才不会错位;其它账号的失败提示也在列表页展示(播放页随即关闭,Snackbar 活不过去)。
     */
    fun onDeletedElsewhere(fanCode: String, notice: String?) {
        deleteNotice = notice
        items = items.filterNot { it.fanCode == fanCode }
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
        deleting = item.dir.fsId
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
                    items = items.filterNot { it.dir.fsId == item.dir.fsId }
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
}
