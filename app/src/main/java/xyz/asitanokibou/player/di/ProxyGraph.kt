package xyz.asitanokibou.player.di

import xyz.asitanokibou.player.proxy.MediaLocator
import xyz.asitanokibou.player.proxy.ProxyServer

/**
 * 一次播放会话的代理图:本地 Ktor 服务 + 账号池定位器。
 *
 * [stop] 会连带关闭非共享的账号客户端(首选账号的共享 client 由 AppContainer 拥有,
 * 活到进程结束),避免删账号后线程池悬空。
 */
class ProxyGraph(
    val proxyServer: ProxyServer,
    val locator: MediaLocator,
    val port: Int,
) {
    fun stop() {
        proxyServer.stop()
        locator.close()
    }

    /** 清空所有账号作用域的 fsid 缓存(播放不受影响,后续请求按需重载目录) */
    fun clearCaches() = locator.clearCaches()
}
