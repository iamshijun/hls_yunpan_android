# 多账号 token 池播放(播放链路跨账号探测)

**Status:** resolved(6 张票全部实现,代码在 master)
**Remote:** https://github.com/iamshijun/hls_yunpan_android/issues/2
**Origin:** 用户需求 —— 参照同目录 python 项目 `hls_yunpan` 的最近提交(`4af2ad1`/`f56b0ca`/`e94530c`,
即 ADR 0001 + ADR 0002):支持配置多个 access_token,播放时按顺序轮询,第一个找到该影片的账号
胜出,后续 playlist / 分片请求都使用该账号的 token(带在参数上)。

## 问题

App 目前只支持**一个** `access_token`(`AppConfig.accessToken`),整条播放链路
(代理 handler、`YunIndex`、`BaiduYunClient`)都隐式绑定在"那一个账号"上。
影片分布在不同网盘账号上时,不在当前账号的片直接 404,用户只能手改设置换 token。

## 关键事实(已勘察)

### Android 侧现状

- 播放取流链:`PlaybackService` 用 `HlsPaths.playlistUrl(port, mediaId)` 构造
  **不带任何参数**的 playlist URL → `ProxyServer` → `HlsProxyHandler` →
  `HlsM3u8Handler`(fsid → `downloadBytes` → `M3u8Rewriter`)→ ExoPlayer 请求 `.ts` →
  `HlsChunkHandler`。两个 handler 在 `AppContainer.createProxyGraph(config)` 组装时
  **固定**持有同一个 `BaiduYunClient` + 同一个 `YunIndex`。
- 三个被"单账号"假设焊死的点(必须先拆):
  1. **fsid 与 dlink 都是账号私有的**。`YunIndex` 的 fsid 缓存、`BaiduYunClient.linkCache`
     (fsid→直链)都隐式绑定那一个账号;A 账号的 fsid 配 B 的 token 必失败。
     → 索引与 client 都要按 token 分作用域。
  2. **`BaiduApiException` 只有 message,没有 errno**。"这个账号上没有这部片"目前是
     `getFileList` 抛异常(errno=-9),探测无法把它与"上游故障"区分开。
     `ProxyErrors` 还在靠字符串匹配 `"未配置 access_token"`。
  3. **`M3u8Rewriter` 只改写非 `#` 且非 `http` 开头的行**,不认识 `#EXT-X-MAP` 等
     属性 URI,也没有注入 token 的能力。
- 范围事实:`ui/MovieListState` 的片库列表经 `MovieRepository.directories()` 只用首选账号
  列根目录;`DownloadManager` 全程直接用同一个 `baidu` 实例。

### python 参照(`hls_yunpan`,ADR 0001 + 0002)

| 主题 | python 决定 |
|---|---|
| 载体 | query `?access_token=`,必须注入进返回的 m3u8(分片行、变体行、`#EXT-X-MAP`/`#EXT-X-MEDIA`/`#EXT-X-I-FRAME-STREAM-INF` 的 `URI="…"`);绝对 http(s) 原样不动 |
| token 池 | `ACCESS_TOKENS` 有序列表,**第一个就是默认**;顺序即优先级,同一文件多账号都有时配置靠前的赢 |
| 探测范围 | 只有 playlist 与 `/metadata` 探测;分片不探测(它带着注入的 token 回来);`?access_token=` 点名时不探测 |
| 失败分类 | -6 凭证失效冷却 600s;-9/-12 确定没有→跳过不算错;超时/其它冷却 60s 记为上游错误;全未命中:有过错误 502,否则 404 |
| 负向缓存 | 每作用域"目录试过"内存标记,60s 窗口、上限 128 |
| 准入 | 白名单 `ALLOWED_ACCESS_TOKENS` + 开放模式 `ALLOW_ANY_ACCESS_TOKEN`(因对公网服务) |

## 讨论过程

两轮:第一轮按需求走查定方向(Q1–Q7,全部采用推荐答案);第二轮用
"把多账号当成 day-1 假设重推"的第一性原理视角复核,砍掉三处从 python 照搬的
外挂结构、暴露一个生命周期缺口(D1–D3,全部采用推荐答案)。

