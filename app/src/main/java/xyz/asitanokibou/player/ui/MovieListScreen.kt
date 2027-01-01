package xyz.asitanokibou.player.ui

import androidx.compose.animation.core.tween
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.AnchoredDraggableState
import androidx.compose.foundation.gestures.DraggableAnchors
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.anchoredDraggable
import androidx.compose.foundation.gestures.animateTo
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Clear
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.pulltorefresh.PullToRefreshContainer
import androidx.compose.material3.pulltorefresh.rememberPullToRefreshState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import kotlin.math.roundToInt
import kotlinx.coroutines.flow.drop
import xyz.asitanokibou.player.core.HlsPaths

private const val SORT_TIME = "time"
private const val SORT_NAME = "name"

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun MovieListScreen(
    hasToken: Boolean,
    state: MovieListState,
    onBack: () -> Unit,
    onPick: (relativePath: String) -> Unit,
    /** 分屏模式(平板横屏作为左栏):隐藏顶部返回按钮,退出播放由右栏/系统返回承担 */
    splitMode: Boolean = false,
) {
    val listState = rememberLazyListState()
    // 搜索结果用独立滚动状态,退出搜索时目录列表的滚动位置不被影响
    val searchListState = rememberLazyListState()
    val pullState = rememberPullToRefreshState()
    val snackbarHostState = remember { SnackbarHostState() }
    // 待确认删除的条目（确认框用）
    var pendingDelete by remember { mutableStateOf<MovieListItem?>(null) }
    // 滑动露出模式下当前展开删除按钮的条目 key（番号），互斥展开
    var revealedKey by remember { mutableStateOf<String?>(null) }

    // 搜索输入框：TextFieldValue 跟踪 IME composition，组合（拼音）期间不触发搜索
    var searchInput by remember { mutableStateOf(TextFieldValue("")) }
    val searchFocus = remember { FocusRequester() }
    val keyboard = LocalSoftwareKeyboardController.current

    // 进入搜索自动聚焦并弹键盘，退出时收起键盘；模式切换时收起已展开的删除按钮
    LaunchedEffect(state.searchMode) {
        revealedKey = null
        if (state.searchMode) {
            searchInput = TextFieldValue("")
            searchFocus.requestFocus()
            keyboard?.show()
        } else {
            keyboard?.hide()
        }
    }

    // 删除提示：跨账号汇总（可能只是「部分账号失败」），列表是否变动由状态层决定
    LaunchedEffect(state.deleteNotice) {
        state.deleteNotice?.let {
            snackbarHostState.showSnackbar(it)
            state.clearDeleteNotice()
        }
    }

    // 首次进入与列表态切换排序时拉列表；搜索态改排序只重排已有结果，不重拉
    LaunchedEffect(hasToken, state.sortOrder, state.sortDesc) {
        if (hasToken && !state.searchMode) {
            state.loadFirstPage()
        }
    }

    LaunchedEffect(state.sortOrder, state.sortDesc) {
        if (state.searchMode) searchListState.scrollToItem(0) else listState.scrollToItem(0)
    }

    // 查询词变化（防抖提交后）:新结果从顶部看起
    LaunchedEffect(state.searchQuery) {
        if (state.searchMode) searchListState.scrollToItem(0)
    }

    if (pullState.isRefreshing) {
        LaunchedEffect(true) {
            state.refresh(onComplete = { pullState.endRefresh() })
        }
    }

    val activeListState = if (state.searchMode) searchListState else listState
    val shouldLoadMore by remember(state.searchMode) {
        derivedStateOf {
            if (state.searchMode) {
                if (state.searching || state.searchError != null ||
                    state.loadingMore || !state.canLoadMore
                ) return@derivedStateOf false
            } else if (state.loading || state.loadingMore || !state.hasMore) {
                return@derivedStateOf false
            }
            val info = activeListState.layoutInfo
            val total = info.totalItemsCount
            if (total == 0) return@derivedStateOf true
            val lastVisible = info.visibleItemsInfo.lastOrNull()?.index ?: -1
            lastVisible >= total - 3
        }
    }

    LaunchedEffect(shouldLoadMore) {
        if (shouldLoadMore) {
            state.loadMore()
        }
    }

    Scaffold(
        modifier = Modifier.fillMaxSize(),
        snackbarHost = { SnackbarHost(snackbarHostState) },
    ) { innerPadding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .nestedScroll(pullState.nestedScrollConnection),
        ) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(horizontal = 16.dp, vertical = 12.dp),
            ) {
                if (state.searchMode) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        IconButton(onClick = { state.exitSearch() }) {
                            Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "退出搜索")
                        }
                        Spacer(Modifier.width(4.dp))
                        SearchField(
                            value = searchInput,
                            onValueChange = { v ->
                                searchInput = v
                                // IME 组合（拼音）期间不搜；组合结束提交后才交给状态层
                                if (v.composition == null) state.updateSearchQuery(v.text)
                            },
                            onClear = {
                                searchInput = TextFieldValue("")
                                state.updateSearchQuery("")
                                searchFocus.requestFocus()
                            },
                            onSubmit = {
                                // 回车时以输入框当前文本为准（IME 组合未提交时 state 里的 query 可能还是旧的）
                                state.updateSearchQuery(searchInput.text)
                                state.searchNow()
                            },
                            modifier = Modifier
                                .weight(1f)
                                .focusRequester(searchFocus),
                        )
                    }
                } else {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        if (!splitMode) {
                            TextButton(onClick = onBack) { Text("← 返回") }
                            Spacer(Modifier.width(8.dp))
                        }
                        Text("视频目录列表", style = MaterialTheme.typography.titleLarge)
                        Spacer(Modifier.weight(1f))
                        IconButton(onClick = { state.enterSearch() }) {
                            Icon(Icons.Default.Search, contentDescription = "搜索")
                        }
                    }
                }
                SortBar(
                    order = state.sortOrder,
                    desc = state.sortDesc,
                    onOrderChange = { state.changeSort(it) },
                    onToggleDesc = { state.toggleSortDirection() },
                )
                Spacer(Modifier.height(8.dp))

                when {
                    !hasToken -> Text(
                        "请先在「设置」中填写百度网盘 access_token",
                        color = MaterialTheme.colorScheme.error,
                    )

                    state.searchMode -> SearchContent(
                        state = state,
                        listState = searchListState,
                        revealedKey = revealedKey,
                        onRevealChanged = { revealedKey = it },
                        onDeleteClick = { item ->
                            revealedKey = null
                            pendingDelete = item
                        },
                        onPick = onPick,
                    )

                    state.loading -> Box(
                        modifier = Modifier.fillMaxSize(),
                        contentAlignment = Alignment.Center,
                    ) {
                        CircularProgressIndicator()
                    }

                    state.error != null -> Text(
                        "加载失败：${state.error}",
                        color = MaterialTheme.colorScheme.error,
                    )

                    else -> LazyColumn(
                        state = listState,
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        items(state.items, key = { it.key }) { item ->
                            SwipeRevealDeleteBox(
                                item = item,
                                deleting = state.deleting == item.key,
                                expanded = revealedKey == item.key,
                                onRevealChanged = { open ->
                                    revealedKey = if (open) item.key else null
                                },
                                onDeleteClick = {
                                    revealedKey = null
                                    pendingDelete = item
                                },
                                onClick = { onPick(HlsPaths.toRelativePath(item.dir.path)) },
                            )
                        }
                        when {
                            state.loadingMore -> item {
                                Box(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(16.dp),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    CircularProgressIndicator()
                                }
                            }
                            state.loadMoreError != null -> item {
                                TextButton(
                                    onClick = { state.loadMore() },
                                    modifier = Modifier.fillMaxWidth(),
                                ) {
                                    Text(
                                        "加载失败：${state.loadMoreError}，点击重试",
                                        color = MaterialTheme.colorScheme.error,
                                    )
                                }
                            }
                            !state.hasMore && state.items.isEmpty() -> item {
                                Box(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(24.dp),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    Text(
                                        "${HlsPaths.BAIDU_MEDIA_ROOT} 下没有找到任何目录",
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                            }
                            !state.hasMore -> item {
                                Box(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(16.dp),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    Text(
                                        "已经到底了",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                            }
                        }
                    }
                }
            }
            PullToRefreshContainer(
                state = pullState,
                modifier = Modifier.align(Alignment.TopCenter),
            )
        }
    }

    // 删除确认框：确认后调网盘接口，取消则什么都不做
    pendingDelete?.let { item ->
        DeleteConfirmDialog(
            fanCode = item.fanCode,
            onConfirm = {
                pendingDelete = null
                state.delete(item)
            },
            onDismiss = { pendingDelete = null },
        )
    }
}

