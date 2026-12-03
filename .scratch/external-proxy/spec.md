# 外部代理(可选把取流委派给 hls_pan 服务)

**Status:** ready-for-agent(方案已定稿,未开工)
**Blocked by:** `.scratch/multi-token-playback/`(01–06 全部完成后才开工)
**Remote:** —
**Origin:** 用户需求 —— 内置代理保留,新增「设置里填一个外部服务地址」的能力;
留空时一切照旧走本机 Ktor 代理,填了就把取流交给外部 `hls_pan`(同目录的 python 服务)。
本地模式仍是日常主路径。

## 问题

App 的播放链路和本机代理焊死:`PlaybackService.onCreate` 无条件
`createProxyGraph(config)` 起 Ktor,`buildPlaylistUri` 永远拼
`http://127.0.0.1:<port>/hls/<番号>/playlist.m3u8`。
服务端 `hls_pan` 已经能提供同一形状的播放列表(且带服务端 token 池、磁盘缓存、
fsid 存储),但 App 没有任何办法把请求指过去。

## 关键事实(已勘察)

| 事实 | 证据 |
|---|---|
| 路径约定天然兼容,零翻译 | App 拼 `/hls/<番号>/playlist.m3u8`(`core/HlsPaths.kt`);服务端路由前缀 `HLS_URL_PREFIX = "/hls"`(`hls_yunpan/app/utils/paths.py`),再把相对路径挂到 `yun_path_prefix = /apps/asitanokibou/movies`(`hls_yunpan/config/settings.py`),与 `BuildConfig.BAIDU_APP_NAME = "asitanokibou"`(`app/build.gradle.kts:56`)一致 |
| 服务端凭证 = 播放链接上的 `?access_token=` | `hls_yunpan/app/routes/token_gate.py`:非白名单 → 401;重写时注入到每条相对 URI(`app/utils/m3u8_parser.py:_inject_token`) |
| 两端都有同形健康检查 | 本机 `ProxyServer` 的 `GET /health` 与 `hls_yunpan/app/routes/health.py`,一次探测对两种模式都成立。外部服务永远是 `hls_pan`, `/hls` 与 `/health` 是它的固定契约,App 可以直接依赖 |
| 明文 HTTP 只放行回环 | `res/xml/network_security_config.xml` 只有 `127.0.0.1` / `localhost`;Android 域名白名单不支持网段/通配,不能让用户输入的 LAN 地址动态放行 |
| 移动数据闸门有两个执行点 | 代理内 403(`proxy/HlsProxyHandler.kt`)+ UI 端「403 只可能是闸门」推断(`ui/PlaybackController.kt:59`);另有时刻生效的 `PlaybackService.pauseForMeteredGate` |
| 列表/下载/删除不经代理 | `data/MovieRepository.directories` → `BaiduYunClient.getFileList`;`download/DownloadManager` + `SegmentFetcher` 直接取百度直链 |
| 设置页保存是一次性位置参数 lambda | `ui/AppRoot.kt:295` 已 8 个位置参数,本特性要再加 2 个 |

## 决策

