# 01 — 播放来源类型与 URL 构造器(无行为变化)

**Status:** ready-for-agent
**Remote:** —
**Type:** task
**Blocked by:** `.scratch/multi-token-playback/issues/06-docs.md`

第一步。先把「播放来源」变成一个有名字的类型,并让播放列表 URL 的拼装只有一个入口。
这一步不接消费方,应用行为与现在完全一致。

## 范围

### 新建 `core/PlaybackEndpoint.kt`

```kotlin
sealed interface PlaybackEndpoint {
    data class Local(val port: Int) : PlaybackEndpoint
    data class Remote(val baseUrl: String, val token: String?) : PlaybackEndpoint
}
```

- `fun normalizeBaseUrl(raw: String): String?` —— 纯函数,返回 `null` 表示格式不合法。
  - 去首尾空白、去尾部 `/`(多个一并去掉)。
  - 必须以 `http://` 或 `https://` 开头,`host` 非空。
  - 末尾已是 `/hls` 则原样保留,否则保留为 origin,由 `playlistUrl` 补 `/hls`。
    依据:外部服务永远是 `hls_pan`,`/hls` 是它的固定契约。
- `fun healthUrl(endpoint): String` —— `Local` 为 `http://127.0.0.1:<port>/health`,
  `Remote` 为 `<origin>/health`。两种模式同形,一次探测写完。

### `core/HlsPaths.kt`

- `playlistUrl(endpoint: PlaybackEndpoint, relativeDir: String): String`
  取代 `playlistUrl(port: Int, relativeDir: String)`:
  - `Local` → `http://127.0.0.1:<port>/hls/<dir>/playlist.m3u8`,**无 query**,与现状逐字节相同。
  - `Remote` → `base` 若不以 `/hls` 结尾先补 `/hls`,再拼 `/<dir>/playlist.m3u8`;
    token 非空时追加 `?access_token=<URL 编码>`(`java.net.URLEncoder.encode(token, "UTF-8")`)。
- 保留 `PROXY_ROOT_PATH`、`PLAYLIST_NAME`、`BAIDU_MEDIA_ROOT`、`toRelativePath`。

### `config/AppSettings.kt`

- `AppConfig` 加 `proxyBaseUrl: String = ""`、`proxyAccessToken: String? = null`。
- `configFlow` 读取两个新 key;`update(config)` 写入(空串写空串,token 空写 null)。

### `di/AppContainer.kt`

- `val proxyBaseUrl: StateFlow<String>`、`val proxyAccessToken: StateFlow<String?>`,
  由 `configFlow` 派生(与 `backgroundPlayback` 同写法)。

## 验收

1. `./gradlew assembleDebug` 通过。
2. 全仓库 `HlsPaths.playlistUrl(` 的调用点只有 `service/PlaybackService.kt` 一处,
   且传的是 `Local(port)` → 播放、拖动、续播与改动前无差别(真机过一次)。
3. `normalizeBaseUrl` 人工过一遍:
   `http://127.0.0.1:8000`、`http://127.0.0.1:8000/`、`http://192.168.1.10:8000/hls`、
   `https://x.vercel.app` → 合法;`127.0.0.1:8000`、`ftp://x`、空串 → `null`。
4. `playlistUrl(Remote(base), "ABC-123")` 三种 base(`origin`、`origin/`、`origin/hls`)
   都得到 `<origin>/hls/ABC-123/playlist.m3u8`,不出现 `/hls/hls` 或漏 `/hls`。

## 不做

- 不改 `PlaybackService` 的代理启停逻辑(留给 02)。
- 不加设置页字段(留给 04)。
- 不做 `/hls` 之外的挂载点兼容(外部服务永远是 `hls_pan`);不接受完整 playlist 地址。
- 不做 URL 规范化之外的推断(大小写、默认端口、重定向)。
- 不加测试源集。