# 05 — 错误分类与移动数据闸门按模式分流

**Status:** ready-for-agent
**Remote:** —
**Type:** task
**Blocked by:** 02

第五步,收掉外部模式引入的两种误判:403 嗅探把服务端的拒绝当成移动数据闸门;
以及地址不可达、凭证被拒都变成裸的 ExoPlayer 错误码。

## 范围

### `ui/PlaybackController.kt`

`describeError` 改为按模式分流,取端点状态由注入的 `() -> PlaybackEndpoint?` 提供
(AppRoot 从 `AppContainer` 的两个 `StateFlow` 现算,避免把整个容器塞进 UI):

| 情况 | 文案 |
|---|---|
| `Local` 且 `ERROR_CODE_IO_BAD_HTTP_STATUS` 且含 403 | 「已暂停:当前为移动数据」(现状) |
| `Remote` 且 401 / 含 401 | 「代理服务拒绝了凭证:检查设置里的访问 token」 |
| `Remote` 且 `ConnectException` / `UnknownHostException` / `ERROR_CODE_IO_NETWORK_CONNECTION_FAILED` | 「代理服务不可达:检查地址与服务是否在运行」 |
| 其他 | 现状的 `<codeName>: <message>` |

- 403 嗅探的注释同步改成「只在本机代理下有这个含义」。

### `service/PlaybackService.kt`

- 不改 `pauseForMeteredGate` / `resumeAfterMeteredGate`(本来就与模式无关)。
- 确认外部模式下 401/404 不会被误当成闸门暂停:错误监听只影响文案,不置 `gatePausedPlayback`。

### `core/HlsProxyHandler.kt` / `core/ProxyErrors.kt`

- 不动。外部模式的错误码解释只发生在 UI 层。

## 验收

`./gradlew assembleDebug` 通过,真机四类场景各走一遍:

1. 本地模式 + 移动数据:开始播放被 UI 拦;播放中切移动数据 → 「已暂停:当前为移动数据」,
   回 WiFi 自动续播(与改动前一致)。
2. 外部模式 + 移动数据:同上,且**不**出现「已暂停:当前为移动数据」(代理没参与)。
3. 外部模式 + 服务未起:`代理服务不可达`。
4. 外部模式 + 服务端白名单未放行该 token:`代理服务拒绝了凭证`。
5. 局域网明文地址能播(03 票放行),不出现「明文被拦」。

## 不做

- 不加重试/退避,不做自动回落本地代理。
- 不把 ExoPlayer 的 `errorCodeName` 全表映射成人话(只覆盖上面四类)。