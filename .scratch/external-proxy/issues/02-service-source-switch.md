# 02 — PlaybackService 按配置选播放来源

**Status:** ready-for-agent
**Remote:** —
**Type:** task
**Blocked by:** 01

第二步,接上消费方。`proxyBaseUrl` 留空时完全走现状(起本机代理),非空时不启动本机代理
并把播放列表指向外部服务。这一步之后,手工改 DataStore 就能验证外部播放。

## 范围

### `service/PlaybackService.kt`

- `onCreate`:
  - 读配置快照(现在只 `container.appSettings.get()`,再加读两个 `StateFlow` 的当前值)。
  - `proxyBaseUrl` 为空 → 照旧 `container.createProxyGraph(config)`,`port = graph.port`,
    `endpoint = PlaybackEndpoint.Local(port)`。
  - 非空 → 不调 `createProxyGraph`,`proxyGraph = null`,`port` 保持 `-1`,
    `endpoint = PlaybackEndpoint.Remote(normalizeBaseUrl(...)!!, config.proxyAccessToken)`。
    `normalizeBaseUrl` 返回 `null`(旧版写入的脏数据)→ 落回 `Local` 并在日志里警告。
- `buildPlaylistUri(mediaId)` → `HlsPaths.playlistUrl(currentEndpoint(), mediaId)`。
- `currentEndpoint()`:两种模式都不热切,但 token 允许热更新 —— `Local` 直接返回启动时的
  `Local(port)`;`Remote` 每次读 `appContainer.proxyBaseUrl.value` / `proxyAccessToken.value`
  重建(base 变了就用新的,代理启停状态不变)。设置页文案按「换模式需重启播放服务」写。
- `onDestroy` 的 `proxyGraph?.let { ... }` 保持不变(`null` 时自然跳过)。
- 类注释补两种模式与新快照规则。

## 验收

1. `./gradlew assembleDebug` 通过。
2. `proxyBaseUrl` 留空:与改动前逐字节一致。`logcat -s PlaybackService:ProxyServer`
   仍出现「本地代理已启动: http://127.0.0.1:<port>」,播放正常。
3. 填入局域网的 `hls_pan` 地址(如 `http://192.168.1.10:8000`):重启播放服务后日志**没有**
   「本地代理已启动」,播放正常,`hls_pan` 侧日志能看到 `/hls/<番号>/playlist.m3u8` 与分片请求。
4. 外部服务停掉:进入播放页会失败,不残留 Ktor 监听
   (`adb shell "cat /proc/net/tcp | grep :8000"` 之类自行确认端口未被占用)。
5. 改回留空:重启播放服务后本地代理恢复。

## 不做

- 不做故障自动回落本地代理(决策:显式配置优先,失败就是失败)。
- 不改下载与列表链路。