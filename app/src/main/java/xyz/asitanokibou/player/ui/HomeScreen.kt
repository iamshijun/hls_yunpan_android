package xyz.asitanokibou.player.ui

import android.content.Intent
import androidx.activity.compose.BackHandler
import androidx.annotation.OptIn
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.ui.AspectRatioFrameLayout
import xyz.asitanokibou.player.core.DeepLink
import xyz.asitanokibou.player.core.MovieWebUrls
import xyz.asitanokibou.player.core.NetworkGate
import xyz.asitanokibou.player.core.NetworkGateState
import xyz.asitanokibou.player.core.normalizeFanCodeInput
import xyz.asitanokibou.player.core.recentFanCodes
import xyz.asitanokibou.player.data.MovieInfo
import xyz.asitanokibou.player.data.MovieRepository
import xyz.asitanokibou.player.download.DownloadManager
import xyz.asitanokibou.player.download.DownloadStatus
import xyz.asitanokibou.player.download.DownloadTask
import xyz.asitanokibou.player.progress.PlayProgress
import xyz.asitanokibou.player.progress.PlayProgressStore
import xyz.asitanokibou.player.watchlater.WatchLaterEntry
import xyz.asitanokibou.player.watchlater.WatchLaterStore
import kotlinx.coroutines.launch

