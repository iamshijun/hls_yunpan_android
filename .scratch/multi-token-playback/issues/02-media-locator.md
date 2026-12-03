# 02 — MediaLocator(账号池深模块)

**Status:** ready-for-agent
**Remote:** https://github.com/iamshijun/hls_yunpan_android/issues/4
**Type:** task
**Blocked by:** 01

第二步,本特性的核心模块。把"解析一个媒体路径"升级为搜索:
`(path) → (哪个账号, fsid)`。冷却、负向标记、失败分类全部收在这一个模块内部,
handler 看不到这些细节。这一步做完应用行为与现在完全一致(还没有消费方接搜索式调用)。

## 范围

### 新建 `proxy/MediaLocator.kt`

- `data class AccountChoice(val token: String?)`(null = 首选账号;显式 token = 点名)
  也定义在这个文件。
- 构造:`MediaLocator(defaultClient: BaiduYunClient, tokenProvider: () -> List<String>,
  ttlMillis: Long)`。
- 两个入口:
  - `suspend fun locate(yunPath: String): Located?` —— **搜索式**:按池顺序(去重保序、
    跳过冷却中)逐账号解析,第一个拿到 fsid 的胜出;负结果 / 冷却 / 失败分类见
    spec「探测状态机」。
  - `suspend fun locate(yunPath: String, token: String?): Located?` —— **点名式**:
    只查那一个账号,绝不替它探测别的账号(同 python ADR 0002 决定 4);
    `token == null` / 空串 → 首选账号。
- `Located(account: AccountChoice, fsid: Long)`,附带能拿到该账号的
  `BaiduYunClient`(handler 的 IO 用)。
- 失败分类由步骤 01 的 errno 提供:-6 → 冷却 600s;-9/-12 → 标记目录试过,不算错误;
  其它 → 冷却 60s 记为上游错误。冷却表**全局一张**(冷却的是账号,不是某个 index 实例),
  用单调时钟。
- **有界映射**(无 LRU):`token → (BaiduYunClient, YunIndex)`;首选 token 复用
  `defaultClient`,其余按需创建;上限自然由设置条数决定。
- **生命周期**:暴露 `onTokensChanged(tokens: List<String>` 或内部观察 provider 差异)
  —— 被删 token 的 client `close()`、index 与冷却 / 负向标记作废;新 token 懒建。
- `clearCaches()`(清所有作用域 index)、`close()`(关所有非共享 client)。
- 搜索 API 的形状:接受"内容获取尝试"闭包(见 spec「实现细节」—— playlist 下载失败
  按 errno 回传循环继续下一个账号;本步先给出接口与单账号行为,闭包闭环在 04 接线时验证)。

### 改 `proxy/YunIndex.kt`(降级为内部零件)

- 保留每账号一个实例的用法;`fsid()`:捕获 `BaiduApiException.isNotFound` → 返回 null
  并**标记目录试过**(不再让"没有"冒成 502);其它异常(含 -6)照抛。
- 新增 `attemptedDirs: ConcurrentHashMap<String, Long>`(60s 窗口、上限 128,
  超限逐最旧),窗口内直接判"没有",不再重列目录。
- 注意 `dirLocks` 保留(并发去重与缓存内容无关)。

## 完成标准

- 无消费方接搜索式调用时,行为与现在一致(既有 handler 仍走旧路径)。
- 点名式与搜索式对单账号场景返回一致结果。
- 冷却与负向标记各有日志(只打账号序号与 path,不打 token 原文)。
- `./gradlew assembleDebug` 通过。

## Comments
