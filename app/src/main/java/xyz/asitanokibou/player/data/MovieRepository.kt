package xyz.asitanokibou.player.data

import android.util.Log
import kotlinx.coroutines.CancellationException
import xyz.asitanokibou.player.baidu.AccountClients
import xyz.asitanokibou.player.baidu.BaiduApiException
import xyz.asitanokibou.player.baidu.BaiduYunClient
import xyz.asitanokibou.player.baidu.model.BaiduFile
import xyz.asitanokibou.player.core.HlsPaths

/**
 * 影片库:网盘目录分页 + 影片详情查询的统一入口。
 *
 * 列表页(分页目录)与播放页(单部详情)都只经过这一条接缝;
 * 详情服务未配置或查询失败时统一静默降级(空 map / null),由 UI 回退显示番号。
 *
 * 唯一跨账号的入口是 [deleteEverywhere]:列表固定只读首选账号,删除要对每个账号都做一遍。
 */
class MovieRepository(
    private val baidu: BaiduYunClient,
    private val accounts: AccountClients,
    private val movieInfoClient: MovieInfoClient? = null,
) {

    /** 影片根目录下第 [page] 页目录(page 从 1 开始) */
    suspend fun directories(
        page: Int,
        limit: Int = DEFAULT_PAGE_SIZE,
        order: String = "time",
        desc: Boolean = true,
    ): List<BaiduFile> =
        baidu.getFileList(
            path = HlsPaths.BAIDU_MEDIA_ROOT,
            start = (page - 1) * limit,
            limit = limit,
            order = order,
            desc = if (desc) 1 else 0,
        ).filter { it.isdir == 1 }

    /**
     * 按目录名(番号)搜索影片根目录下的直接子目录,只走首选账号。
     *
     * 百度 search 接口会递归命中文件和子目录,这里只留根下直接子目录、
     * 目录名包含关键词(忽略大小写)的条目,按番号去重并保持首次出现顺序。
     */
    suspend fun searchDirectories(query: String): List<BaiduFile> {
        val q = query.trim()
        if (q.isEmpty()) return emptyList()
        val qLow = q.lowercase()
        val seen = HashSet<String>()
        val out = mutableListOf<BaiduFile>()
        val hits = baidu.searchFilesAll(key = q, dir = HlsPaths.BAIDU_MEDIA_ROOT, recursion = 1)
        for (item in hits) {
            if (item.isdir != 1) continue
            val name = item.serverFilename
            if (name.isEmpty()) continue
            // 接口没给 path 时按目录名补回根下路径,父目录校验因此同样成立
            val path = item.path.ifBlank { "${HlsPaths.BAIDU_MEDIA_ROOT}/$name" }
            if (path.trimEnd('/').substringBeforeLast('/', "") != HlsPaths.BAIDU_MEDIA_ROOT) continue
            if (!name.lowercase().contains(qLow)) continue
            if (!seen.add(name)) continue
            out.add(if (path == item.path) item else item.copy(path = path))
        }
        return out
    }

    /** 按番号批量查影片详情;未配置服务时返回空 map */
    suspend fun movieInfo(fanCodes: List<String>): Map<String, MovieInfo> =
        movieInfoClient?.findByFanCodes(fanCodes) ?: emptyMap()

    /**
     * 删除影片根目录下的一个目录(移入网盘回收站),**账号池里每个账号都删一遍**。
     *
     * 与播放的「按顺序找到第一个就停」不同:同一部片在多个账号都有时,只删命中那个会留下孤儿副本。
     * 单个账号失败不中断其余账号;结果按账号池顺序返回,由调用方决定提示与条目去留。
     */
    suspend fun deleteEverywhere(relativePath: String): DeleteOutcome {
        val mediaPath = "${HlsPaths.BAIDU_MEDIA_ROOT}/${relativePath.trim('/')}"
        val results = accounts.snapshot().map { account -> deleteOn(account, mediaPath) }
        Log.i(TAG, "跨账号删除 [$relativePath]: ${results.joinToString()}")
        return DeleteOutcome(results)
    }

    private suspend fun deleteOn(account: AccountClients.Account, mediaPath: String): AccountDelete =
        try {
            account.client.deleteFiles(listOf(mediaPath))
            AccountDelete.Deleted(account.position)
        } catch (e: CancellationException) {
            throw e
        } catch (e: BaiduApiException) {
            // 这个账号本来就没有这部片:不是失败,别的账号删掉就够了
            if (e.isNotFound) AccountDelete.Absent(account.position)
            else AccountDelete.Failed(account.position, reasonOf(e))
        } catch (e: Exception) {
            AccountDelete.Failed(account.position, e.message ?: e.javaClass.simpleName)
        }

    private fun reasonOf(e: BaiduApiException): String =
        if (e.isTokenInvalid) "凭证失效" else e.message ?: e.javaClass.simpleName

    /** 删除影片服务端记录(可选服务;未配置或失败均静默,不影响网盘删除结果) */
    suspend fun deleteRemoteInfo(fanCode: String) {
        movieInfoClient?.deleteByFanCode(fanCode)
    }

    /** 单部影片详情;未配置服务或查询失败返回 null,由 UI 静默降级显示番号 */
    suspend fun detail(fanCode: String): MovieInfo? =
        movieInfoClient?.findDetail(fanCode)

    companion object {
        private const val TAG = "MovieRepository"

        const val DEFAULT_PAGE_SIZE = 20
    }
}

/** 单个账号上的删除结果;[position] 是账号在池中的序号(1 起,与设置页一致) */
sealed interface AccountDelete {
    val position: Int

    /** 该账号上删掉了 */
    data class Deleted(override val position: Int) : AccountDelete

    /** 该账号本来就没有这部片 —— 不是失败 */
    data class Absent(override val position: Int) : AccountDelete

    /** 该账号删除失败(其它账号照删) */
    data class Failed(override val position: Int, val reason: String) : AccountDelete
}

/**
 * 跨账号删除的结果,按账号池顺序。
 *
 * [preferredDeleted] 决定条目去留:片库列表就是首选账号的视图,别的账号删失败只提示,
 * 不影响列表里这一项是否消失。
 */
data class DeleteOutcome(val accounts: List<AccountDelete>) {

    /** 首选账号上是否已经不在了(删掉 / 本来没有);无账号时为 false */
    val preferredDeleted: Boolean
        get() = when (accounts.firstOrNull()) {
            is AccountDelete.Deleted, is AccountDelete.Absent -> true
            else -> false
        }

    val failures: List<AccountDelete.Failed>
        get() = accounts.filterIsInstance<AccountDelete.Failed>()

    /** 需要提示用户的失败摘要(自足的一句话);没有失败返回 null */
    val notice: String?
        get() = when {
            accounts.isEmpty() -> "未配置账号,没有可删的"
            failures.isEmpty() -> null
            failures.size < accounts.size -> "部分账号删除失败:" + failedDetail()
            else -> "所有账号都删除失败:" + failedDetail()
        }

    private fun failedDetail(): String =
        failures.joinToString("；") { "账号#${it.position} ${it.reason}" }
}
