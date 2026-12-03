package xyz.asitanokibou.player.proxy

import android.os.SystemClock
import android.util.Log
import kotlinx.coroutines.CancellationException
import xyz.asitanokibou.player.baidu.BaiduApiException
import xyz.asitanokibou.player.baidu.BaiduYunClient
import xyz.asitanokibou.player.core.HlsPaths
import java.util.concurrent.ConcurrentHashMap

/**
 * 这次请求用哪个账号解析。`null` = 首选账号(歌曲、索引、client 全走共享实例);
 * 非空 = 点名那个账号(由代理注入进 m3u8 的分片行带回来)。
 */
data class AccountChoice(val token: String?) {
    companion object {
        /** 首选账号(账号池第一个) */
        val Preferred = AccountChoice(null)
    }
}

/** 一次定位的结果:某个账号的 client + fsid。调用方拿它做真实 IO(取流/取播放列表) */
class Located(
    val account: AccountChoice,
    val fsid: Long,
    val client: BaiduYunClient,
)

/** 定位结果。失败分两种:确定没有(全部账号都没有)与上游故障(至少一个账号取流失败) */
sealed interface LocateOutcome<out T> {
    class Found<T>(val account: AccountChoice, val value: T) : LocateOutcome<T>
    data object NotFound : LocateOutcome<Nothing>
    data object UpstreamError : LocateOutcome<Nothing>
}

/**
 * 媒体定位器(深模块):把「一个媒体路径」解析成「哪个账号 + fsid」。
 *
 * 调用方只看到两个动作:
 * - [locate] 搜索式(未点名账号):按账号池顺序逐个试,第一个能取到内容的账号胜出。
 *   冷却、负向标记、失败分类全在内部,handler 看不到。
 * - [locate] 点名式(URL 上带了 `access_token`):只查那一个账号,绝不替它探测别的账号。
 *
 * 作用域:每个账号一对 `(BaiduYunClient, YunIndex)` —— fsid 与直链都是账号私有的,
 * 混用必然失败。首选账号复用共享 client;其余按需创建,数量由设置条数天然有界。
 * 账号被从设置里删掉时,它的 client 会被关闭、index 与冷却 / 负向标记一起作废。
 *
 * @param defaultClient 共享(首选账号)客户端,本类不关闭它
 * @param tokenProvider 账号池的有序快照来源;每次定位都重新读,改设置立即生效
 * @param ttlMillis 每账号 fsid 缓存的条目级 TTL(代理图创建时快照)
 */
