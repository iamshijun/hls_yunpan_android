package xyz.asitanokibou.player.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/** 播放页顶部 toolbar:左返回,正中当前番号(点击换片),右 ⋮ 操作菜单。 */
@Composable
internal fun PlayerToolbar(
    fanCode: String?,
    onBack: () -> Unit,
    onFanCodeClick: () -> Unit,
    onMoreClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    // 三栏布局:先量两侧按钮的实际宽度,番号在整条 toolbar 正中,宽度不超过两侧之外的空间。
    Layout(
        modifier = modifier
            .fillMaxWidth()
            .heightIn(min = 56.dp),
        content = {
            TextButton(onClick = onBack) { Text("← 返回") }
            IconButton(onClick = onMoreClick) {
                Icon(Icons.Default.MoreVert, contentDescription = "更多操作")
            }
            Row(
                modifier = Modifier
                    .clip(RoundedCornerShape(50))
                    .clickable(onClick = onFanCodeClick)
                    .padding(start = 12.dp, end = 6.dp, top = 8.dp, bottom = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = fanCode ?: "选择番号",
                    style = MaterialTheme.typography.titleLarge.copy(
                        fontFamily = FontFamily.Monospace,
                        fontWeight = FontWeight.Bold,
                        fontSize = 20.sp,
                    ),
                    color = if (fanCode == null) {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    } else {
                        MaterialTheme.colorScheme.onSurface
                    },
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false),
                )
                Icon(
                    imageVector = Icons.Default.ArrowDropDown,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(20.dp),
                )
            }
        },
    ) { measurables, constraints ->
        val loose = constraints.copy(minWidth = 0, minHeight = 0)
        val back = measurables[0].measure(loose)
        val more = measurables[1].measure(loose)
        val side = maxOf(back.width, more.width)
        val center = measurables[2].measure(
            loose.copy(maxWidth = (constraints.maxWidth - side * 2).coerceAtLeast(0)),
        )
        val height = maxOf(constraints.minHeight, back.height, more.height, center.height)
        layout(constraints.maxWidth, height) {
            back.place(0, (height - back.height) / 2)
            center.place((constraints.maxWidth - center.width) / 2, (height - center.height) / 2)
            more.place(constraints.maxWidth - more.width, (height - more.height) / 2)
        }
    }
}
