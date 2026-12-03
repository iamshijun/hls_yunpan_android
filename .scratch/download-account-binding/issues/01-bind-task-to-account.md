# 01 — 下载任务绑定账号

**Status:** needs-triage
**Remote:** https://github.com/iamshijun/hls_yunpan_android/issues/10
**Type:** task
**Blocked by:** multi-token-playback(依赖其账号作用域 client/索引)

## 问题

多账号播放落地后,`DownloadManager` 仍固定用首选账号的 client(显式 `preferredClient`):
只存在第 2+ 个账号上的影片**能播不能下**——入队后目录解析在首选账号上失败,
任务直接进缺片 / 失败路径。

## 已知事实

- 下载不经过本地代理,直接用 `BaiduYunClient` + `resolveSegmentNames` / `resolveRemotes`
  (`DownloadManager` 私有方法)。
- 任务状态持久化在 `task.json`(元数据 + 已完成分片索引),重启扫描恢复
  (`docs/plans/hls-download.md` 决策 5 / 10)。
- 直链缓存 `linkCache` 挂在 client 实例上,账号作用域已由多账号 client 天然隔离。

## 开放问题(定下来之前不开工)

1. **绑定时机**:入队时探测一次并绑定(与播放一致的"第一个找到的账号赢")?
   还是每个分片独立解析(共享 locator 的负向标记)?绑定的语义要和播放侧对齐。
2. **绑定怎么持久化**(`task.json`):
   - 明文 token(凭证落盘,与"放行令牌绝不落盘"的既有原则冲突);
   - token 指纹(sha256 前 12 位,spec 同款 scope;token 被删后可给"凭证已移除"的
     明确失败);
   - 账号序号(列表重排后会指向错误账号,**否**——顺序是隐形优先级,不该当身份)。
3. **续传**:换 / 删了绑定账号的 token,`.part` 与 completedSegments 是否可换账号续
   (同一部片两个账号的内容若不同,字节数对不上,验收口径"byte-exact"会破)?
   最稳的答案可能是"绑定账号失效 → 任务转 FAILED 提示重新入队",但要明说。
4. **通知 / 管理页**:任务要不要展示"来自哪个账号"。

## Comments