@OptIn(UnstableApi::class)
@kotlin.OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun HomeScreen(
    playback: PlaybackController?,
    hasToken: Boolean,
    initialPath: String,
    /** 设置中的「影片信息服务地址」:分享落地页与影片网页都挂在这个站点下 */
    movieApiBaseUrl: String?,
    movieRepository: MovieRepository?,
    downloadManager: DownloadManager?,
    watchLaterStore: WatchLaterStore?,
    playProgressStore: PlayProgressStore?,
    doubleTapToSeek: Boolean,
    /** 设置中的「自动播放」:关闭时进入播放页只停在封面，等用户手动点播放 */
    autoPlay: Boolean,
    /** 移动数据闸门:null 表示不装闸门(行为与旧版一致) */
    networkGate: NetworkGate?,
    /** 平板横屏:换片改用页内面板,避开 ModalBottomSheet 与横屏浮动键盘的遮挡 */
    landscapeTablet: Boolean,
    /** 播放页全屏状态:由 AppRoot 持有(分屏时全屏需整屏盖住左栏,且避免组合槽位切换丢状态) */
    isFullscreen: Boolean,
    onToggleFullscreen: () -> Unit,
    onBack: () -> Unit,
    onOpenSettings: () -> Unit,
    onOpenDownloads: () -> Unit,
    /**
     * 首选账号上删除成功后的回调(番号 + 其它账号的失败提示)。本页随即关闭、Snackbar 活不过去,
     * 而列表正是用户落地的页、也是这一项残留的地方。
     */
    onDeleted: (fanCode: String, notice: String?) -> Unit = { _, _ -> },
    /** 点击详情卡里的演员名:通过「从网页浏览影片」入口打开该演员的影片列表 */
    onOpenCastWeb: (String) -> Unit,
    onFullscreenChanged: (Boolean) -> Unit,
) {
    var fanCode by remember(initialPath) {
        mutableStateOf(normalizeFanCodeInput(initialPath).ifEmpty { null })
    }
    // 换片抽屉与 ⋮ 操作菜单的展开状态(竖屏与分屏左栏共用同一套 toolbar)
    var showFanCodeSheet by remember { mutableStateOf(false) }
    var menuExpanded by remember { mutableStateOf(false) }
    // 横屏平板的换片面板是页内面板:返回键先关面板,而不是退出播放页
    BackHandler(enabled = landscapeTablet && showFanCodeSheet) {
        showFanCodeSheet = false
    }
    // 移动数据闸门快照:是否计费 + 两级放行令牌。UI 只读这一份决定弹框/提示。
    val gateState = networkGate?.state?.collectAsState()?.value ?: remember { NetworkGateState() }
    // 深链/列表进入即自动播放(initialPath 非空);playback 异步就绪后触发,防重入。
    // 离开播放页(composable 退出组合)后状态自然重置。
    var autoPlayed by remember(initialPath) { mutableStateOf(false) }
    // 影片详情(列表/深链进入时按番号拉取);声明提前以便自动播放的 effect 闭包能引用
    var detail by remember(initialPath) { mutableStateOf<MovieInfo?>(null) }
    LaunchedEffect(playback, initialPath) {
        val p = fanCode ?: return@LaunchedEffect
        if (playback != null && p.isNotEmpty() && !autoPlayed) {
            autoPlayed = true
            // 「自动播放」关闭时不 prepare:播放器保持 IDLE,只显示封面海报,
            // 由用户从 toolbar 番号打开换片抽屉提交开始(手动播放不受该开关影响)。
            // 移动数据下未放行时同样停在封面,但不算用户已决定 —— 点播放时还会再问一次「本次继续」。
            // 若播放器里还留着另一部影片(后台播放中收到深链/换片),先清空避免旧视频继续播。
            if (!autoPlay || gateState.playbackBlocked(p)) {
                val playingId = playback.player.currentMediaItem?.mediaId
                if (playingId != null && playingId != p) playback.release()
                return@LaunchedEffect
            }
            // 播放器里已经是同一部影片(典型:点演员名去影片网页、推入设置页后返回),
            // 不重新 prepare——setMediaItem 会把进度重置到 0,回来就从头开始;
            // 此处只保留暂停态的画面与进度,由用户自己点播放。
            // 换片/已 release()(mediaId 不同或已清空)时照常自动播放。
            if (playback.player.currentMediaItem?.mediaId != p) {
                // 自动播放时把已加载的影片详情一起传入，通知 MediaStyle 才能显示封面
                val resumeMs = playProgressStore?.resumePosition(p) ?: 0L
                playback.play(p, detail, resumeMs)
            }
        }
    }

    val uiState = playback?.let { p -> p.state.collectAsState(initial = p.state.value) }
        ?: remember { mutableStateOf(PlaybackUiState()) }
    val playbackState = uiState.value
    val status = playbackState.status
    val error = playbackState.error

    // 按当前番号拉取详情;换片后也会重拉。
    // 失败静默降级为 null。注意:与开始播放解耦——此处只负责把详情写入 detail,
    // MediaItem 的初始元数据由播放入口显式传入,详情异步到达时由下方的 updateMetadata 兜底。
    LaunchedEffect(fanCode, movieRepository) {
        detail = null
        val code = fanCode
        if (code != null) {
            detail = movieRepository?.detail(code)
        }
    }

    // 详情异步就绪后回填到当前 media item:深链/列表进入时,自动播放的 effect 往往先于详情
    // HTTP 响应触发,此时 metadata 还没拿到,通知就出不了封面;换片模式下,用户也可能
    // 在详情到达前先提交了播放。这里用 replaceMediaItem 保留播放位置地把 metadata 补上。
    // 仅在 mediaId 与当前番号一致时回填(换片后旧 detail 不应污染新视频)。
    LaunchedEffect(playback, detail, fanCode) {
        val code = fanCode
        if (playback != null && code != null && detail != null &&
            playback.player.currentMediaItem?.mediaId == code
        ) {
            playback.updateMetadata(code, detail)
        }
    }

    // 播放器空闲(未 prepare)时显示封面海报
    val idleCoverUrl = detail?.cover?.takeIf { playbackState.playbackState == Player.STATE_IDLE }
    // 播放器顶部标题
    val playerTitle = fanCode?.let { code ->
        if (detail?.title.isNullOrBlank()) code else "$code ${detail?.title}"
    }

    // 删除：与列表页同一条链路（确认框 -> 网盘删除，删遍所有账号 -> 同步删影片服务端记录）
    var pendingDelete by remember { mutableStateOf(false) }
    var deleting by remember { mutableStateOf(false) }
    var deleteNotice by remember { mutableStateOf<String?>(null) }
    // 封面大图查看浮层:非空时整屏显示该 URL
    var coverViewerUrl by remember { mutableStateOf<String?>(null) }
    // 移动数据下未放行时待确认的动作(存番号而非 Bool:路径/任务变了就不该弹旧框)
    var pendingMeteredPlay by remember { mutableStateOf<String?>(null) }
    var pendingMeteredDownload by remember { mutableStateOf<String?>(null) }
    // 移动数据下未自动播放的常驻提示(不是一次性 Snackbar);autoPlay 本身关掉时不弹这个,
    // 那是用户自己选的,不是移动数据拦的。判定按当前路径的番号:放行令牌只对那部影片有效。
    val meteredPlaybackHint = gateState.playbackBlocked(fanCode) && autoPlay &&
        playbackState.playbackState == Player.STATE_IDLE
    val scope = rememberCoroutineScope()

    fun doStartPlayback(code: String) {
        val controller = playback ?: return
        scope.launch {
            val resumeMs = playProgressStore?.resumePosition(code) ?: 0L
            controller.play(code, detail, resumeMs)
        }
    }

    fun switchToFanCode(code: String) {
        fanCode = code
        detail = null
        doStartPlayback(code)
    }

    /** 换片抽屉提交:规范化 → 空则忽略 → 已加载同一番号只关抽屉 → 更新番号并播放(计费网络先过闸门) */
    fun submitFanCode(raw: String) {
        val code = normalizeFanCodeInput(raw)
        if (code.isEmpty()) return
        showFanCodeSheet = false
        // 播放器已加载同一番号且当前没被计费网络拦住:只关抽屉,不重载(避免进度清零)。
        // 尚未加载(自动播放关闭/移动数据拦截/播放服务未就绪)时继续走下面的启动或闸门流程。
        if (code == fanCode && playback?.player?.currentMediaItem?.mediaId == code &&
            !gateState.playbackBlocked(code)
        ) return
        if (playback == null) {
            fanCode = code
            detail = null
            return
        }
        // 手动播放入口:计费网络且未放行 → 先关抽屉再问「本次继续 / 取消」,确认前不算换片
        if (networkGate != null && !networkGate.canUseMeteredPlayback(code)) {
            pendingMeteredPlay = code
            return
        }
        switchToFanCode(code)
    }

    fun performDelete() {
        val code = fanCode ?: return
        val repo = movieRepository ?: return
        deleting = true
        deleteNotice = null
        scope.launch {
            try {
                // 与列表删除一致:网盘侧对每个账号都删一遍(播放才是「命中第一个就停」)
                val outcome = repo.deleteEverywhere(code)
                if (outcome.preferredDeleted) {
                    // 首选账号上已删掉,同步删影片服务端记录(失败静默,不影响结果)
                    repo.deleteRemoteInfo(code)
                    // 删除即从稍后再看/观看进度里清掉,避免僵尸条目(失败静默)
                    watchLaterStore?.let { runCatching { it.remove(code) } }
                    playProgressStore?.let { runCatching { it.remove(code) } }
                    // 其它账号的失败提示 + 列表里的残留条目带回列表页:本页接下来就关了
                    onDeleted(code, outcome.notice)
                } else {
                    deleteNotice = outcome.notice
                }
                deleting = false
                // 首选账号上已不存在,停留无意义;没删掉则留在本页看错误提示
                if (outcome.preferredDeleted) onBack()
            } catch (e: Exception) {
                deleting = false
                deleteNotice = "删除失败：" + (e.message ?: e::class.java.simpleName)
            }
        }
    }

    // 详情可删除标识:有番号、仓库可用且有 token 时才展示删除入口
    val deleteEnabled = fanCode != null && movieRepository != null && hasToken

    // 下载:任务状态来自 DownloadManager;入队后拉起前台服务
    val downloadTasks by (downloadManager?.tasks?.collectAsState()
        ?: remember { mutableStateOf(emptyList<DownloadTask>()) })
    val downloadTask = fanCode?.let { code -> downloadTasks.firstOrNull { it.fanCode == code } }
    var downloadError by remember { mutableStateOf<String?>(null) }

    fun doEnqueueDownload(code: String, manager: DownloadManager) {
        scope.launch {
            val rejected = manager.enqueue(code)
            if (rejected != null) {
                downloadError = rejected
            } else {
                downloadError = null
            }
        }
    }

    fun enqueueDownload() {
        val code = fanCode ?: return
        val manager = downloadManager ?: return
        if (!hasToken) {
            downloadError = "请先在「设置」中填写 access_token"
            return
        }
        // 入队入口:计费网络且未放行 → 先问「本次继续 / 取消」
        if (networkGate != null && !networkGate.canUseMeteredDownload(code)) {
            pendingMeteredDownload = code
            return
        }
        doEnqueueDownload(code, manager)
    }

    LaunchedEffect(isFullscreen) {
        onFullscreenChanged(isFullscreen)
    }

    // 删除/下载等页内错误提示统一走 Snackbar(菜单里没有放错误文案的地方)
    val snackbarHostState = remember { SnackbarHostState() }
    LaunchedEffect(deleteNotice) {
        deleteNotice?.let {
            snackbarHostState.showSnackbar(it)
            deleteNotice = null
        }
    }
    LaunchedEffect(downloadError) {
        downloadError?.let {
            snackbarHostState.showSnackbar("下载失败：$it")
            downloadError = null
        }
    }

    // 播放中切到计费网络:服务侧已经暂停,这里只负责告诉用户一声。
    // key 用 metered 而不是 playbackBlocked —— 开关本身也影响后者,但改开关不该弹这句话。
    var meteredSeen by remember { mutableStateOf(gateState.metered) }
    LaunchedEffect(gateState.metered) {
        if (gateState.metered && !meteredSeen && gateState.playbackBlocked(fanCode) &&
            playbackState.playbackState != Player.STATE_IDLE
        ) {
            snackbarHostState.showSnackbar("已切到移动数据,播放已暂停")
        }
        meteredSeen = gateState.metered
    }

    // 稍后再看:状态来自 WatchLaterStore(重启保留);菜单项 toggle 加/删,Snackbar 反馈
    val watchLaterEntries by (watchLaterStore?.entriesFlow?.collectAsState(initial = emptyList())
        ?: remember { mutableStateOf(emptyList<WatchLaterEntry>()) })
    val watchLaterAdded = fanCode != null && watchLaterEntries.any { it.fanCode == fanCode }
    val watchLaterEnabled = fanCode != null && watchLaterStore != null
    fun toggleWatchLater() {
        val code = fanCode ?: return
        val store = watchLaterStore ?: return
        scope.launch {
            if (watchLaterAdded) {
                store.remove(code)
                snackbarHostState.showSnackbar("已从稍后再看移除")
            } else {
                store.add(code)
                snackbarHostState.showSnackbar("已加入稍后再看")
            }
        }
    }

    // 下载菜单项文字:无任务→「下载」;有任务→按状态显示(不带百分比)
    val downloadMenuLabel = when (downloadTask?.status) {
        null -> "下载"
        DownloadStatus.QUEUED -> "排队中…"
        DownloadStatus.RUNNING -> "下载中"
        DownloadStatus.PAUSED -> if (downloadTask.pausedByGate) "已暂停(移动数据)" else "已暂停"
        DownloadStatus.FAILED -> "下载失败"
        DownloadStatus.MISSING_SEGMENT -> "缺片待处理"
        DownloadStatus.COMPLETED -> "已下载"
    }
    // 菜单项启用与下载入口一致:有番号、播放服务已连接才允许入队
    val downloadEnabled = fanCode != null && playback != null

    // 分享:优先分享 https 播放页(movie_web 的 play.html,任何聊天工具都能点开,页面在
    // Android 上会自动调起 hlspan:// 深链,调不起时降级网页播放);未配置影片信息服务地址时,
    // 回退到原始 hlspan:// 深链(只能在这部手机上点)。两种链接都只带番号,不带 token/网盘路径
    // —— 对方需要在自己网盘里拥有同名影片目录才能播。
    val context = LocalContext.current
    val shareEnabled = fanCode != null
    fun sharePlayLink() {
        val code = fanCode ?: return
        val link = MovieWebUrls.play(movieApiBaseUrl, code) ?: DeepLink.link(code)
        val title = detail?.title?.takeIf { it.isNotBlank() }
        val text = if (title == null) "$code\n$link" else "$code $title\n$link"
        val send = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_SUBJECT, title ?: code)
            putExtra(Intent.EXTRA_TEXT, text)
        }
        try {
            context.startActivity(Intent.createChooser(send, "分享影片链接"))
        } catch (e: Exception) {
            scope.launch {
                snackbarHostState.showSnackbar("分享失败：${e.message ?: e::class.java.simpleName}")
            }
        }
    }

    // 最近观看:直接取观看进度(已按更新时间倒序),取前 6 个
    val progressEntries by (playProgressStore?.entriesFlow?.collectAsState(initial = emptyList())
        ?: remember { mutableStateOf(emptyList<PlayProgress>()) })
    val recentCodes = remember(progressEntries) { recentFanCodes(progressEntries) }

    // 组合退出(推入设置页等)时暂停保留续播;离开播放页的 stop+clear 由 AppRoot 的 release() 负责。
    // 放行令牌**不在这里清**:播放页的组合会被锁屏/切后台等无关事件重建,而播放会话还活在
    // 服务里 —— 令牌跟着播放会话走,换片/播放结束时由 PlaybackService.onMediaItemTransition 撤销。
    DisposableEffect(playback) {
        onDispose {
            playback?.pause()
        }
    }

    Box(modifier = Modifier.fillMaxSize()) {
        if (isFullscreen) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(Color.Black),
                contentAlignment = Alignment.Center,
            ) {
                HlsPlayerView(
                    controller = playback?.player,
                    onToggleFullscreen = onToggleFullscreen,
                    modifier = Modifier.fillMaxSize(),
                    resizeMode = AspectRatioFrameLayout.RESIZE_MODE_FIT,
                    idleCoverUrl = idleCoverUrl,
                    title = playerTitle,
                    isFullscreen = isFullscreen,
                    doubleTapToSeek = doubleTapToSeek,
                )
                // 全屏分支没有 Scaffold,切网提示要自己挂一个宿主才能看见
                SnackbarHost(
                    hostState = snackbarHostState,
                    modifier = Modifier.align(Alignment.BottomCenter),
                )
            }
        } else {
            Scaffold(
                modifier = Modifier.fillMaxSize(),
                snackbarHost = { SnackbarHost(snackbarHostState) },
            ) { innerPadding ->
                BoxWithConstraints(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(innerPadding),
                ) {
                    val isWide = maxWidth > maxHeight

                    if (isWide) {
                        Row(
                            modifier = Modifier
                                .fillMaxSize()
                                .padding(16.dp),
                            horizontalArrangement = Arrangement.spacedBy(16.dp),
                        ) {
                            Column(
                                modifier = Modifier
                                    .weight(1f)
                                    .fillMaxHeight(),
                            ) {
                                PlayerToolbar(
                                    fanCode = fanCode,
                                    onBack = onBack,
                                    onFanCodeClick = { showFanCodeSheet = true },
                                    onMoreClick = { menuExpanded = true },
                                )
                                DetailsAndStatus(
                                    modifier = Modifier
                                        .weight(1f)
                                        .fillMaxWidth()
                                        .verticalScroll(rememberScrollState())
                                        .padding(top = 12.dp),
                                    detail = detail,
                                    onOpenCover = { coverViewerUrl = it },
                                    onCastClick = onOpenCastWeb,
                                    hasToken = hasToken,
                                    playback = playback,
                                    meteredPlaybackHint = meteredPlaybackHint,
                                    status = status,
                                    error = error,
                                )
                            }
                            Box(
                                modifier = Modifier
                                    .weight(1.4f)
                                    .fillMaxHeight(),
                                contentAlignment = Alignment.Center,
                            ) {
                                HlsPlayerView(
                                    controller = playback?.player,
                                    onToggleFullscreen = onToggleFullscreen,
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .aspectRatio(16f / 9f),
                                    resizeMode = AspectRatioFrameLayout.RESIZE_MODE_FIT,
                                    idleCoverUrl = idleCoverUrl,
                                    title = playerTitle,
                                    doubleTapToSeek = doubleTapToSeek,
                                )
                            }
                        }
                    } else {
                        // 竖屏布局:toolbar 和播放器固定在上方,详情卡与状态提示在下方可滚动。
                        // 播放器必须放在滚动容器之外:PlayerView 是 AndroidView,走 Compose interop,
                        // interop 只在 PointerEventPass.Final 把 ACTION_MOVE 转给 Android View;
                        // 一旦外层 verticalScroll 在 Main pass 消费了竖滑,PointerInteropFilter
                        // 会直接向 Android View 发 ACTION_CANCEL,GesturePlayerView 收不到 MOVE,
                        // 亮度/音量手势就几乎触发不了(横滑 seek 不受影响,因为页面不横滚)。
                        // 播放器横向贴住屏幕左右,外层 Column 不加整体水平内边距。
                        Column(modifier = Modifier.fillMaxSize()) {
                            PlayerToolbar(
                                fanCode = fanCode,
                                onBack = onBack,
                                onFanCodeClick = { showFanCodeSheet = true },
                                onMoreClick = { menuExpanded = true },
                            )
                            HlsPlayerView(
                                controller = playback?.player,
                                onToggleFullscreen = onToggleFullscreen,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .aspectRatio(16f / 9f),
                                resizeMode = AspectRatioFrameLayout.RESIZE_MODE_FIT,
                                idleCoverUrl = idleCoverUrl,
                                title = playerTitle,
                                doubleTapToSeek = doubleTapToSeek,
                            )
                            DetailsAndStatus(
                                modifier = Modifier
                                    // fill = false:内容不足时按内容高度收缩;内容溢出时占满剩余空间并在内部滚动
                                    .weight(1f, fill = false)
                                    .fillMaxWidth()
                                    .verticalScroll(rememberScrollState())
                                    .padding(12.dp),
                                detail = detail,
                                onOpenCover = { coverViewerUrl = it },
                                onCastClick = onOpenCastWeb,
                                hasToken = hasToken,
                                playback = playback,
                                meteredPlaybackHint = meteredPlaybackHint,
                                status = status,
                                error = error,
                            )
                        }
                    }
                }
            }
        }
        // 横屏平板:换片面板叠在页面上方(播放器保持组合),底部抽屉仅在非横屏平板使用
        if (!isFullscreen && landscapeTablet && showFanCodeSheet) {
            FanCodePanel(
                currentFanCode = fanCode,
                recentFanCodes = recentCodes,
                onDismiss = { showFanCodeSheet = false },
                onSubmit = { submitFanCode(it) },
            )
        }
    }

    // ⋮ 操作抽屉:稍后再看 / 下载 / 分享 / 删除 / 设置(竖屏与分屏左栏共用)
    if (menuExpanded) {
        ModalBottomSheet(onDismissRequest = { menuExpanded = false }) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(bottom = 16.dp),
            ) {
                TextButton(
                    onClick = {
                        menuExpanded = false
                        toggleWatchLater()
                    },
                    enabled = watchLaterEnabled,
                    modifier = Modifier.fillMaxWidth(),
                ) { Text(if (watchLaterAdded) "取消稍后再看" else "稍后再看") }
                TextButton(
                    onClick = {
                        menuExpanded = false
                        // 无任务 → 入队;有任务 → 跳下载管理页看进度/状态
                        if (downloadTask == null) enqueueDownload() else onOpenDownloads()
                    },
                    enabled = downloadEnabled,
                    modifier = Modifier.fillMaxWidth(),
                ) { Text(downloadMenuLabel) }
                TextButton(
                    onClick = {
                        menuExpanded = false
                        sharePlayLink()
                    },
                    enabled = shareEnabled,
                    modifier = Modifier.fillMaxWidth(),
                ) { Text("分享") }
                if (deleteEnabled) {
                    TextButton(
                        onClick = {
                            menuExpanded = false
                            pendingDelete = true
                        },
                        enabled = !deleting,
                        modifier = Modifier.fillMaxWidth(),
                    ) { Text("删除", color = MaterialTheme.colorScheme.error) }
                }
                TextButton(
                    onClick = {
                        menuExpanded = false
                        onOpenSettings()
                    },
                    modifier = Modifier.fillMaxWidth(),
                ) { Text("设置") }
            }
        }
    }

    // 换片底部抽屉(横屏平板改用 FanCodePanel)
    if (showFanCodeSheet && !landscapeTablet) {
        FanCodeSheet(
            currentFanCode = fanCode,
            recentFanCodes = recentCodes,
            onDismiss = { showFanCodeSheet = false },
            onSubmit = { submitFanCode(it) },
        )
    }

    // 删除确认框:与列表页共用同一组件
    val deletingCode = fanCode
    if (pendingDelete && deletingCode != null) {
        DeleteConfirmDialog(
            fanCode = deletingCode,
            onConfirm = {
                pendingDelete = false
                performDelete()
            },
            onDismiss = { pendingDelete = false },
        )
    }

    // 封面大图查看浮层:独立窗口铺满整屏
    CoverViewerDialog(url = coverViewerUrl, onDismiss = { coverViewerUrl = null })

    // 移动数据闸门:三个发起入口(播放/入队/恢复)共用同一份弹框语义
    pendingMeteredPlay?.let { code ->
        MeteredNetworkDialog(
            action = "播放",
            onContinue = {
                pendingMeteredPlay = null
                networkGate?.allowPlaybackForSession(code)
                switchToFanCode(code)
            },
            onDismiss = { pendingMeteredPlay = null },
        )
    }
    pendingMeteredDownload?.let { code ->
        MeteredNetworkDialog(
            action = "下载",
            onContinue = {
                pendingMeteredDownload = null
                networkGate?.allowDownload(code)
                downloadManager?.let { doEnqueueDownload(code, it) }
            },
            onDismiss = { pendingMeteredDownload = null },
        )
    }
}

