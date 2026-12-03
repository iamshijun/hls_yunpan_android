package xyz.asitanokibou.player.proxy

import java.net.URLEncoder

/**
 * m3u8 URL 改写。
 *
 * 将播放列表中的相对分片路径改写为基于请求路径目录的根相对路径，
 * 例如 basePath=/hls/video1/playlist.m3u8，分片行 `segment_0001`
 * 改写为 `/hls/video1/segment_0001`；以 http 开头的绝对地址保持不变；
 * `#` 开头或空行原样保留。
 *
 * [rewrite] 传入 [token] 时(探测命中非首选账号)再叠加一层凭证注入:
 * 相对分片行与 `URI="…"` 属性值追加 `?access_token=…`,绝对 http(s) 地址原样不动。
 * `token == null` 走原路径,输出逐字节不变。
 */
object M3u8Rewriter {

    fun rewrite(content: ByteArray, basePath: String, token: String? = null): ByteArray =
        if (token.isNullOrEmpty()) rewriteRelative(content, basePath)
        else rewriteWithToken(content, basePath, token)

    /** 原路径:只做相对 → 根相对的改写,不感知账号 */
    private fun rewriteRelative(content: ByteArray, basePath: String): ByteArray {
        val text = String(content, Charsets.UTF_8)
        val baseDir = baseDir(basePath)

        val result = text.split("\n").joinToString("\n") { line ->
            if (line.isNotEmpty() && !line.startsWith("#")) {
                if (!line.startsWith("http")) {
                    "$baseDir/$line".replace("//", "/")
                } else {
                    line
                }
            } else {
                line
            }
        }
        return result.toByteArray(Charsets.UTF_8)
    }

    /** 注入路径:相对分片行与 `URI="…"` 属性追加 token,绝对地址不动 */
    private fun rewriteWithToken(content: ByteArray, basePath: String, token: String): ByteArray {
        val text = String(content, Charsets.UTF_8)
        val baseDir = baseDir(basePath)
        val query = "access_token=" + URLEncoder.encode(token, Charsets.UTF_8.name())

        val result = text.split("\n").joinToString("\n") { line ->
            when {
                line.isEmpty() -> line
                !line.startsWith("#") ->
                    if (line.startsWith("http")) {
                        line
                    } else {
                        withQuery("$baseDir/$line".replace("//", "/"), query)
                    }
                else -> injectUriAttributes(line, query)
            }
        }
        return result.toByteArray(Charsets.UTF_8)
    }

    /** `#EXT-X-MAP:URI="init.mp4"` / `#EXT-X-MEDIA:…URI="…"` 这类属性 URI 只注入相对地址 */
    private fun injectUriAttributes(line: String, query: String): String =
        URI_ATTRIBUTE.replace(line) { match ->
            val value = match.groupValues[1]
            if (value.startsWith("http")) match.value else "URI=\"${withQuery(value, query)}\""
        }

    /** 拼查询串:已有 `?` 时用 `&` 接 */
    private fun withQuery(url: String, query: String): String =
        if (url.contains('?')) "$url&$query" else "$url?$query"

    private fun baseDir(basePath: String): String = basePath.split("/").dropLast(1).joinToString("/")

    private val URI_ATTRIBUTE = Regex("URI=\"([^\"]*)\"")
}