class MediaLocator(
    private val defaultClient: BaiduYunClient,
    private val tokenProvider: () -> List<String>,
    private val ttlMillis: Long = DEFAULT_TTL_MILLIS,
) {
    private class Scope(
        /** null = 首选账号(共享 client) */
        val token: String?,
        val client: BaiduYunClient,
        val index: YunIndex,
    )

    /** 首选账号的作用域:client 与 index 复用共享实例 */
    private val preferredScope = Scope(
        token = null,
        client = defaultClient,
        index = YunIndex(defaultClient, ttlMillis = ttlMillis),
    )

    /** 非首选账号的作用域:token → (client, index),懒建 */
    private val scopes = ConcurrentHashMap<String, Scope>()

    /** 冷却表(token → 解冻时刻,单调时钟)。冷却的是账号,全局一张表,与作用域实例无关 */
    private val cooldowns = ConcurrentHashMap<String, Long>()

    /** 上一次 reconcile 时的首选账号,用来发现"首选换了"从而作废共享索引 */
    private var lastPreferredToken: String? = null

    /** 上一次 reconcile 时的账号池,用来算"被删掉的是哪些" */
    private var lastPool: List<String> = emptyList()
    private var reconciled = false

    /** 把代理请求路径转换为网盘路径:`/hls/<dir>/<file>` → `/apps/{app_name}/movies/<dir>/<file>` */
    fun toYunPath(requestPath: String): String = HlsPaths.toYunPath(requestPath)

    /**
     * 搜索式(或点名式)定位 + 内容获取尝试。
     *
     * @param choice [AccountChoice.Preferred] 走搜索;非空 token 只查该账号
     * @param attempt 拿到 [Located] 后的真实 IO(如播放列表下载)。抛出的
     *   [BaiduApiException] 按 errno 分类:确定没有 → 换下一个账号;凭证失效 →
     *   冷却 10 分钟;其它 → 冷却 1 分钟并记为上游错误
     */
    suspend fun <T> locate(
        yunPath: String,
        choice: AccountChoice,
        attempt: suspend (Located) -> T,
    ): LocateOutcome<T> {
        reconcile()
        val named = choice.token?.takeIf { it.isNotBlank() }
        if (named != null) return namedLocate(yunPath, named, attempt)

        val pool = pool()
        // 单账号 / 全部冷却:退回首选账号的单账号路径(不探测、不凭空 404)
        if (pool.size <= 1) return namedLocate(yunPath, null, attempt)

        val now = SystemClock.elapsedRealtime()
        val candidates = pool.filterNot { isCooling(it, now) }
        if (candidates.isEmpty()) {
            Log.i(TAG, "账号全部冷却中,退回首选账号的单账号路径: $yunPath")
            return namedLocate(yunPath, null, attempt)
        }

        var upstreamError = false
        for (token in candidates) {
            val position = pool.indexOf(token) + 1
            val scope = scopeFor(token)
            val fsid = try {
                scope.index.fsid(yunPath)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (classifyFailure(token, position, yunPath, e)) upstreamError = true
                continue
            }
            if (fsid == null) {
                Log.i(TAG, "账号#$position 没有该影片: $yunPath")
                continue
            }

            val located = Located(choiceOf(scope.token), fsid, scope.client)
            val value = try {
                attempt(located)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (classifyFailure(token, position, yunPath, e)) upstreamError = true
                continue
            }
            cooldowns.remove(token)
            Log.i(TAG, "命中第 $position 个账号: $yunPath")
            return LocateOutcome.Found(located.account, value)
        }
        return if (upstreamError) LocateOutcome.UpstreamError else LocateOutcome.NotFound
    }

    /** 搜索式定位,只解析 fsid(不验证内容)。全未命中 / 全失败返回 null */
    suspend fun locate(yunPath: String): Located? =
        when (val outcome = locate(yunPath, AccountChoice.Preferred) { it }) {
            is LocateOutcome.Found -> outcome.value
            else -> null
        }

    /**
     * 点名式定位:只查 [token] 那一个账号(`null` / 空串 = 首选账号),绝不跨账号探测。
     * 确定没有返回 null;其它失败(含凭证失效)原样抛出,由调用方转成 502/401。
     */
    suspend fun locate(yunPath: String, token: String?): Located? {
        reconcile()
        val scope = scopeFor(token)
        val fsid = scope.index.fsid(yunPath) ?: return null
        return Located(choiceOf(scope.token), fsid, scope.client)
    }

    /** 清空所有账号作用域里的 fsid 缓存与「目录试过」标记 */
    fun clearCaches() {
        preferredScope.index.clearCache()
        scopes.values.forEach { it.index.clearCache() }
        val size = scopes.size
        Log.i(TAG, "已清除 fsid 缓存,共 ${size + 1} 个账号作用域")
    }

    /** 关闭所有非共享 client(首选账号的共享 client 由 AppContainer 拥有) */
    fun close() {
        scopes.values.forEach { it.client.close() }
        Log.i(TAG, "关闭 ${scopes.size} 个非共享账号客户端")
        scopes.clear()
        cooldowns.clear()
        preferredScope.index.clearCache()
    }

    private suspend fun <T> namedLocate(
        yunPath: String,
        token: String?,
        attempt: suspend (Located) -> T,
    ): LocateOutcome<T> {
        val scope = scopeFor(token)
        val fsid = scope.index.fsid(yunPath) ?: return LocateOutcome.NotFound
        val located = Located(choiceOf(scope.token), fsid, scope.client)
        return LocateOutcome.Found(located.account, attempt(located))
    }

    /** 账号池(去空项、去重保序,首个 = 首选账号) */
    private fun pool(): List<String> =
        tokenProvider().map { it.trim() }.filter { it.isNotEmpty() }.distinct()

    /** 解析账号对应的作用域:首选 → 共享;其它 → 懒建专属 client + index */
    private fun scopeFor(token: String?): Scope {
        val t = token?.takeIf { it.isNotBlank() && it != lastPreferredToken } ?: return preferredScope
        return scopes.computeIfAbsent(t) {
            Log.i(TAG, "为新账号创建客户端与索引: ${describe(it)}")
            val client = BaiduYunClient(tokenProvider = { t })
            Scope(token = t, client = client, index = YunIndex(client, ttlMillis = ttlMillis))
        }
    }

    /** 作用域 token → 对外 [AccountChoice]:首选账号归一为 null(调用方据此不注入 token) */
    private fun choiceOf(token: String?): AccountChoice =
        if (token == null || token == lastPreferredToken) AccountChoice.Preferred else AccountChoice(token)

    private fun isCooling(token: String, now: Long): Boolean {
        val until = cooldowns[token] ?: return false
        if (until > now) return true
        cooldowns.remove(token, until)
        return false
    }

    /**
     * 给账号上冷却。返回 true 表示这次失败要记作上游错误(全未命中时决定 502)。
     * 日志只打账号序号与 path —— token 原文不进日志。
     */
    private fun classifyFailure(token: String, position: Int, yunPath: String, e: Exception): Boolean =
        when {
            e is BaiduApiException && e.isNotFound -> {
                Log.i(TAG, "账号#$position 确定没有: $yunPath (errno=${e.errno})")
                false
            }
            e is BaiduApiException && e.isTokenInvalid -> {
                cooldowns[token] = SystemClock.elapsedRealtime() + TOKEN_INVALID_COOLDOWN_MS
                Log.w(TAG, "账号#$position 凭证失效,冷却 ${TOKEN_INVALID_COOLDOWN_MS / 1000}s: $yunPath")
                false
            }
            else -> {
                cooldowns[token] = SystemClock.elapsedRealtime() + UPSTREAM_COOLDOWN_MS
                Log.w(TAG, "账号#$position 取流失败,冷却 ${UPSTREAM_COOLDOWN_MS / 1000}s " +
                    "(${e.javaClass.simpleName}): $yunPath")
                true
            }
        }

    /**
     * 对齐当前账号池:首选账号变了就作废共享索引(里面的 fsid 属于旧账号);
     * 被删掉的账号关闭 client、作废 index 与冷却 / 负向标记。
     */
    @Synchronized
    private fun reconcile() {
        val current = pool()
        val preferred = current.firstOrNull()
        if (!reconciled || preferred != lastPreferredToken) {
            if (reconciled) {
                preferredScope.index.clearCache()
                Log.i(TAG, "首选账号已变化,作废共享索引")
            }
            lastPreferredToken?.let { cooldowns.remove(it) }
            lastPreferredToken = preferred
            reconciled = true
        }
        for (token in lastPool) {
            if (token !in current) removeScope(token)
        }
        lastPool = current
    }

    private fun removeScope(token: String) {
        val scope = scopes.remove(token) ?: return
        scope.index.clearCache()
        scope.client.close()
        cooldowns.remove(token)
        Log.i(TAG, "账号已从设置移除,关闭其客户端与索引: ${describe(token)}")
    }

    /** 日志里代替 token 原文的标识:定长指纹,永不含原文 */
    private fun describe(token: String): String =
        "账号#${Integer.toHexString(token.hashCode())}"

    companion object {
        private const val TAG = "MediaLocator"

        /** 凭证失效(-6)冷却:token 过期只能等用户换,短了会反复撞 */
        private const val TOKEN_INVALID_COOLDOWN_MS = 600_000L

        /** 上游故障冷却:网络抖动 / 超时,给一分钟就回来 */
        private const val UPSTREAM_COOLDOWN_MS = 60_000L

        private const val DEFAULT_TTL_MILLIS = 60 * 60 * 1000L
    }
}
