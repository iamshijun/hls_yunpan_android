package xyz.asitanokibou.player.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import xyz.asitanokibou.player.config.AppConfig

/** 页面内的账号草稿:顺序即优先级,index 0 = 首选账号 */
private data class AccountDraft(val id: Long, val token: String)

/** 账号编辑弹框状态;replaceId == null 表示新增,非空表示替换该账号 */
private data class AccountEditor(val replaceId: Long?, val text: String)

/** token 很长,列表里只露头尾(能分辨是哪一个即可),原文在编辑弹框里看 */
private fun maskToken(token: String): String =
    if (token.length <= 12) token else token.take(6) + "••••••" + token.takeLast(4)

@Composable
internal fun SettingsScreen(
    initialAccounts: List<String>,
    initialMovieApiBaseUrl: String,
    initialBackgroundPlayback: Boolean,
    initialDoubleTapToSeek: Boolean,
    initialAutoPlay: Boolean,
    initialAllowPlaybackOnMetered: Boolean,
    initialAllowDownloadOnMetered: Boolean,
    initialSkipAllMissingSegments: Boolean,
    progressCount: Int,
    onClearProgress: () -> Unit,
    onClearCaches: () -> Unit,
    onSave: (
        tokens: List<String>,
        movieApiBaseUrl: String,
        backgroundPlayback: Boolean,
        doubleTapToSeek: Boolean,
        autoPlay: Boolean,
        allowPlaybackOnMetered: Boolean,
        allowDownloadOnMetered: Boolean,
        skipAllMissingSegments: Boolean,
    ) -> Unit,
    onBack: () -> Unit,
) {
    var accounts by remember {
        mutableStateOf(initialAccounts.mapIndexed { index, token -> AccountDraft(index.toLong(), token) })
    }
    var nextAccountId by remember { mutableStateOf(initialAccounts.size.toLong()) }
    var accountEditor by remember { mutableStateOf<AccountEditor?>(null) }
    var movieApiBaseUrl by remember { mutableStateOf(initialMovieApiBaseUrl) }
    var backgroundPlayback by remember { mutableStateOf(initialBackgroundPlayback) }
    var doubleTapToSeek by remember { mutableStateOf(initialDoubleTapToSeek) }
    var autoPlay by remember { mutableStateOf(initialAutoPlay) }
    var allowPlaybackOnMetered by remember { mutableStateOf(initialAllowPlaybackOnMetered) }
    var allowDownloadOnMetered by remember { mutableStateOf(initialAllowDownloadOnMetered) }
    var skipAllMissingSegments by remember { mutableStateOf(initialSkipAllMissingSegments) }
    var confirmClearCaches by remember { mutableStateOf(false) }
    val snackbarHostState = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()

    accountEditor?.let { editor ->
        // 弹框确认:替换 → 就地展开,新增 → 追加到队尾(尾部 = 探测优先级最低)
        AccountEditorDialog(
            editor = editor,
            accounts = accounts,
            onTextChange = { accountEditor = editor.copy(text = it) },
            onConfirm = { tokens ->
                val replaceId = editor.replaceId
                accounts = if (replaceId == null) {
                    accounts + tokens.map { AccountDraft(nextAccountId++, it) }
                } else {
                    accounts.flatMap { account ->
                        if (account.id != replaceId) {
                            listOf(account)
                        } else {
                            tokens.map { AccountDraft(nextAccountId++, it) }
                        }
                    }
                }
                accountEditor = null
            },
            onDismiss = { accountEditor = null },
        )
    }

    if (confirmClearCaches) {
        AlertDialog(
            onDismissRequest = { confirmClearCaches = false },
            title = { Text("清除缓存") },
            text = {
                Text(
                    buildString {
                        append("将立即清除当前内存中的缓存信息：")
                        append("\n• 已缓存的 fsid 信息(下次请求按需重新拉取网盘目录)")
                        if (progressCount > 0) {
                            append("\n• 本机保存的 $progressCount 部影片的观看进度")
                        }
                        append("\n\n稍后再看、下载任务与设置不受影响。")
                    },
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        confirmClearCaches = false
                        onClearCaches()
                        scope.launch { snackbarHostState.showSnackbar("缓存已清除") }
                    },
                ) { Text("清除") }
            },
            dismissButton = {
                TextButton(onClick = { confirmClearCaches = false }) { Text("取消") }
            },
        )
    }

    Scaffold(
        modifier = Modifier.fillMaxSize(),
        snackbarHost = { SnackbarHost(snackbarHostState) },
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .padding(innerPadding)
                .verticalScroll(rememberScrollState())
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Text("设置", style = MaterialTheme.typography.titleLarge)

            AccountPoolSection(
                accounts = accounts,
                onAdd = { accountEditor = AccountEditor(replaceId = null, text = "") },
                onEdit = { account -> accountEditor = AccountEditor(account.id, account.token) },
                onMove = { index, delta ->
                    val target = index + delta
                    if (target in accounts.indices) {
                        accounts = accounts.toMutableList().apply { add(target, removeAt(index)) }
                    }
                },
                onDelete = { account -> accounts = accounts.filterNot { it.id == account.id } },
            )

            OutlinedTextField(
                value = movieApiBaseUrl,
                onValueChange = { movieApiBaseUrl = it },
                label = { Text("影片信息服务地址") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f)) {
                    Text("后台播放", style = MaterialTheme.typography.bodyLarge)
                    Text(
                        "关闭后，离开应用(按 Home 键/锁屏/切后台)将暂停播放；从最近任务划掉应用时停止播放。",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Switch(
                    checked = backgroundPlayback,
                    onCheckedChange = { backgroundPlayback = it },
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f)) {
                    Text("双击快进/后退", style = MaterialTheme.typography.bodyLarge)
                    Text(
                        "开启后，双击播放器左/右半屏为快退/快进 10 秒；关闭时双击为播放/暂停。",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Switch(
                    checked = doubleTapToSeek,
                    onCheckedChange = { doubleTapToSeek = it },
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f)) {
                    Text("自动播放", style = MaterialTheme.typography.bodyLarge)
                    Text(
                        "开启后，从列表点播或通过 hlspan:// 链接进入播放页时立即开始播放；" +
                            "关闭后停在封面，需手动点击播放。",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Switch(
                    checked = autoPlay,
                    onCheckedChange = { autoPlay = it },
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f)) {
                    Text("移动数据下允许播放", style = MaterialTheme.typography.bodyLarge)
                    Text(
                        "关闭时，移动数据(含计费 WiFi、热点共享、漫游)下不会开始播放；" +
                            "正在播放的会暂停，回到 WiFi 后自动续播。",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Switch(
                    checked = allowPlaybackOnMetered,
                    onCheckedChange = { allowPlaybackOnMetered = it },
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f)) {
                    Text("移动数据下允许下载", style = MaterialTheme.typography.bodyLarge)
                    Text(
                        "关闭时，移动数据(含计费 WiFi、热点共享、漫游)下不会开始下载；" +
                            "进行中的任务会暂停，回到 WiFi 后自动继续。",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Switch(
                    checked = allowDownloadOnMetered,
                    onCheckedChange = { allowDownloadOnMetered = it },
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f)) {
                    Text("跳过所有缺失分片", style = MaterialTheme.typography.bodyLarge)
                    Text(
                        "开启后，下载遇到网盘上不存在的分片会自动跳过并继续，任务不会停下来询问；" +
                            "缺失的分片会让播放画面不连续，且不会自愈（想补片请用巡检脚本）。" +
                            "关闭时遇到缺失分片会停下，由你选择「跳过分片」或「重试」。",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Switch(
                    checked = skipAllMissingSegments,
                    onCheckedChange = { skipAllMissingSegments = it },
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f)) {
                    Text("播放记录", style = MaterialTheme.typography.bodyLarge)
                    Text(
                        if (progressCount > 0) {
                            "本机保存了 $progressCount 部影片的观看进度，再次播放会自动从上次位置继续。"
                        } else {
                            "暂无播放记录。"
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                TextButton(onClick = onClearProgress, enabled = progressCount > 0) {
                    Text("清除")
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f)) {
                    Text("清除缓存", style = MaterialTheme.typography.bodyLarge)
                    Text(
                        "立即清空内存中的缓存信息(fsid 缓存与播放进度)，下次请求会按需重新拉取；" +
                            "不会删除稍后再看、下载任务与设置。",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                TextButton(onClick = { confirmClearCaches = true }) { Text("清除缓存") }
            }

            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Button(
                    onClick = {
                        onSave(
                            accounts.map { it.token },
                            movieApiBaseUrl.trim(),
                            backgroundPlayback,
                            doubleTapToSeek,
                            autoPlay,
                            allowPlaybackOnMetered,
                            allowDownloadOnMetered,
                            skipAllMissingSegments,
                        )
                    },
                ) { Text("保存") }
                TextButton(onClick = onBack) { Text("返回") }
            }

            Text(
                "提示：修改缓存开关需重启播放服务生效；access_token 列表、影片信息服务地址、后台播放、双击快进/后退、自动播放、两个移动数据开关与「跳过所有缺失分片」修改后立即生效(改账号列表会关闭被删账号的客户端)。留空服务地址则列表不显示影片详情。",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

/**
 * 账号池:一个卡片装全部账号,行内只露头尾 token 与序号(序号即探测优先级)。
 * 点行 = 改这个账号(最常见操作);上移/下移/删除收进行尾菜单。
 */
@Composable
private fun AccountPoolSection(
    accounts: List<AccountDraft>,
    onAdd: () -> Unit,
    onEdit: (AccountDraft) -> Unit,
    onMove: (index: Int, delta: Int) -> Unit,
    onDelete: (AccountDraft) -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(
                if (accounts.isEmpty()) "账号池" else "账号池 · ${accounts.size} 个",
                style = MaterialTheme.typography.titleMedium,
            )
            Text(
                "第 1 个是首选账号，顺序即探测优先级：播放按顺序探测，第一个找得到这部片的账号生效；" +
                    "片库列表与下载固定用首选账号；删除会把每个账号上的这一部都删掉。",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }

        Card(
            shape = RoundedCornerShape(8.dp),
            colors = CardDefaults.cardColors(
                containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.4f),
            ),
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        ) {
            Column(modifier = Modifier.fillMaxWidth()) {
                if (accounts.isEmpty()) {
                    Text(
                        "还没有账号。没有 access_token 时片库为空、无法播放与下载。",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 12.dp),
                    )
                }
                accounts.forEachIndexed { index, account ->
                    if (index > 0) HorizontalDivider()
                    AccountRow(
                        position = index,
                        account = account,
                        canMoveUp = index > 0,
                        canMoveDown = index < accounts.lastIndex,
                        onEdit = { onEdit(account) },
                        onMoveUp = { onMove(index, -1) },
                        onMoveDown = { onMove(index, 1) },
                        onDelete = { onDelete(account) },
                    )
                }
                HorizontalDivider()
                TextButton(
                    onClick = onAdd,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(Icons.Default.Add, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(8.dp))
                        Text(if (accounts.isEmpty()) "添加账号" else "再添加一个账号")
                    }
                }
            }
        }
    }
}

@Composable
private fun AccountRow(
    position: Int,
    account: AccountDraft,
    canMoveUp: Boolean,
    canMoveDown: Boolean,
    onEdit: () -> Unit,
    onMoveUp: () -> Unit,
    onMoveDown: () -> Unit,
    onDelete: () -> Unit,
) {
    var menuOpen by remember { mutableStateOf(false) }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onEdit)
            .padding(start = 12.dp, top = 6.dp, bottom = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            modifier = Modifier
                .size(24.dp)
                .clip(CircleShape)
                .background(
                    if (position == 0) {
                        MaterialTheme.colorScheme.primaryContainer
                    } else {
                        MaterialTheme.colorScheme.surfaceVariant
                    },
                ),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                "${position + 1}",
                style = MaterialTheme.typography.labelMedium,
                color = if (position == 0) {
                    MaterialTheme.colorScheme.onPrimaryContainer
                } else {
                    MaterialTheme.colorScheme.onSurfaceVariant
                },
            )
        }
        Text(
            maskToken(account.token),
            style = MaterialTheme.typography.bodyMedium,
            fontFamily = FontFamily.Monospace,
            maxLines = 1,
            modifier = Modifier
                .weight(1f)
                .padding(horizontal = 12.dp),
        )
        if (position == 0) {
            Text(
                "首选",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onPrimaryContainer,
                modifier = Modifier
                    .clip(RoundedCornerShape(4.dp))
                    .background(MaterialTheme.colorScheme.primaryContainer)
                    .padding(horizontal = 6.dp, vertical = 2.dp),
            )
        }
        Box {
            IconButton(onClick = { menuOpen = true }) {
                Icon(Icons.Default.MoreVert, contentDescription = "账号操作")
            }
            DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                DropdownMenuItem(
                    text = { Text("编辑") },
                    onClick = { menuOpen = false; onEdit() },
                )
                DropdownMenuItem(
                    text = { Text("上移") },
                    enabled = canMoveUp,
                    onClick = { menuOpen = false; onMoveUp() },
                )
                DropdownMenuItem(
                    text = { Text("下移") },
                    enabled = canMoveDown,
                    onClick = { menuOpen = false; onMoveDown() },
                )
                DropdownMenuItem(
                    text = { Text("删除", color = MaterialTheme.colorScheme.error) },
                    onClick = { menuOpen = false; onDelete() },
                )
            }
        }
    }
}

/**
 * 账号输入弹框。粘贴是主要入口,所以一次粘贴多个(换行/逗号分隔)就地展开成多个账号;
 * 与已有账号重复时直接报错而不是静默去重 —— 用户得知道少存了一个。
 */
@Composable
private fun AccountEditorDialog(
    editor: AccountEditor,
    accounts: List<AccountDraft>,
    onTextChange: (String) -> Unit,
    onConfirm: (tokens: List<String>) -> Unit,
    onDismiss: () -> Unit,
) {
    val incoming = AppConfig.parseTokens(editor.text)
    val duplicated = incoming.filter { token ->
        accounts.any { it.id != editor.replaceId && it.token == token }
    }
    val isEdit = editor.replaceId != null

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (isEdit) "编辑账号" else "添加账号") },
        text = {
            OutlinedTextField(
                value = editor.text,
                onValueChange = onTextChange,
                label = { Text("access_token") },
                textStyle = MaterialTheme.typography.bodyMedium.copy(fontFamily = FontFamily.Monospace),
                minLines = 2,
                maxLines = 5,
                isError = duplicated.isNotEmpty(),
                supportingText = {
                    Text(
                        when {
                            duplicated.size == 1 -> "这个账号已经在列表里了。"
                            duplicated.size > 1 -> "其中 ${duplicated.size} 个账号已经在列表里了。"
                            isEdit -> "改这里会覆盖当前账号的 token；粘贴多个会就地展开成多个账号。"
                            else -> "可一次粘贴多个账号，换行或逗号分隔。"
                        },
                    )
                },
                modifier = Modifier.fillMaxWidth(),
            )
        },
        confirmButton = {
            TextButton(
                onClick = { onConfirm(incoming) },
                enabled = incoming.isNotEmpty() && duplicated.isEmpty(),
            ) { Text(if (isEdit) "保存" else "添加") }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("取消") }
        },
    )
}