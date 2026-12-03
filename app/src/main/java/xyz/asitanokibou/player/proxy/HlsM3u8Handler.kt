package xyz.asitanokibou.player.proxy

import android.util.Log
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.server.application.ApplicationCall
import io.ktor.server.response.respondBytes
import io.ktor.server.response.respondText
import xyz.asitanokibou.player.baidu.BaiduYunClient
import xyz.asitanokibou.player.core.HlsPaths
import xyz.asitanokibou.player.core.ProxyErrors

class HlsM3u8Handler(
    private val baidu: BaiduYunClient,
    private val yunIndex: YunIndex,
) {
    @Suppress("UNUSED_PARAMETER") // 04 接线前先接住路由层下传的账号选择
    suspend fun handle(call: ApplicationCall, requestPath: String, choice: AccountChoice) {
        try {
            val yunPath = HlsPaths.toYunPath(requestPath)
            Log.i(TAG, "处理m3u8请求: $requestPath -> $yunPath")

            val fsid = yunIndex.fsid(yunPath)
            if (fsid == null) {
                Log.e(TAG, "未找到文件的fsid: $yunPath")
                call.respondText("File not found: $yunPath", status = HttpStatusCode.NotFound)
                return
            }
            val content = baidu.downloadBytes(fsid)
            val rewritten = M3u8Rewriter.rewrite(content, requestPath)

            call.response.headers.append(HttpHeaders.CacheControl, "public, max-age=3600")
            call.response.headers.append(HttpHeaders.AccessControlAllowOrigin, "*")

            call.respondBytes(rewritten, M3U8_CONTENT_TYPE, HttpStatusCode.OK)
        } catch (e: Exception) {
            Log.e(TAG, "处理m3u8请求失败: $e")
            call.respondText(ProxyErrors.messageFor(e), status = ProxyErrors.statusFor(e))
        }
    }

    companion object {
        private const val TAG = "HlsM3u8Handler"
        private val M3U8_CONTENT_TYPE = ContentType("application", "vnd.apple.mpegurl")
    }
}