@Composable
private fun DetailsAndStatus(
    modifier: Modifier = Modifier,
    detail: MovieInfo?,
    onOpenCover: (String) -> Unit,
    onCastClick: (String) -> Unit,
    hasToken: Boolean,
    playback: PlaybackController?,
    meteredPlaybackHint: Boolean,
    status: String?,
    error: String?,
) {
    Column(
        modifier = modifier,
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        detail?.let {
            MovieDetailCard(
                detail = it,
                onCoverClick = { (it.cover ?: it.thumbnail)?.let(onOpenCover) },
                onCastClick = onCastClick,
            )
        }
        StatusHints(
            hasToken = hasToken,
            playback = playback,
            meteredPlaybackHint = meteredPlaybackHint,
            status = status,
            error = error,
        )
    }
}

@Composable
private fun StatusHints(
    hasToken: Boolean,
    playback: PlaybackController?,
    /** 计费网络下未自动播放:常驻提示,说明不是播不了,是要先问一句 */
    meteredPlaybackHint: Boolean,
    status: String?,
    error: String?,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier,
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        if (!hasToken) {
            Text(
                "请先在「设置」中填写百度网盘 access_token",
                color = MaterialTheme.colorScheme.error,
            )
        }
        if (playback == null) {
            Text("正在连接播放服务...", color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        if (meteredPlaybackHint) {
            Text("当前为移动数据，未自动播放", color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        status?.let {
            Text("状态：$it", color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        error?.let {
            Text("播放错误：$it", color = MaterialTheme.colorScheme.error)
        }
    }
}
