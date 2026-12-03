# 04 — 设置页:外部服务地址、访问 token、测试连接

**Status:** ready-for-agent
**Remote:** —
**Type:** task
**Blocked by:** 01, 03

第四步,用户能自己填。顺手把 `AppRoot` 里已经 8 个位置参数的 `onSave` 收成数据类,
再把「测试连接」做出来 —— 这是唯一能区分「地址打错 / 服务没起 / 凭证被拒」的手段。

## 范围

### `ui/SettingsScreen.kt`

- 新增「外部代理服务」分组(放在「影片信息服务地址」下方):
  - 输入框:`外部服务地址(留空则用本机代理)`,占位
    `http://192.168.1.10:8000`,副标题写清两种可接受形态与网络前提:
    「留空时由 App 自己起本机代理(现状)。填写后取流交给外部 hls_pan 服务;
    填到 `http://主机:端口` 就行,`/hls` 会自动补上(已经带了也不会重复)。
    支持局域网明文地址。切换模式需重启播放服务生效。」
  - 输入框:`外部服务访问 token(可留空)`,说明「对应服务端 `?access_token=`;
    留空则用服务端配置的默认 token。」并加一句风险提示:
    「局域网明文会把这个 token 暴露给同一网段,只在你信任的网络里使用。」
  - 按钮:`测试连接` —— 拿当前输入框的值构造端点,`GET <health>`,8 秒超时,
    结果用 Snackbar 显示:`连接成功` / `HTTP <code>` / `无法连接: <原因>`。
    输入为空时按本地模式探测(App 未起代理则如实报「本机代理未运行」)。
- 「清除缓存」文案按模式分叉:外部模式下改为「缓存由外部服务管理,这里只清除播放进度」。
- 底部提示补一句:外部服务地址与 token 保存后立即生效;切换模式需重启播放服务。

### `ui/AppRoot.kt`

- 新数据类 `SettingsDraft(token, movieApiBaseUrl, proxyBaseUrl, proxyAccessToken,
  backgroundPlayback, doubleTapToSeek, autoPlay, allowPlaybackOnMetered,
  allowDownloadOnMetered, skipAllMissingSegments)`,`SettingsScreen(onSave: (SettingsDraft) -> Unit)`
  与 `AppRoot` 的组装/落盘改为读数据类字段,不再改位置参数顺序。
- 保存前校验外部服务地址:`SettingsDraft.proxyBaseUrl` 非空且
  `PlaybackEndpoint.normalizeBaseUrl` 返回 `null` → 不落盘,Snackbar 提示格式错误。

### 探测实现

- 新建 `core/HealthProbe.kt`:`suspend fun probe(url: String, timeoutMs: Long = 8000): Result<String>`,
  用 `BaiduYunClient` 已有的 Ktor OkHttp 引擎同一套依赖即可(不新增库),
  返回响应正文截断到 200 字符。仅设置页使用。

## 验收

1. `./gradlew assembleDebug` 通过。
2. 留空保存 → 本地模式,播放正常;「测试连接」在播放服务未启动时如实报「本机代理未运行」。
3. 填 `http://192.168.1.10:8000`(局域网跑 `hls_pan`)→ 「测试连接」显示 `连接成功`,
   且播放页能真播(明文放行见 03 票)。
4. 填错端口 → `无法连接: ConnectException`;填 `http://no-such-host:8000` →
   `无法连接: UnknownHostException`。
5. 填 `http://192.168.1.10:8000/hls`(已经带了前缀)→ 与不带的地址得到同一行为,
   不出现 `/hls/hls`。
6. 填 `127.0.0.1:8000`(漏 scheme)→ 保存被拒并提示格式错误,DataStore 未被写脏。
7. 保存后不重启进程:下一次进入播放页用的是新值;换模式(空↔非空)按文案重启播放服务生效。
8. 其余开关行为不变(逐个点一遍:后台播放、双击、自动播放、两个数据开关、跳过分片)。

## 不做

- 不做端点预设列表、二维码扫描、mDNS 发现。
- 不改首页/列表页。