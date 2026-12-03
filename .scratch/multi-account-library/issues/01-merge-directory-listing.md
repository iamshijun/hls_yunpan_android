# 01 — 片库列表跨账号合并

**Status:** needs-triage
**Remote:** https://github.com/iamshijun/hls_yunpan_android/issues/9
**Type:** task
**Blocked by:** multi-token-playback(依赖其 `MediaLocator` 接缝)

## 问题

多账号播放落地后,只存在第 2+ 个账号上的影片**能播**(深链 / 手输番号 → 代理层探测),
但片库列表(`MovieRepository.directories()` → 首选账号列根目录)根本看不到它们。
列表页对账号池是盲的。

## 已知事实

- `MovieListState` 分页消费 `repository.directories(page, limit, order, desc)`
  (百度 list API 的 start/limit/order 直接映射)。
- `MediaLocator.locate(path)` 已提供"在 N 个账号里找这个目录"的搜索形状
  (multi-token-playback spec 决策 7 的期权价值即指此)。

## 开放问题(定下来之前不开工)

1. **分页语义**:多账号合并列表的 `page 2` 是什么?合并后全序的第 21 条?
   还是各账号独立分页再拼?顺序字段(时间/名称)跨账号可比吗?
2. **去重**:同一番号在多个账号都有时显示哪个?谁提供封面 / 详情?
   (详情来自 movie_api 服务,与账号无关——显示层或许无需感知账号。)
3. **成本**:每次刷新要对每个账号列一遍根目录。要不要把"目录清单"做账号维度的
   缓存(与 fsid 缓存同 TTL)?
4. **UI**:列表要不要标注"来自哪个账号"?若要,文案词汇进 GLOSSARY。

## Comments