| # | 决策 |
|---|---|
| 1 | **范围 = 只有播放取流**。片库列表、下载、删除继续直连百度;外部服务不提这类接口(`hls_pan` 只有 `/hls`、`/metadata`、`/api/catalog`) |
| 2 | **留空即本地**,不加「本地/外部」开关字段。`proxyBaseUrl` 是唯一真相,避免开关与输入框互相矛盾 |
| 3 | **URL 归一化**:接受 `scheme://host[:port]` 或 `scheme://host[:port]/hls`;去首尾空白与尾部斜杠,末尾已是 `/hls` 就不重复补,否则 App 补上。完整 playlist 地址不做兼容,按格式错误提示。依据:外部服务永远是 `hls_pan`,`/hls` 是它的固定契约,不属用户输入 |
| 4 | **放行局域网明文**:外部模式常态跑在 `http://192.168.x.x:8000`,Android 无法按运行时输入的地址动态放行,所以 `base-config cleartextTrafficPermitted="true"`;同时把 `baidu.com` / `baidupcs.com` 反向钉死成 `false`,避免重定向把 `access_token`、dlink 降到明文。不做运行期明文开关,不做编译期 IP 白名单 |
| 5 | **代理凭证独立一项**:可留空的「外部服务访问 token」,拼成 playlist URL 的 `?access_token=`;分片 URL 的 token 由服务端注入,App 不参与 |
| 6 | **闸门判定按模式分流**:403 嗅探只在 `Local` 模式生效;`Remote` 模式靠 `pauseForMeteredGate` + UI 现有入口。错误文案分四类:本地 403 / 凭证被拒(401) / 代理不可达 / 其他 |
| 7 | **外部模式不启动本机代理**:`createProxyGraph` 只在 `Local` 模式调用 |
| 8 | **设置页加「测试连接」**,探所选端点的 `/health`(两种模式同形),覆盖「地址打错 / 服务没起 / 凭证被拒」 |
| 9 | **`multi-token-playback` 不冻结、先做完**,本地模式仍是主路径;本特性排在它之后,复用它落在路由层的 `?access_token=` 解析形状 |
| 10 | 外部模式下「清除缓存」只清播放进度,文案改为「缓存由外部服务管理」(fsid 缓存在服务端) |

## 运行时契约

```
AppConfig
  proxyBaseUrl    : String   // 留空 = Local
  proxyAccessToken: String?  // 只用于 Remote

PlaybackEndpoint
  Local(port)                       ← proxyBaseUrl 留空,port 来自刚起的 Ktor
  Remote(baseUrl, token?)           ← proxyBaseUrl 非空,不启动 Ktor

HlsPaths.playlistUrl(endpoint, 番号)
  Local  → http://127.0.0.1:<port>/hls/<番号>/playlist.m3u8          (与现状逐字节相同,无参数)
  Remote → <base>/hls/<番号>/playlist.m3u8[?access_token=<urlenc>]   (base 末尾已是 /hls 则不重复补)
```

配置在设置保存后立即生效:`AppContainer` 暴露 `proxyBaseUrl` / `proxyAccessToken` 的
`StateFlow`(与 `backgroundPlayback` 同模式),`PlaybackService.onAddMediaItems` 每次取最新值。
本地模式下 `proxyBaseUrl` 由空改非空、或反过来,需要重启播放服务才能换模式(端口/引擎是
服务启动时的快照),设置页文案明说这一点。

## 模块改动清单

| 文件 | 改动 |
|---|---|
| `core/PlaybackEndpoint.kt`(新) | `sealed interface PlaybackEndpoint { Local(port) / Remote(baseUrl, token) }` + `normalizeBaseUrl(raw): String?` 归一化 |
| `core/HlsPaths.kt` | `playlistUrl(endpoint, dir)` 取代 `playlistUrl(port, dir)`;`PROXY_ROOT_PATH`、`PLAYLIST_NAME` 保留 |
| `config/AppSettings.kt` | `proxyBaseUrl: String`、`proxyAccessToken: String?` + 两个 preferences key |
| `di/AppContainer.kt` | 两个 `StateFlow` 下发;`createProxyGraph` 调用点从 `PlaybackService` 收回语义(不改签名) |
| `service/PlaybackService.kt` | `onCreate` 按配置决定起不起代理;`buildPlaylistUri` 走 `PlaybackEndpoint`;类注释补两种模式 |
| `ui/SettingsScreen.kt` / `ui/AppRoot.kt` | 两个新输入框 +「测试连接」;`onSave` 的 8 个位置参数收成 `SettingsDraft` 数据类 |
| `ui/PlaybackController.kt` | 错误分类(不可达 / 401 / 其他);403 嗅探仅在 `Local` 模式 |
| `core/HealthProbe.kt`(新) | 设置页「测试连接」用的 `/health` 探测 |
| `res/xml/network_security_config.xml` | `base-config` 放行明文;`baidu.com` / `baidupcs.com` 反向禁止明文 |
| `core/ProxyErrors.kt` | 不新增分支,保持「本机代理错误码」职责 |
| `docs/adr/0004-*`、`GLOSSARY.md`、`CLAUDE.md` | 决策与词汇(`外部代理`、`播放来源`) |

**不动**:`proxy/*`、`baidu/*`、`download/*`、`data/*`、`tools/*`。