### 第一轮(Q1–Q7)

| 问题 | 结论(已定) |
|---|---|
| Q1 范围:只播放还是连列表/下载 | **只播放**。列表跨账号要先定"分页在多账号间怎么切",下载跨账号要定"任务绑定账号怎么持久化",都是独立语义决策,各留一张后续票 |
| Q2 token 怎么带到后续请求 | **注入 query 原文**(a)。(b)指纹、(c)服务端绑定表被否:指纹多一张表;绑定表引入会话状态、丢失时兜底语义要另定 |
| Q3 配置形态与生效 | 新键 `access_tokens`,一行一个,第一行=首选;回落旧键 `access_token`;每请求读最新列表,不重启 |
| Q4 命中判据与失败分类 | 命中 = fsid + playlist 内容下载成功;errno 分类;-6 冷却 600s;-9/-12 跳过;其它冷却 60s 记上游错误;全未命中 404/502 |
| Q5 冷却与负向标记 | 照搬两档冷却 + 60s 负向标记;**不搬**"全冷却时凭空 404"——退回首选账号单账号路径 |
| Q6 按实例还是加参数 | 每 token 一个 `(BaiduYunClient, YunIndex)` 对;**首选复用共享实例**;(b)全方法加 token 参数被否——6 个方法灌参数 + 漏传一处就串号 |
| Q7 文档 | ADR 0003 + GLOSSARY + CLAUDE.md 一起落,等代码定稿后写 |

### 第二轮(第一性重推暴露的差异)

重推结论:领域形状是 **`(path) → (哪个账号, fsid)` 的搜索**,账号是一等公民;
python 的三模块拓扑(token_pool / token_policy / 作用域源工厂)之所以拆开,是因为它
**对公网服务、token 可由外部请求任意指定**(白名单、开放模式、LRU 上限都是真需求),
Android 的 token 只来自自家设置,那套拓扑是纯开销。

| 差异点 | 结论(已定) |
|---|---|
| D1 | 用 **`MediaLocator` 单深模块**替代 `TokenScopes`+`TokenPool` 双模块:handler 只见 `locate` 一个动作,冷却/负向/失败分类全在内部;且是后续两个议题的现成接缝 |
| D2 | **删掉 LRU**(cargo cult:python 的 32 条上限防的是任意 token 撑爆字典,Android 的 token 数量天然有界);改为**设置有界映射 + token 被删时 close**(这同时补上了原方案的真缺口:删 token 后 client/线程池悬空到重启) |
| D3 | `?access_token=` 解析从两个 handler **上收到 `HlsProxyHandler`(路由层)**,以 `AccountChoice` 下传,契约只有一份实现(与 python token_gate 同构) |
| — | Q2 载体决策保留但**理由修正**:不是"Safari/hls.js 带不了 header"(Android 两端都是自己),而是"URL 自描述无状态,进程死亡/播放器重试/绑定丢失时零兜底成本";附带推论:**不搬白名单**(python 要白名单因为对公网,本机单用户不构成开放代理风险) |

## 决策(汇总)

