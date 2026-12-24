package xyz.asitanokibou.player.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import xyz.asitanokibou.player.core.normalizeFanCodeInput

/** 换片表单:大输入框(带粘贴)、播放按钮、最近观看两列网格。抽屉与横屏面板共用。 */
@Composable
private fun FanCodeForm(
    initialText: String,
    recentFanCodes: List<String>,
    onSubmit: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    var input by remember {
        mutableStateOf(TextFieldValue(initialText, selection = TextRange(0, initialText.length)))
    }
    val focusRequester = remember { FocusRequester() }
    val keyboard = LocalSoftwareKeyboardController.current
    val clipboard = LocalClipboardManager.current
    val normalized = normalizeFanCodeInput(input.text)

    LaunchedEffect(Unit) {
        focusRequester.requestFocus()
        keyboard?.show()
    }

    fun submit(code: String) {
        val normalizedCode = normalizeFanCodeInput(code)
        if (normalizedCode.isEmpty()) return
        keyboard?.hide()
        onSubmit(normalizedCode)
    }

    Column(
        modifier = modifier,
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        TextField(
            value = input,
            onValueChange = { input = it },
            singleLine = true,
            placeholder = { Text("输入番号，如 ABC-123") },
            textStyle = MaterialTheme.typography.titleLarge.copy(
                fontFamily = FontFamily.Monospace,
                fontWeight = FontWeight.Bold,
                fontSize = 18.sp,
            ),
            trailingIcon = {
                TextButton(
                    onClick = {
                        val pasted = runCatching { clipboard.getText()?.text }
                            .getOrNull()
                            ?.let(::normalizeFanCodeInput)
                        if (!pasted.isNullOrEmpty()) {
                            input = TextFieldValue(pasted, selection = TextRange(pasted.length))
                            focusRequester.requestFocus()
                            keyboard?.show()
                        }
                    },
                    contentPadding = PaddingValues(horizontal = 12.dp),
                ) { Text("粘贴", style = MaterialTheme.typography.labelMedium) }
            },
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
            keyboardActions = KeyboardActions(onDone = { submit(normalized) }),
            shape = RoundedCornerShape(16.dp),
            colors = TextFieldDefaults.colors(
                focusedContainerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                unfocusedContainerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                disabledContainerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                focusedIndicatorColor = Color.Transparent,
                unfocusedIndicatorColor = Color.Transparent,
                disabledIndicatorColor = Color.Transparent,
            ),
            modifier = Modifier
                .fillMaxWidth()
                .focusRequester(focusRequester),
        )
        Button(
            onClick = { submit(normalized) },
            enabled = normalized.isNotEmpty(),
            shape = RoundedCornerShape(50),
            modifier = Modifier
                .fillMaxWidth()
                .height(48.dp),
        ) { Text("播放") }

        if (recentFanCodes.isNotEmpty()) {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    "最近观看",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                recentFanCodes.chunked(2).forEach { rowCodes ->
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        rowCodes.forEach { code ->
                            Surface(
                                color = MaterialTheme.colorScheme.surfaceContainer,
                                shape = RoundedCornerShape(12.dp),
                                modifier = Modifier
                                    .weight(1f)
                                    .height(52.dp),
                            ) {
                                Box(
                                    modifier = Modifier
                                        .fillMaxSize()
                                        .clickable { submit(code) },
                                    contentAlignment = Alignment.Center,
                                ) {
                                    Text(
                                        text = code,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        style = MaterialTheme.typography.bodyLarge.copy(
                                            fontFamily = FontFamily.Monospace,
                                            fontWeight = FontWeight.SemiBold,
                                            fontSize = 15.sp,
                                        ),
                                        modifier = Modifier.padding(horizontal = 8.dp),
                                    )
                                }
                            }
                        }
                        if (rowCodes.size == 1) Spacer(Modifier.weight(1f))
                    }
                }
            }
        }
    }
}

/** 换片底部抽屉:大输入框(带粘贴)、播放按钮、最近观看两列网格。 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun FanCodeSheet(
    currentFanCode: String?,
    recentFanCodes: List<String>,
    onDismiss: () -> Unit,
    onSubmit: (String) -> Unit,
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    // 抽屉随软键盘上移:底部让出 IME(或导航栏,取较大者)
    val sheetInsets = WindowInsets.systemBars.only(WindowInsetsSides.Vertical).union(WindowInsets.ime)

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        windowInsets = sheetInsets,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 8.dp)
                .padding(bottom = 16.dp),
        ) {
            Text(
                "换片",
                style = MaterialTheme.typography.titleMedium,
                modifier = Modifier.padding(bottom = 12.dp),
            )
            FanCodeForm(
                initialText = currentFanCode.orEmpty(),
                recentFanCodes = recentFanCodes,
                onSubmit = onSubmit,
            )
        }
    }
}

/**
 * 平板横屏的换片面板:同一份表单作为页面主体显示,随 IME 收缩并滚动。
 * ModalBottomSheet 在横屏 + 浮动键盘下不随 IME 上移,横屏平板改用本面板。
 */
@Composable
internal fun FanCodePanel(
    currentFanCode: String?,
    recentFanCodes: List<String>,
    onDismiss: () -> Unit,
    onSubmit: (String) -> Unit,
) {
    val keyboard = LocalSoftwareKeyboardController.current
    val insets = WindowInsets.systemBars.only(WindowInsetsSides.Vertical).union(WindowInsets.ime)
    Surface(
        color = MaterialTheme.colorScheme.surface,
        modifier = Modifier.fillMaxSize(),
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .windowInsetsPadding(insets)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 24.dp, vertical = 8.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                TextButton(
                    onClick = {
                        keyboard?.hide()
                        onDismiss()
                    },
                ) { Text("← 返回") }
                Text("换片", style = MaterialTheme.typography.titleMedium)
            }
            FanCodeForm(
                initialText = currentFanCode.orEmpty(),
                recentFanCodes = recentFanCodes,
                onSubmit = onSubmit,
                modifier = Modifier
                    .widthIn(max = 640.dp)
                    .fillMaxWidth()
                    .align(Alignment.CenterHorizontally)
                    .padding(top = 12.dp),
            )
        }
    }
}
