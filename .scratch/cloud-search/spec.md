# 云盘目录列表：去掉「大小」排序 + 按目录名搜索

**Status:** resolved（用户选定方案 B：标题栏搜索图标；搜索语义对齐电影服务 cloud 模式）
**Origin:** 用户反馈「从列表选择」入口里的排序按大小没有意义（根目录下都是子目录，目录没有大小），并且希望在这个入口用云盘搜索接口在影片目录下搜片，行为对齐 `/Users/iamshijun/py_workspace/movies_service/movie_web` 的 cloud 模式。
**原型:** `.scratch/cloud-search/prototype/index.html`（一次性产物，不是实现代码；其中「目录内文件命中」的卡片按 cloud 模式已废弃）
**截图:** `.scratch/cloud-search/prototype/shots/`

## 范围

1. 去掉列表页排序条里的「大小」选项。只保留「时间」「名称」和升降序切换。
2. 在「从列表选择」（`MovieListScreen`）增加搜索：调用百度网盘 search 接口，范围限定在 `HlsPaths.BAIDU_MEDIA_ROOT` 内。

## 交互形态（方案 B）

- 列表态标题行右侧搜索图标（`Icons.Default.Search`），点击后整行标题换成「返回箭头 + 胶囊输入框（带清除 ×）」，列表区显示搜索前提示与结果；排序条保留。
- 返回箭头退出搜索，恢复原目录列表；清空输入回到搜索前提示态。
- 方案 A（常驻搜索框）与方案 C（独立搜索页，含范围切换与最近搜索）不实现，原型文件保留作参考。

## 搜索语义（对齐 cloud 模式，参考 `hls_yunpan/app/services/cloud_service.py` 与 `baiduyun_service.py`）

- **搜索范围**：`dir = HlsPaths.BAIDU_MEDIA_ROOT`，`recursion = 1`。只搜首选账号（与列表一致，不跨账号）。
- **接口翻页**：百度 search 参数 `method=search, key, dir, recursion, page, size=50`；逐页翻到空页、短页或连续一页无新条目为止，最多 20 页，按 path 或 fs_id 去重。
- **只保留影片目录名命中**：`isdir == 1`、父目录为 `BAIDU_MEDIA_ROOT`（根下直接子目录）、目录名包含关键词（忽略大小写），按番号去重；不匹配目录内文件名，也不匹配影片标题和演员。
- **搜索态保留排序**：和 cloud 模式一样，搜索时仍可按「时间 / 名称」排序；时间按接口返回的 `server_mtime` 排序，无时间的条目两个方向都排最后；名称按小写后比较。排序对已获取的匹配集本地重排并回到第 1 页，不重新请求。
- **本地分页**：全量匹配集缓存在 State，按 `MovieRepository.DEFAULT_PAGE_SIZE = 20` 切片；加载更多从本地匹配集取下一页。
- **防抖与提交**：输入停顿 350ms 触发搜索；回车立即触发；中文输入法拼音组合期间不触发。
- **清除 / 退出**：清空输入回到搜索前提示；返回箭头退出搜索，保留原目录列表的滚动位置与已加载页，不重新请求。
- **状态**：搜索中显示 loading；0 结果显示空态「没有找到包含「q」的目录」并提示只匹配目录名；接口失败显示错误与重试按钮；结果摘要显示匹配总数与搜索范围。
- **删除**：结果卡片与列表卡片一样支持左滑删除，跨账号删除语义不变。

## 实现后仍可跟进

- 搜索结果按时间排序时依赖 `BaiduFile.serverMtime`（新增字段，`server_mtime`）；无时间的条目排在最后。
- cloud 模式的分页 size=60，Android 列表沿用 20。
- 搜索态下拉刷新会重新执行一次搜索。
