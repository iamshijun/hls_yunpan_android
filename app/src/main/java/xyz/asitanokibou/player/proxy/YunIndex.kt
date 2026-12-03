package xyz.asitanokibou.player.proxy

import android.os.SystemClock
import android.util.Log
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import xyz.asitanokibou.player.baidu.BaiduApiException
import xyz.asitanokibou.player.baidu.BaiduYunClient
import java.util.concurrent.ConcurrentHashMap

/**
 * Yun index:把网盘路径解析为 fsid。[MediaLocator] 的内部零件,**每账号一个**实例
 * —— fsid 是账号私有的,跨账号复用会配错文件。
 *
 * - 目录文件列表加载 + fsid 缓存(条目级 TTL)
 * - 每目录互斥,避免并发重复加载同一目录
 * - 负向标记:目录「确定没有」后 60s 内不再重复列举(上限 128 条,超限逐最旧)
 *
 * 失败语义:「确定没有」(-9/-12)吞成 null 并打负向标记;其它异常(含 -6 凭证失效)
 * 原样抛出,由 [MediaLocator] 分类成冷却 / 上游故障。
 */
class YunIndex(
    private val baidu: BaiduYunClient,
    private val ttlMillis: Long = DEFAULT_TTL_MILLIS,
) {
    private data class Entry(val fsid: Long, val timestamp: Long)

    private val fsidCache = ConcurrentHashMap<String, Entry>()
    private val dirLocks = ConcurrentHashMap<String, Mutex>()

    /** 目录 → 判定「确定没有」的时刻(单调时钟) */
    private val attemptedDirs = ConcurrentHashMap<String, Long>()

    /**
     * 解析 [yunPath] 的 fsid:缓存命中直接返回;未命中/过期时加载所属目录后重试,
     * 仍无则返回 null(文件不存在或不在该目录下)。
     */
    suspend fun fsid(yunPath: String): Long? {
        cached(yunPath)?.let { return it }
        val dir = dirName(yunPath)
        if (recentlyAttempted(dir)) return null
        try {
            loadDirectory(dir)
        } catch (e: BaiduApiException) {
            if (!e.isNotFound) throw e
            markAttempted(dir)
            Log.i(TAG, "目录确定没有,标记已试过 ${NEGATIVE_WINDOW_MS / 1000}s: $dir (errno=${e.errno})")
            return null
        }
        return cached(yunPath)
    }

    /**
     * 清空内存中的 fsid 缓存与负向标记:下次 [fsid] 调用按需重新拉取所属目录。
     * 目录锁([dirLocks])保留——它只做并发串行化,与缓存内容无关。
     */
    fun clearCache() {
        val size = fsidCache.size
        fsidCache.clear()
        attemptedDirs.clear()
        Log.i(TAG, "已清除 fsid 缓存，共 $size 项")
    }

    /** 读取未过期的缓存项;已过期则移除并视为未命中 */
    private fun cached(yunPath: String): Long? {
        val e = fsidCache[yunPath] ?: return null
        return if (System.currentTimeMillis() - e.timestamp < ttlMillis) {
            e.fsid
        } else {
            fsidCache.remove(yunPath)
            null
        }
    }

    /** 取路径的所属目录;根目录返回 "/" */
    private fun dirName(path: String): String {
        val idx = path.lastIndexOf('/')
        return if (idx <= 0) "/" else path.substring(0, idx)
    }

    /** 加载目录下所有文件的 fsid;每目录一把锁,并发请求串行化,避免重复拉取 */
    private suspend fun loadDirectory(dirPath: String) {
        val lock = dirLocks.getOrPut(dirPath) { Mutex() }
        lock.withLock {
            Log.i(TAG, "开始加载目录 [$dirPath] 的文件列表和fsid...")
            val files = baidu.getFileListAll(dirPath)
            val now = System.currentTimeMillis()
            for (f in files) {
                if (f.path.isNotEmpty() && f.fsId != 0L) {
                    fsidCache[f.path] = Entry(f.fsId, now)
                }
            }
            Log.i(TAG, "目录 [$dirPath] 加载完成，共 ${files.size} 个文件")
        }
    }

    /** 负向标记:窗口内直接判「没有」,不再列目录 */
    private fun recentlyAttempted(dir: String): Boolean {
        val at = attemptedDirs[dir] ?: return false
        if (SystemClock.elapsedRealtime() - at < NEGATIVE_WINDOW_MS) return true
        attemptedDirs.remove(dir, at)
        return false
    }

    private fun markAttempted(dir: String) {
        val now = SystemClock.elapsedRealtime()
        attemptedDirs.entries.removeAll { now - it.value >= NEGATIVE_WINDOW_MS }
        attemptedDirs[dir] = now
        if (attemptedDirs.size > NEGATIVE_MAX) {
            attemptedDirs.entries
                .sortedBy { it.value }
                .take(attemptedDirs.size - NEGATIVE_MAX)
                .forEach { attemptedDirs.remove(it.key, it.value) }
        }
    }

    companion object {
        private const val TAG = "YunIndex"
        private const val DEFAULT_TTL_MILLIS = 60 * 60 * 1000L

        /** 负向标记窗口:目录「没有」的判定 60s 内有效 */
        private const val NEGATIVE_WINDOW_MS = 60_000L

        /** 负向标记上限:超限按时刻从旧到新逐出 */
        private const val NEGATIVE_MAX = 128
    }
}
