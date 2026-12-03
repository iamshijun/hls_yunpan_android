# 04 — 两个 handler 接线(探测闭环 + 点名分片)

**Status:** resolved
**Remote:** https://github.com/iamshijun/hls_yunpan_android/issues/6
**Type:** task
**Blocked by:** 02, 03

第四步,行为开始生效:m3u8 handler 走搜索闭环,chunk handler 走点名。
两个 handler 的依赖从 `(BaiduYunClient, YunIndex)` 换成 `(MediaLocator, …)`。

## 范围

### 改 `proxy/HlsM3u8Handler.kt`

- 构造参数改为 locator(+ 现有 `BaiduYunClient` 由 `Located.account` 提供)。
- `handle(call, path, choice)`:
  - `choice.token == null` 且池 > 1 → **搜索闭环**:按池顺序逐账号
    `fsid 解析 → playlist 内容下载`;下载失败按 errno 回传循环继续下一账号
    (locator 的 attempt 闭包,见 spec「实现细节」)。
  - 命中:winner token **非首选** → `rewrite(content, requestPath, token = winner)`
    且响应头 `Cache-Control: private, no-store`;winner 是首选 → token 不注入,
    响应与现状一致。
  - 全未命中:有过上游错误 → 502;否则 404。
  - 全部账号在冷却期 → 走首选账号的单账号路径(不凭空 404,spec 决策 5)。
  - `choice.token != null`(点名)→ 只查那个账号,不探测。
- 命中 / 冷却日志只打账号序号与 path。

### 改 `proxy/HlsChunkHandler.kt`

- 构造参数改为 locator。
- `handle(call, path, choice)`:用 `locator.locate(yunPath, choice.token)` **点名式**
  解析(首选复用共享 client/index;探测时已填好命中账号的目录缓存,零额外 RTT)。
- 流式转发、探测计时、日志结构不变;日志只打不含 query 的 path。

### 改 `di/AppContainer.kt`(接线点)

- `createProxyGraph` 用 `MediaLocator` 组装两个 handler(完整的热更 / 清理接线在 05)。

## 完成标准

- spec 验收 2 / 3 / 4 通过(真机):命中第 2 个账号可播、首选失效不阻塞、
  全无 404 / 全错 502。
- 单 token 场景与现状逐字节一致(验收 1 的回归)。
- chunk 点名查询不触发跨账号探测。
- `./gradlew assembleDebug` 通过。

## Comments

**已完成**(master,commit `dcc054e`)

- `proxy/HlsM3u8Handler.kt`:走 `locator.locate(yunPath, choice) { client.downloadBytes(fsid) }`
  —— 命中判据是「fsid + 播放列表下载成功」。命中账号非首选 → 注入 token + `Cache-Control:
  private, no-store`;首选胜出 → 不注入、响应头与改动前一致;全未命中 → 有过上游错误 502、
  否则 404。
- `proxy/HlsChunkHandler.kt`:`locator.locate(yunPath, choice.token)` 点名式,只查那个账号;
  流式转发/计时/日志结构不变。
- `di/ProxyGraph.kt`:改持 `MediaLocator`;`stop()` 顺带 `locator.close()`;`clearCaches()`
  清所有作用域。`di/AppContainer.kt` 用 locator 组装两个 handler。

**未做**:真机验证(本机没有 `adb`)。验收 2/3/4 需设备复核 —— 命中第 2 个账号的日志、
首选失效 10 分钟不重复撞、全无 404 / 全超时 502。
