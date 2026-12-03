# 01 — 错误模型 errno 化(纯重构,行为不变)

**Status:** resolved
**Remote:** https://github.com/iamshijun/hls_yunpan_android/issues/3
**Type:** task
**Blocked by:** —

第一步。探测要区分"凭证失效 / 确定没有 / 上游故障",现状的 `BaiduApiException`
只有 message 字符串,`ProxyErrors` 靠 `message.contains("未配置 access_token")` 匹配。
先把错误变成可按类型分流的,这一步做完应用行为与现在完全一致。

## 范围

### `baidu/BaiduApiException.kt`

- `class BaiduApiException(message: String, val errno: Int? = null) : Exception(message)`。
- 分类属性:`isTokenInvalid`(errno == -6)、`isNotFound`(errno ∈ {-9, -12})。
- 新增 `class MissingTokenException : Exception("未配置 access_token")`(或继承
  `BaiduApiException`,errno 为 null)——`requireToken()` 改抛它,
  替掉靠 message 匹配的判定。

### `baidu/BaiduYunClient.kt`

- 4 处 `errno != 0` 抛出点(`getFileList`、`fetchDownloadUrls`、`rename`、`deleteFiles`)
  构造异常时带上 `resp.errno`。
- `requireToken()` 抛 `MissingTokenException`。

### `core/ProxyErrors.kt`

- `statusFor` / `messageFor` 改按类型匹配(`e is MissingTokenException` → 401 +
  「请先在设置中填写 access_token」),**不再做字符串匹配**;文案与状态码不变。

## 完成标准

- 单 token 播放 / 下载 / 删除路径行为与改动前一致(401 场景文案不变)。
- `./gradlew assembleDebug` 通过。

## Comments

**已完成**(master,commit `fbe7c14`)

- `baidu/BaiduApiException.kt`:`open class BaiduApiException(message, val errno: Int? = null)` +
  `isTokenInvalid`(errno −6)/ `isNotFound`(errno ∈ {−9, −12});新增
  `MissingTokenException : BaiduApiException`(errno 为 null)。
- `baidu/BaiduYunClient.kt`:`getFileList` / `fetchDownloadUrls` / `rename` / `deleteFiles`
  四处 `errno != 0` 都带上 `resp.errno`;`requireToken()` 改抛 `MissingTokenException`。
- `core/ProxyErrors.kt`:改按类型匹配,`MissingTokenException` → 401 +「请先在设置中填写
  access_token」,`BaiduApiException` → 502;文案与状态码不变。

行为与改动前一致。构建需 `JAVA_HOME=jdk-17`(本机默认 GraalVM 21 会让
`JdkImageTransform` 失败)。
