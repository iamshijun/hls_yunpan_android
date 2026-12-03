# 06 — 文档(ADR 0003 + 词汇表 + CLAUDE.md)

**Status:** resolved
**Remote:** https://github.com/iamshijun/hls_yunpan_android/issues/8
**Type:** task
**Blocked by:** 01, 02, 03, 04, 05

最后一步。代码定稿后落文档,避免 ADR 写成改稿史。

## 范围

### 新建 `docs/adr/0003-multi-token-playback.md`

记录 spec 的决策表与代价,重点段:

- **为什么载体是 query 原文 token**:URL 两端都是本 App 自己(PlaybackService 造、
  ProxyServer 收),自描述无状态 URL 在进程死亡 / 播放器重试 / 绑定丢失时零兜底成本;
  token 只出现在 127.0.0.1 的 URL 上,不构成 python 那种公网开放代理风险,故无白名单。
  (注意:**不是**"因为 Safari/hls.js 带不了 header"——那是 python 的理由。)
- **为什么是 `MediaLocator` 单模块而不是 python 的三模块拓扑**:python 拆开因为
  对公网服务、token 可由外部请求任意指定;Android token 只来自设置,LRU / 白名单 /
  开放模式都是纯开销。
- **代价与边界**:token 原文进本机 URL 与 ExoPlayer 日志(我方日志只打不含 query 的
  path);API 放大(一次冷 playlist 请求最多触 N 个账号的目录列举,负向标记压到
  每 60s 一次);**顺序即隐形优先级**(改列表顺序会改同一部片播哪个账号的版本);
  列表 / 下载不跨账号(指两张后续票)。

### 改 `GLOSSARY.md`

新增词条(避免:把"账号"说成"token"、"命中"说成"找到"):

- **账号池**:设置里有序的网盘凭证列表;顺序即探测顺序与优先级。
- **首选账号**:账号池第一个;胜出时不注入 token,片库列表与下载固定用它。
- **探测**:playlist 请求未点名账号时,按池顺序逐账号解析的动作。
- **命中**:探测中第一个能提供该影片的账号。
- **绑定账号**:一次播放会话实际使用的账号;分片请求点名它。

### 改 `CLAUDE.md`

- 架构表 proxy 行补一句:fsid 索引与直链缓存**按账号作用域隔离**;分片与 playlist 的
  凭证来自 URL 参数(由代理注入,首选账号不注入)。
- 「Important Conventions & Gotchas」补:改 access_tokens 列表立即生效,删掉的账号
  资源会被关闭;同一部片多账号都有时列表顺序决定播哪个版本。

## 完成标准

- ADR 覆盖 spec 决策 1–10 与代价段;理由与第一性重推后的版本一致(不是 python 的
  理由照抄)。
- GLOSSARY 五个词条落齐;CLAUDE.md 两处更新。

## Comments

**已完成**(master,commit `2f5ef47`)

- 新增 `docs/adr/0003-multi-token-playback.md`:决策表(1–10)、载体与深模块理由
  (按第一性重推后的版本,**不是** python 的理由照抄)、代价与边界、明确排除项。
- `GLOSSARY.md`:账号池 / 首选账号 / 探测 / 命中 / 绑定账号 五个词条。
- `CLAUDE.md`:proxy 行补「fsid 索引与直链缓存按账号作用域隔离、凭证来自 URL 参数、
  首选不注入」;Gotchas 补账号池动态生效、删除即关 client、列表顺序即优先级、
  片库列表与下载只认首选账号。