## 与 multi-token-playback 的关系

- 那张票在 `HlsProxyHandler` 路由层解析 `?access_token=` 并以 `AccountChoice` 下传。
  本特性在 `Remote` 模式往 playlist URL 上带 `?access_token=`,是**服务端**的凭证,
  两者语义不同但载体同形,不冲突。
- 那张票决策 9 明确「本地模式的 playlist URL 仍不带 token」,本特性也只在 `Remote` 模式
  附加 token,本地模式保持无参数。
- 两个特性都要改 `AppSettings` / `SettingsScreen` / `AppRoot`。按决策 9 的顺序不存在并发,
  本特性落地时可以顺手把 `onSave` 的位置参数收成数据类。

## 验收

1. `proxyBaseUrl` 留空:代理日志、playlist URL、播放行为与改动前**逐字节相同**。
2. 填局域网地址(如 `http://192.168.1.10:8000`):本机 Ktor 不启动,ExoPlayer 直接请求外部服务
   并**能真播**(明文已在 03 票放行);`logcat -s PlaybackService:ProxyServer` 无「本地代理已启动」。
3. 填 `http://192.168.1.10:8000`、`http://192.168.1.10:8000/`、`http://192.168.1.10:8000/hls`
   三种写法得到同一个 playlist URL(`<origin>/hls/<番号>/playlist.m3u8`)。
4. 服务没起时进入播放页:提示「代理不可达」,不是裸的 ExoPlayer 错误码。
5. 服务端配了白名单、App 未填 token 或填错:提示「凭证被拒(401)」。
6. 百度接口仍强制 TLS:`http://pan.baidu.com` 类地址被系统拦(反向约束生效)。
7. 移动数据下开始播放被 UI 拦;播放中切到移动数据被 `pauseForMeteredGate` 暂停,
   回到 WiFi 自动续播。两种模式表现一致,且不再出现误报的「已暂停:当前为移动数据」。
8. 「测试连接」对本地与外部端点都返回 ok;清空 URL 后本地模式恢复可用。

每步 `./gradlew assembleDebug`;真机验证
`adb shell logcat -s PlaybackService:ProxyServer:PlaybackController:MediaSessionService`。

## 不做(明确排除)

- 片库列表走外部服务(需要 `hls_pan` 新增列百度目录的接口)→ 另开票。
- 下载走外部服务(`DownloadManager` 直连百度的双车道取直链无法用 `/hls` 等价替代)→ 另开票。
- 全局无约束地放开明文(百度域名必须继续 TLS-only)。
- 运行期明文开关、编译期局域网 IP 白名单、自签证书信任锚。
- 三态模式开关、多端点配置、自动发现(mDNS)、故障时自动回落本地代理。
- 自动化测试(仓库无测试源集,沿用既有约定)。

## Comments

**2026-12-03 grilling 第一轮(Q1–Q5)** —— 原提议是「只做播放器、删掉内置代理」。
用户澄清:内置代理保留,外部服务是新增可选项。

**第二轮(Q1–Q8,全部采用推荐答案)**:
模式判定用「URL 留空」(Q1)、URL 归一化只接受两种形态(Q2)、明文只放行回环(Q3,已被下次追加推翻)、
代理 token 独立字段(Q4)、闸门按模式分流(Q5)、外部模式不起本机代理(Q6)、
加「测试连接」(Q7)。

**2026-12-03 追加**:外部模式常态是局域网,需要放宽明文。决策 4 改为
「`base-config` 放行明文 + 百度域名反向钉死 TLS」,新增 03 票(网络安全配置),
原 03→04、原 04→05、原 05→06,错误分类去掉已不再发生的「明文被拦」。

**2026-12-03 追加 2(已回退)**:一度决定「`base` 就是播放列表根,App 不补 `/hls`,
测试连接只探 `base` 本身」,理由是挂载点理论上未知。用户复核后推翻:外部服务永远是
`hls_pan`,`/hls` 与 `/health` 是它的固定契约,泛化推断只增加认知负担。决策 3 与 8
维持第二轮原样。

**Q8 追加**:`multi-token-playback` 不冻结,本地模式仍是主路径,本特性在其完成后开工。