| # | 决策 |
|---|---|
| 1 | **范围 = 播放链路**。片库列表、下载仍只认首选账号,但要把这层约束**显式命名**(`preferredClient` 被 MovieRepository/DownloadManager 消费),后续各留一票 |
| 2 | 载体 = **注入 query 原文** `?access_token=<urlenc>`(只注入相对 URI;首选账号胜出时不注入);注入了 token 的 playlist 响应 `Cache-Control: private, no-store` |
| 3 | 配置 = 新键 `access_tokens`(**换行或逗号分隔,一行一个,第一行=首选**),读不到回落旧键 `access_token`;探测每请求读最新列表,改设置立即生效,不重启 |
| 4 | 命中 = fsid + playlist 下载成功;`BaiduApiException` 带 `errno` 按类型分类:-6 凭证失效 / -9、-12 确定没有 / 其它上游错;全未命中 → 有上游错误 502、否则 404 |
| 5 | 两档冷却(600s / 60s,全局一张表,冷却的是"账号")+ 每作用域"目录试过"负向标记(60s 窗口、上限 128);全冷却时退回首选账号单账号路径(不凭空 404) |
| 6 | 每 token 一对 `(BaiduYunClient, YunIndex)`,**有界映射**(无 LRU/上限概念);首选账号复用 `AppContainer` 共享实例;token 被从设置中删除时 close 对应 client + 作废其冷却/负向标记 |
| 7 | 深模块 = `proxy/MediaLocator.kt`:`locate(path)` 搜索式 / `locate(path, token)` 点名式;`YunIndex` 降级为其内部零件(每账号一个) |
| 8 | `HlsProxyHandler` 在路由层解析 `?access_token=` 一次,以 `AccountChoice` 下传两个 handler;任意非空 token 都接受(无白名单) |
| 9 | `PlaybackService` 构造的 playlist URL 仍**不带 token**,播放器对账号无感知 |
| 10 | 代理侧日志继续只打不含 query 的 path(token 原文会出现在本机 URL 与 ExoPlayer 内部,不进我们的日志) |

## 运行时契约

```
GET /hls/<番号>/playlist.m3u8                    ← 播放器请求,不带参数
  ├─ 池 > 1 且非显式 token  → 按顺序探测(跳过冷却中)
  ├─ 命中 #k                 → 注入 token(首选不注入)
  └─ 全未命中                → 404 / 502

返回的 m3u8:
  相对分片行        seg_0001  → /hls/<番号>/seg_0001?access_token=<urlenc>
  URI="相对" 属性    #EXT-X-MAP:URI="init.mp4" → …?access_token=<urlenc>
  绝对 http(s)://    原样不动
  其它 # 行/空行     原样不动
  Cache-Control: private, no-store   ← 仅当注入了 token

GET /hls/<番号>/seg_0001?access_token=T
  → locator 点名式解析(T 的 client + index);无 T / T 为空 → 首选账号
```

探测状态机(唯一实现处 = `MediaLocator.locate(path)`):

```
for token in pool(去重保序, 跳过冷却中):
    目录/文件确定没有(-9/-12)  → 标记目录试过, continue         (不算错误)
    fsid + playlist 下载成功   → 命中, 返回 (token, fsid, content)
    -6  (凭证失效)             → 冷却 600s, continue
    其它/超时                   → 冷却 60s, 记为上游错误, continue
全未命中 → 有上游错误 ? 502 : 404
choices 为空(全冷却) → 走首选账号的单账号路径(不 404)
```

## 实现细节(已定,不必再问)

- 探测闭环把"playlist 内容下载"算进命中判据:locator 的搜索 API 接受一个
  内容获取尝试闭包(handler 拿 `Located(account, fsid)` 后下载,失败按 errno 回传循环
  继续下一个账号——同 python `probe(attempt)` 的形状)。**身份解析归 locator,IO 归 handler**。
- chunk 点名查询零额外 RTT:探测时命中账号的 `YunIndex` 已填好目录缓存。
- `YunIndex` 每账号一个:-9/-12 → 返回 null 并标记目录试过(不再抛 502);其它异常
  (含 -6)向上抛给探测侧分类。`attemptedDirs` 60s 窗口、上限 128。
- `M3u8Rewriter.rewrite(content, basePath, token: String? = null)`:token == null 时
  走原路径,**输出逐字节不变**;新增 `URI="…"` 属性行的处理。
- TTL 语义:locator 工厂在代理图创建时快照 `cacheTtlSec`,中途新增账号的 index 用同一快照
  (与"缓存设置快照于服务启动"的既有约定一致)。
- `BaiduApiException(message, val errno: Int? = null)` + `isTokenInvalid`(-6)/
  `isNotFound`(-9、-12);`requireToken()` 改抛新的 `MissingTokenException`;
  `ProxyErrors` 改按类型匹配,401 文案不变。
- 下载侧 `resolveSegmentNames` 的"非 `#` 行即分片"解析是**另一份实现**,改 rewriter
  不得顺手动它。

## 模块改动清单

