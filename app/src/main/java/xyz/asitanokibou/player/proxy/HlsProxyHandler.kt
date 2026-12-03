package xyz.asitanokibou.player.proxy

import android.util.Log
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.server.application.ApplicationCall
import io.ktor.server.request.header
import io.ktor.server.response.respondText
import xyz.asitanokibou.player.core.HlsPaths
import xyz.asitanokibou.player.core.NetworkGate

class HlsProxyHandler(
    private val m3u8Handler: HlsM3u8Handler,
    private val chunkHandler: HlsChunkHandler,
    private val networkGate: NetworkGate,
    private val hlsRootPath: String = HlsPaths.PROXY_ROOT_PATH,
) {
    suspend fun handle(call: ApplicationCall, path: String) {
        // 兜底闸门:拦在分发之前,一处覆盖 m3u8 与 .ts。UI 层已拦时请求根本到不了这里;
        // 走到这里是「后台播放切网」或「通知栏点播放」这类没有 UI 参与的场景。
        // 判定按请求路径的第一段(番号)做:放行令牌只对「本次继续」的那部影片有效。
        val fanCode = path.substringBefore('/')
        if (!networkGate.canUseMeteredPlayback(fanCode)) {
            Log.w(TAG, "移动数据下禁止代理取流: $path")
            call.respondText(METERED_BLOCKED_MESSAGE, status = HttpStatusCode.Forbidden)
            return
        }
        val requestPath = "$hlsRootPath/$path"
        // 凭证只在路由层解析一次(契约唯一实现处):显式点名 → 只查那个账号;
        // 不带参数 → 首选账号 / 跨账号探测。任意非空 token 都接受(本机单用户,无白名单)。
        val choice = call.request.queryParameters[ACCESS_TOKEN_PARAM]
            ?.takeIf { it.isNotBlank() }
            ?.let { AccountChoice(it) }
            ?: AccountChoice.Preferred
        when {
            path.endsWith(".m3u8") -> m3u8Handler.handle(call, requestPath, choice)
            path.endsWith(".ts") -> chunkHandler.handle(call, requestPath, choice)
            else -> {
                val accept = call.request.header(HttpHeaders.Accept) ?: ""
                if (accept.contains("m3u8") || accept.contains("mpegurl")) {
                    m3u8Handler.handle(call, requestPath, choice)
                } else {
                    chunkHandler.handle(call, requestPath, choice)
                }
            }
        }
    }

    companion object {
        private const val TAG = "HlsProxyHandler"

        /** 凭证载体:注入进返回的 m3u8,由播放器带回来。日志只打不含 query 的 path */
        const val ACCESS_TOKEN_PARAM = "access_token"

        /** 兜底拦截的响应正文。代理是本 App 唯一的 403 来源(百度侧错误一律转 502/500),
         *  所以调用方靠状态码就能确认是闸门拦的;ExoPlayer 不把正文带给上层,故正文只给人看。 */
        const val METERED_BLOCKED_MESSAGE = "移动数据下禁止代理取流"
    }
}
