# 03 — m3u8 注入 + 路由层凭证解析

**Status:** resolved
**Remote:** https://github.com/iamshijun/hls_yunpan_android/issues/5
**Type:** task
**Blocked by:** —

第三步,两个互不依赖的契约件:`M3u8Rewriter` 的 token 注入、`HlsProxyHandler` 的
query 解析。本步做完行为仍与现在一致(还没有 handler 消费注入与 AccountChoice)。

## 范围

### 改 `proxy/M3u8Rewriter.kt`

- `rewrite(content: ByteArray, basePath: String, token: String? = null): ByteArray`。
- **token == null 时走原路径,输出逐字节不变**(验收 1 的承诺)。
- token 非空时注入到(相对地址才注入,`urlenc` 编码):
  - 分片行(非 `#` 开头、非 `http` 开头):`/hls/<番号>/seg_0001?access_token=<urlenc>`
  - 带 `URI="…"` 属性的 `#` 行(如 `#EXT-X-MAP`):`URI` 值为相对路径时追加;
    绝对 `http(s)://` URI 与其它 `#` 行、空行**原样不动**
  - 注意分片行既有改写(相对 → 根相对)与注入是叠加关系,不是二选一
- **不动**下载侧 `DownloadManager.resolveSegmentNames` 的解析语义(那是另一份实现)。

### 改 `proxy/HlsProxyHandler.kt`

- 在 `handle` 的分发处解析一次 query:
  `val choice = call.request.queryParameters["access_token"]?.takeIf { it.isNotBlank() }
  ?.let { AccountChoice(it) } ?: AccountChoice(null)`。
- 以参数下传两个 handler(`handle(call, path, choice)` 签名在 04 改)。
- 闸门判定取 `path.substringBefore('/')` 的逻辑不动(query 不影响路径段)。
- **不校验白名单**:任意非空 token 都接受(spec 决策 8;本机单用户)。
- 日志继续只打不含 query 的 path(token 原文不进日志,spec 决策 10)。

## 完成标准

- `token == null` 时 rewriter 输出与改动前逐字节相同。
- 注入只发生在相对 URI;绝对 URI / 属性行外的 `#` 行不动。
- `HlsProxyHandler` 分发行为不变(02 尚未接线时 handler 收到 choice 但不消费)。
- `./gradlew assembleDebug` 通过。

## Comments

**已完成**(master,commit `4f2321b`)

- `proxy/M3u8Rewriter.kt`:`rewrite(content, basePath, token: String? = null)`。
  `token == null` 走原路径(**输出逐字节不变**,原实现原样搬进 `rewriteRelative`);
  非空时在既有「相对 → 根相对」改写之后给相对分片行与 `URI="…"` 属性值追加
  `?access_token=<urlenc>`,绝对 `http(s)` 与其它 `#` 行、空行不动。
- `proxy/HlsProxyHandler.kt`:分发前解析一次 `access_token` → `AccountChoice`(空/缺失 = 首选),
  下传两个 handler;无白名单;日志仍只打不含 query 的 path。

**偏离(有意)**

- 票说「`handle(call, path, choice)` 签名在 04 改」;实际本步就把签名改到位(两个 handler
  先接住参数、`@Suppress` 不消费),省掉一次「先加默认参数再删」的来回。