| 文件 | 改动 |
|---|---|
| `baidu/BaiduApiException.kt` | errno 字段 + 分类属性;新增 `MissingTokenException` |
| `baidu/BaiduYunClient.kt` | 4 处 `errno != 0` 抛出带 errno |
| `proxy/MediaLocator.kt`(新) | 账号池 + 有界映射 + 冷却 + 负向标记 + `locate(path)` / `locate(path, token)`;`AccountChoice` 类型也定义在这里 |
| `proxy/YunIndex.kt` | 降级为 locator 内部零件;负向标记;-9/-12 → null |
| `proxy/M3u8Rewriter.kt` | `token` 参数 + 属性 URI 注入 |
| `proxy/HlsProxyHandler.kt` | 路由层解析 query → `AccountChoice` 下传 |
| `proxy/HlsM3u8Handler.kt` | 搜索闭环 + 注入 + 404/502 |
| `proxy/HlsChunkHandler.kt` | 点名式取 client/index |
| `di/AppContainer.kt` | `_tokens: StateFlow<List<String>>`;locator 观察列表做 client 清理;`preferredClient` 显式命名 |
| `di/ProxyGraph.kt` | 持 locator;`clearCaches()` 清所有作用域;`stop()` 关客户端 |
| `config/AppSettings.kt` | `accessTokens: List<String>` + 回落 + `setAccessTokens` |
| `ui/SettingsScreen.kt` / `ui/AppRoot.kt` | 多行 token 输入;`hasToken` 判列表 |
| `service/PlaybackService.kt` | 仅更新类注释 |
| `docs/adr/0003-*`、`GLOSSARY.md`、`CLAUDE.md` | 决策与词汇记录 |

**不动**:`data/MovieRepository.kt`、`ui/MovieListState.kt`、`download/*`、`tools/*`
(见"不做")。

## 验收

1. 只配 1 个 token:playlist 响应与改动前**逐字节相同**,日志无探测。
2. 配 3 个 token、片在 #2:日志"命中第 2 个账号",`.ts` 请求带 `?access_token=` 且 200。
3. #1 失效:playlist 照样成功,10 分钟内不再撞 #1(日志无重复碰撞)。
4. 三个账号都没有 → 404;三个账号都超时 → 502。
5. 播放中途改设置:已在播的分片不受影响;下次 playlist 按新列表重新探测;删掉的 token 的
   client 被关闭(无悬空)。
6. 片库列表 / 下载行为不变(仍首选账号)。

每步 `./gradlew assembleDebug`;真机验证
`adb shell logcat -s BaiduYunClient:YunIndex:MediaLocator:HlsM3u8Handler:HlsChunkHandler:HlsProxyHandler:PlaybackService`。

## 不做(明确排除)

- 白名单 / 开放模式准入(python 因对公网服务需要;本机 127.0.0.1 单用户不构成开放代理)。
- LRU / 覆盖源上限(python 防任意 token 撑爆字典;Android token 数量由设置有界)。
- "全冷却 → 凭空 404"(退回首选账号路径,行为等价且少一个分支)。
- 片库列表跨账号合并 → `.scratch/multi-account-library/`(远端 #9)。
- 下载任务绑定账号 → `.scratch/download-account-binding/`(远端 #10)。
- 自动化测试(仓库无测试源集,沿用既有约定)。

## Comments

## Comments

**已完成**(2026-08):票 01–06 依次落地,每步 `./gradlew assembleDebug` 通过(本机需
`JAVA_HOME=jdk-17`)。代码提交:`fbe7c14`(errno 模型)、`7900805`(MediaLocator)、
`4f2321b`(注入 + 路由层凭证)、`dcc054e`(handler 接线)、`d08306f`(多 token 设置 + UI)、
`2f5ef47`(ADR 0003 + 词汇表 + CLAUDE.md)。

**未做**:真机验证(本机无 `adb`)。验收 1–6 里的 2/3/4/5 需要在设备上按 spec 的
logcat tag 复核;1/6 是「与改动前逐字节一致 / 行为不变」类断言,已按代码路径保证。
