package xyz.asitanokibou.player.baidu

import android.util.Log
import java.util.concurrent.ConcurrentHashMap

/**
 * 账号池 → 有序客户端(第 1 个 = 首选账号)。
 *
 * 首选账号复用 [sharedClient](由 AppContainer 拥有,本类不关闭它);其余账号按需创建,
 * 从池里删掉(或它升成首选)即关闭它的 client。顺序与设置里的账号池一致,
 * 所以序号可以直接给用户看(「账号#2」)。
 *
 * 与播放链路的 `MediaLocator` 分开持有:那个活在播放会话里,这个活到进程结束 ——
 * 「不在播放时也要对每个账号做一遍」的操作(如删除)用它。
 *
 * @param tokenProvider 账号池有序快照来源;每次 [snapshot] 重新读,改设置立即生效
 */
class AccountClients(
    private val sharedClient: BaiduYunClient,
    private val tokenProvider: () -> List<String>,
) {
    /** 池中的一个账号;[position] 从 1 起,即设置页里的序号(不是 token 原文) */
    class Account(val position: Int, val client: BaiduYunClient)

    /** token → 独占 client(只装非首选账号) */
    private val others = ConcurrentHashMap<String, BaiduYunClient>()

    /** 当前账号池快照;顺带关闭已不在池里、或已升成首选账号的独占 client */
    @Synchronized
    fun snapshot(): List<Account> {
        val current = tokenProvider().map { it.trim() }.filter { it.isNotEmpty() }.distinct()
        val preferred = current.firstOrNull()
        others.keys.toList().forEach { token ->
            if (token !in current || token == preferred) closeOne(token)
        }
        return current.mapIndexed { i, token ->
            Account(
                position = i + 1,
                client = if (token == preferred) {
                    sharedClient
                } else {
                    others.computeIfAbsent(token) { t ->
                        Log.i(TAG, "为新账号创建客户端: ${describe(t)}")
                        BaiduYunClient(tokenProvider = { t })
                    }
                },
            )
        }
    }

    /** 关闭所有独占 client(共享 client 由 AppContainer 拥有) */
    fun close() {
        others.keys.toList().forEach { closeOne(it) }
    }

    private fun closeOne(token: String) {
        others.remove(token)?.close()
        Log.i(TAG, "关闭账号客户端: ${describe(token)}")
    }

    /** 日志里代替 token 原文的标识:定长指纹,永不含原文 */
    private fun describe(token: String): String = "账号#${Integer.toHexString(token.hashCode())}"

    companion object {
        private const val TAG = "AccountClients"
    }
}