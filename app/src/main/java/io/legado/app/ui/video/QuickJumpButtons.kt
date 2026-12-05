package io.legado.app.ui.video

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.KeyboardArrowLeft
import androidx.compose.material.icons.filled.KeyboardArrowRight
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.text.style.TextOverflow
import io.legado.app.R

/** 单行图标与文字压缩视觉高度，触控区域仍保留至少 48dp。 */
private val QuickJumpBarHeight = 48.dp

/**
 * 快捷跳转按钮组件
 * 显示四个图标按钮：快退a分钟、快退b分钟、快进b分钟、快进a分钟
 */
@Composable
fun QuickJumpButtons(
    enabled: Boolean,
    minutesA: Int,
    minutesB: Int,
    onBackA: () -> Unit,
    onBackB: () -> Unit,
    onForwardB: () -> Unit,
    onForwardA: () -> Unit
) {
    if (!enabled) return

    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = QuickJumpBarHeight),
        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 4.dp),
            horizontalArrangement = Arrangement.SpaceEvenly,
            verticalAlignment = Alignment.CenterVertically
        ) {
            // 快退a分钟（大步后退）- 使用两个左箭头叠加
            QuickJumpButton(
                icon = { DoubleArrowLeft() },
                label = stringResource(R.string.video_quick_jump_minutes, -minutesA),
                contentDescription = stringResource(R.string.quick_jump_back_a, minutesA),
                onClick = onBackA,
                modifier = Modifier.weight(1f),
            )

            // 快退b分钟（小步后退）
            QuickJumpButton(
                icon = { Icon(Icons.Default.KeyboardArrowLeft, contentDescription = null) },
                label = stringResource(R.string.video_quick_jump_minutes, -minutesB),
                contentDescription = stringResource(R.string.quick_jump_back_b, minutesB),
                onClick = onBackB,
                modifier = Modifier.weight(1f),
            )

            // 快进b分钟（小步前进）
            QuickJumpButton(
                icon = { Icon(Icons.Default.KeyboardArrowRight, contentDescription = null) },
                label = stringResource(R.string.video_quick_jump_minutes, minutesB),
                contentDescription = stringResource(R.string.quick_jump_forward_b, minutesB),
                onClick = onForwardB,
                modifier = Modifier.weight(1f),
            )

            // 快进a分钟（大步前进）- 使用两个右箭头叠加
            QuickJumpButton(
                icon = { DoubleArrowRight() },
                label = stringResource(R.string.video_quick_jump_minutes, minutesA),
                contentDescription = stringResource(R.string.quick_jump_forward_a, minutesA),
                onClick = onForwardA,
                modifier = Modifier.weight(1f),
            )
        }
    }
}

@Composable
private fun QuickJumpButton(
    icon: @Composable () -> Unit,
    label: String,
    contentDescription: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    // 每格平分可用宽度，大字号时允许组件增高，不能缩小触控区。
    Row(
        modifier = modifier
            .heightIn(min = QuickJumpBarHeight)
            .clip(RoundedCornerShape(8.dp))
            .clickable(onClick = onClick)
            .semantics(mergeDescendants = true) {
                this.contentDescription = contentDescription
            }
            .padding(horizontal = 10.dp),
        horizontalArrangement = Arrangement.spacedBy(2.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        icon()
        Text(
            text = label,
            style = MaterialTheme.typography.labelMedium,
            overflow = TextOverflow.Ellipsis,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1
        )
    }
}

/**
 * 双左箭头图标 - 用于大步后退
 */
@Composable
private fun DoubleArrowLeft() {
    Box(contentAlignment = Alignment.Center) {
        Icon(
            imageVector = Icons.Default.KeyboardArrowLeft,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.primary
        )
        Icon(
            imageVector = Icons.Default.KeyboardArrowLeft,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.primary,
            modifier = Modifier.offset(x = (-4).dp)
        )
    }
}

/**
 * 双右箭头图标 - 用于大步前进
 */
@Composable
private fun DoubleArrowRight() {
    Box(contentAlignment = Alignment.Center) {
        Icon(
            imageVector = Icons.Default.KeyboardArrowRight,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.primary
        )
        Icon(
            imageVector = Icons.Default.KeyboardArrowRight,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.primary,
            modifier = Modifier.offset(x = 4.dp)
        )
    }
}
