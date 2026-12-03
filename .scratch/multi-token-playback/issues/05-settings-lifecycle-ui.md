# 05 — 设置多 token + 容器生命周期 + UI

**Status:** resolved
**Remote:** https://github.com/iamshijun/hls_yunpan_android/issues/7
**Type:** task
**Blocked by:** 02

第五步:配置与生命周期。token 池成为一等设置项;删 token 时对应资源被关闭
(第一性重推暴露的真缺口:不做的话 client 悬空到服务重启)。

## 范围

### 改 `config/AppSettings.kt`

- `AppConfig.accessToken: String?` → `accessTokens: List<String>`。
- 新键 `KEY_TOKENS = stringPreferencesKey("access_tokens")`,**换行或逗号分隔、
  去重保序、去空项**(兼容从 python `ACCESS_TOKENS` 逗号写法粘贴)。
- 读取回落:`access_tokens` 无记录时读旧键 `access_token` 单值(老用户升级不丢配置)。
- `setAccessTokens(tokens: List<String>)`;`update()` 写 `KEY_TOKENS` 并**清掉旧键**
  (避免双源)。

### 改 `di/AppContainer.kt`

- `_token: StateFlow<String?>` → `_tokens: StateFlow<List<String>>`
  (collect `configFlow.map { it.accessTokens }`)。
- 共享 client 的 provider = `_tokens.value.firstOrNull()`(即首选账号)。
- **显式命名**:共享实例以 `preferredClient` 语义被 `MovieRepository` /
  `DownloadManager` 消费(约束写进名字,不改行为)。
- locator 由 `_tokens` 灌入:列表变化时 diff —— 被删 token 的 client `close()`、
  index / 冷却 / 负向标记作废;新 token 懒建。
- `releaseProxyGraph` → `graph.stop()` 走 locator 的 `close()`。

### 改 `di/ProxyGraph.kt`

- 持 `MediaLocator`;`clearCaches()` 清**所有**作用域;`stop()` 关所有非共享 client。

### 改 `ui/SettingsScreen.kt`

- 单行 token 输入 → 多行(≥ 3 行),文案:
  「百度网盘 access_token(一行一个,第一行为首选账号;播放按顺序探测,
  第一个找到影片的账号生效)」。
- `onSave` 传列表(按行 / 逗号切分)。

### 改 `ui/AppRoot.kt`

- `hasToken` 判 `accessTokens.isNotEmpty()`;`initialToken` 传
  `accessTokens.joinToString("\n")`。

### 改 `service/PlaybackService.kt`

- 仅更新类注释:playlist URL 不带 token;账号探测在代理层;token 池动态生效。

## 完成标准

- spec 验收 1 / 5 / 6 通过:单 token 逐字节一致;播放中改设置不打断在播、
  下次 playlist 按新列表探测;删 token 无悬空 client;列表 / 下载行为不变。
- 老配置(只有 `access_token` 单值)升级后无感。
- `./gradlew assembleDebug` 通过。

## Comments

**已完成**(master,commit `d08306f`)

- `config/AppSettings.kt`:`AppConfig.accessToken` → `accessTokens: List<String>`;新键
  `access_tokens`(换行或逗号分隔、去空、去重保序),读不到回落旧键 `access_token`;
  `update()` 写新键 + `remove(KEY_TOKEN)`(单一来源);新增 `setAccessTokens()`。
- `di/AppContainer.kt`:`_tokens: StateFlow<List<String>>`;共享实例改名 `preferredClient`
  (约束写进名字,`MovieRepository` / `DownloadManager` 消费);locator 的
  `tokenProvider = { _tokens.value }`。
- `ui/SettingsScreen.kt` 多行输入 + 说明文案,`onSave` 改传 `List<String>`;
  `ui/AppRoot.kt` `hasToken` / `initialTokens` 跟着改。`service/PlaybackService.kt` 更新类注释。

**偏离(有意)**

- 拆 token 文本的实现唯一化为 `AppConfig.parseTokens()`,UI 与 DataStore 共用一份,
  而不是编辑框和设置读取各写一套切分。
- 删掉无人调用的 `AppSettings.setAccessToken()`(新键只经 `update()` / `setAccessTokens()`
  写入,保留旧单值写入口会重新制造双源)。

**未做**:真机验证(本机没有 `adb`)。验收 1/5/6 需设备复核。