/**
 * 搜索态内容区：未输入提示 / 搜索中 / 失败重试 / 结果列表（含摘要与本地分页页脚）。
 * 结果卡片与目录列表共用 [SwipeRevealDeleteBox]，左滑删除与点击播放语义一致。
 */
@Composable
private fun SearchContent(
    state: MovieListState,
    listState: LazyListState,
    revealedKey: String?,
    onRevealChanged: (String?) -> Unit,
    onDeleteClick: (MovieListItem) -> Unit,
    onPick: (String) -> Unit,
) {
    val q = state.searchQuery.trim()
    when {
        q.isEmpty() -> Box(
            modifier = Modifier.fillMaxSize(),
            contentAlignment = Alignment.Center,
        ) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Text(
                    "输入目录名或番号开始搜索",
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(Modifier.height(4.dp))
                Text(
                    "搜索范围 ${HlsPaths.BAIDU_MEDIA_ROOT}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }

        state.searching -> Box(
            modifier = Modifier.fillMaxSize(),
            contentAlignment = Alignment.Center,
        ) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                CircularProgressIndicator()
                Spacer(Modifier.height(12.dp))
                Text(
                    "正在搜索…",
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }

        state.searchError != null -> Column(
            modifier = Modifier.fillMaxWidth(),
        ) {
            Text(
                "加载失败：${state.searchError}",
                color = MaterialTheme.colorScheme.error,
            )
            TextButton(onClick = { state.retrySearch() }) { Text("重试") }
        }

        else -> LazyColumn(
            state = listState,
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            item {
                Text(
                    "找到 ${state.searchTotal} 部影片 · 在 ${HlsPaths.BAIDU_MEDIA_ROOT} 内搜索「$q」",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            if (state.searchItems.isEmpty()) {
                item {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 24.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        Text(
                            "没有找到包含「$q」的目录",
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Spacer(Modifier.height(4.dp))
                        Text(
                            "搜索只匹配影片目录名（番号），不搜影片标题和演员",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
            items(state.searchItems, key = { it.key }) { item ->
                SwipeRevealDeleteBox(
                    item = item,
                    deleting = state.deleting == item.key,
                    expanded = revealedKey == item.key,
                    onRevealChanged = { open ->
                        onRevealChanged(if (open) item.key else null)
                    },
                    onDeleteClick = { onDeleteClick(item) },
                    onClick = { onPick(item.fanCode) },
                )
            }
            if (state.searchItems.isNotEmpty()) {
                when {
                    state.loadingMore -> item {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(16.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            CircularProgressIndicator()
                        }
                    }
                    state.loadMoreError != null -> item {
                        TextButton(
                            onClick = { state.loadMore() },
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Text(
                                "加载失败：${state.loadMoreError}，点击重试",
                                color = MaterialTheme.colorScheme.error,
                            )
                        }
                    }
                    !state.canLoadMore -> item {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(16.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(
                                "已经到底了",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
            }
        }
    }
}

/** 搜索输入框：圆角胶囊（前置放大镜 + 有文字时显示清除按钮），占满标题行剩余宽度 */
@Composable
private fun SearchField(
    value: TextFieldValue,
    onValueChange: (TextFieldValue) -> Unit,
    onClear: () -> Unit,
    onSubmit: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val shape = RoundedCornerShape(24.dp)
    BasicTextField(
        value = value,
        onValueChange = onValueChange,
        singleLine = true,
        textStyle = MaterialTheme.typography.bodyLarge.copy(
            color = MaterialTheme.colorScheme.onSurface,
        ),
        cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
        keyboardActions = KeyboardActions(onSearch = { onSubmit() }),
        modifier = modifier,
        decorationBox = { innerTextField ->
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(44.dp)
                    .background(MaterialTheme.colorScheme.surfaceContainerHigh, shape),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Spacer(Modifier.width(14.dp))
                Icon(
                    Icons.Default.Search,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(20.dp),
                )
                Spacer(Modifier.width(6.dp))
                Box(modifier = Modifier.weight(1f)) {
                    if (value.text.isEmpty()) {
                        Text(
                            "输入目录名或番号，如 SSIS",
                            style = MaterialTheme.typography.bodyLarge,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    innerTextField()
                }
                if (value.text.isNotEmpty()) {
                    IconButton(
                        onClick = onClear,
                        modifier = Modifier.size(36.dp),
                    ) {
                        Icon(
                            Icons.Default.Clear,
                            contentDescription = "清除",
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(20.dp),
                        )
                    }
                } else {
                    Spacer(Modifier.width(12.dp))
                }
            }
        },
    )
}

private enum class RevealAnchor { Closed, Open }

/**
 * 左滑露出删除按钮（anchoredDraggable，两个锚点：收起 / 露出 88dp）。
 * 左滑露出右侧红色「删除」按钮，点击按钮才请求确认；互斥展开（开一个自动收起其他）。
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun SwipeRevealDeleteBox(
    item: MovieListItem,
    deleting: Boolean,
    expanded: Boolean,
    onRevealChanged: (Boolean) -> Unit,
    onDeleteClick: () -> Unit,
    onClick: () -> Unit,
) {
    val density = LocalDensity.current
    val actionWidth = 88.dp
    val actionWidthPx = with(density) { actionWidth.toPx() }
    val anchors = remember(actionWidthPx) {
        DraggableAnchors {
            RevealAnchor.Closed at 0f
            RevealAnchor.Open at -actionWidthPx
        }
    }
    val dragState = remember(item.key, actionWidthPx) {
        AnchoredDraggableState(
            initialValue = if (expanded) RevealAnchor.Open else RevealAnchor.Closed,
            anchors = anchors,
            positionalThreshold = { it * 0.5f },
            velocityThreshold = { with(density) { 300.dp.toPx() } },
            animationSpec = tween(220),
        )
    }
    // 外部展开状态变化（互斥/收起）时同步手势状态
    LaunchedEffect(expanded, item.key) {
        val target = if (expanded) RevealAnchor.Open else RevealAnchor.Closed
        if (dragState.currentValue != target) dragState.animateTo(target)
    }
    // 手势结束后把展开状态同步出去（互斥展开用）
    LaunchedEffect(dragState) {
        snapshotFlow { dragState.currentValue }
            .drop(1)
            .collect { value -> onRevealChanged(value == RevealAnchor.Open) }
    }

    Box(modifier = Modifier.fillMaxWidth()) {
        // 背景层：右侧删除按钮（条目左移后露出）
        Box(
            modifier = Modifier
                .matchParentSize()
                .clip(RoundedCornerShape(8.dp))
                .background(MaterialTheme.colorScheme.error),
            contentAlignment = Alignment.CenterEnd,
        ) {
            TextButton(
                onClick = { if (!deleting) onDeleteClick() },
                modifier = Modifier
                    .width(actionWidth)
                    .fillMaxHeight(),
            ) {
                if (deleting) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(20.dp),
                        color = MaterialTheme.colorScheme.onError,
                        strokeWidth = 2.dp,
                    )
                } else {
                    Text("删除", color = MaterialTheme.colorScheme.onError)
                }
            }
        }
        // 前景层：条目本体，随手势平移
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .offset { IntOffset(dragState.requireOffset().roundToInt(), 0) }
                .anchoredDraggable(dragState, Orientation.Horizontal),
        ) {
            DirectoryItem(item = item, deleting = deleting, onClick = onClick)
        }
    }
}

/** 删除确认框：确认后调网盘接口（删遍所有账号），取消则什么都不做（列表页/播放页共用） */
@Composable
internal fun DeleteConfirmDialog(
    fanCode: String,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("删除") },
        text = { Text("确定删除「$fanCode」吗？账号池里每个账号上的这一部都会被删除。") },
        confirmButton = {
            TextButton(onClick = onConfirm) {
                Text("删除", color = MaterialTheme.colorScheme.error)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("取消") }
        },
    )
}

@Composable
private fun DirectoryItem(
    item: MovieListItem,
    deleting: Boolean,
    onClick: () -> Unit,
) {
    val fanCode = item.fanCode
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(enabled = !deleting, onClick = onClick),
        shape = RoundedCornerShape(8.dp),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    item.info?.title?.takeIf { it.isNotBlank() } ?: fanCode,
                    style = MaterialTheme.typography.titleMedium,
                )
                val casts = item.info?.casts?.joinToString(", ")
                val subtitle = when {
                    item.info != null && !casts.isNullOrBlank() -> "$fanCode · $casts"
                    item.info != null -> fanCode
                    else -> null
                }
                if (subtitle != null) {
                    Text(
                        subtitle,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            if (deleting) {
                CircularProgressIndicator(
                    modifier = Modifier.size(20.dp),
                    strokeWidth = 2.dp,
                )
            } else {
                Text("播放", color = MaterialTheme.colorScheme.primary)
            }
        }
    }
}

@Composable
private fun SortBar(
    order: String,
    desc: Boolean,
    onOrderChange: (String) -> Unit,
    onToggleDesc: () -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        FilterChip(
            selected = order == SORT_TIME,
            onClick = { onOrderChange(SORT_TIME) },
            label = { Text("时间") },
        )
        FilterChip(
            selected = order == SORT_NAME,
            onClick = { onOrderChange(SORT_NAME) },
            label = { Text("名称") },
        )
        Spacer(Modifier.weight(1f))
        TextButton(onClick = onToggleDesc) {
            Text(if (desc) "↓ 降序" else "↑ 升序")
        }
    }
}
