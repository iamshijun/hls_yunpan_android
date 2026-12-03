package xyz.asitanokibou.player.proxy

import android.util.Log
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.server.application.ApplicationCall
import io.ktor.server.response.respondBytes
import io.ktor.server.response.respondText
import xyz.asitanokibou.player.core.ProxyErrors

/**
 * 播放列表请求:未点名账号时按账号池顺序探测(命中判据 = fsid 解析 + 播放列表下载成功),
 * 命中账号不是首选时把 token 注入返回的 m3u8;点名账号时只查那一个。
 *
 * 身份解析归 [MediaLocator],真实 IO(下载播放列表)归这里 —— 由 locator 的 attempt
 * 闭包驱动,下载失败按 errno 回传继续试下一个账号。
 */
class HlsM3u8Handler(
    private val locator: MediaLocator,
) {
    suspend fun handle(
        call: ApplicationCall,
        requestPath: String,
        choice: AccountChoice,
    ) {
        val yunPath = locator.toYunPath(requestPath)
        Log.i(TAG, "处理m3u8请求: $requestPath -> $yunPath")

        try {
            val outcome = locator.locate(yunPath, choice) { located ->
                located.client.downloadBytes(located.fsid)
            }
            when (outcome) {
                is LocateOutcome.Found -> {
                    val injectToken = outcome.account.token?.takeIf { it.isNotBlank() }
                    val rewritten = M3u8Rewriter.rewrite(outcome.value, requestPath, injectToken)
                    // 带凭证的播放列表不进任何缓存;首选账号的响应与改动前逐字节一致
                    call.response.headers.append(
                        HttpHeaders.CacheControl,
                        if (injectToken == null) PUBLIC_CACHE_CONTROL else PRIVATE_CACHE_CONTROL,
                    )
                    call.response.headers.append(HttpHeaders.AccessControlAllowOrigin, "*")
                    call.respondBytes(rewritten, M3U8_CONTENT_TYPE, HttpStatusCode.OK)
                }
                LocateOutcome.NotFound -> {
                    Log.e(TAG, "所有账号都没有该播放列表: $yunPath")
                    call.respondText("File not found: $yunPath", status = HttpStatusCode.NotFound)
                }
                LocateOutcome.UpstreamError -> {
                    Log.e(TAG, "所有账号都取播放列表失败: $yunPath")
                    call.respondText(UPSTREAM_ERROR_MESSAGE, status = HttpStatusCode.BadGateway)
                }
            }
        } catch (e: Exception) {
            Log.e(TAG, "处理m3u8请求失败: ${e.javaClass.simpleName} $requestPath")
            call.respondText(ProxyErrors.messageFor(e), status = ProxyErrors.statusFor(e))
        }
    }

    companion object {
        private const val TAG = "HlsM3u8Handler"
        private const val PUBLIC_CACHE_CONTROL = "public, max-age=3600"
        private const val PRIVATE_CACHE_CONTROL = "private, no-store"
        private const val UPSTREAM_ERROR_MESSAGE = "所有账号均未能取到播放列表"
        private val M3U8_CONTENT_TYPE = ContentType("application", "vnd.apple.mpegurl")
    }
}
