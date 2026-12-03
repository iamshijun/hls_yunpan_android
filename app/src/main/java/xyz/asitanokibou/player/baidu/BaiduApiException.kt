package xyz.asitanokibou.player.baidu

/**
 * 百度 API 业务失败。
 *
 * [errno] 带上百度返回的错误码,让调用方按类型分流而不是匹配 message 字符串:
 * -6 凭证失效、-9/-12 目标不存在、其它视为上游故障。
 */
open class BaiduApiException(
    message: String,
    val errno: Int? = null,
) : Exception(message) {

    /** 凭证失效(errno -6):token 过期 / 无权访问,账号需要冷却 */
    val isTokenInvalid: Boolean get() = errno == ERRNO_TOKEN_INVALID

    /** 确定没有(errno -9 文件不存在 / -12 路径不存在):换账号继续,不算错误 */
    val isNotFound: Boolean
        get() = errno == ERRNO_FILE_NOT_FOUND || errno == ERRNO_PATH_NOT_FOUND

    companion object {
        const val ERRNO_TOKEN_INVALID = -6
        const val ERRNO_FILE_NOT_FOUND = -9
        const val ERRNO_PATH_NOT_FOUND = -12
    }
}

/**
 * 本地没配置 access_token。[BaiduApiException] 的子类型,以便原有的
 * "百度侧失败" catch 分支继续覆盖它;errno 为 null(不是百度业务失败)。
 */
class MissingTokenException : BaiduApiException("未配置 access_token")
