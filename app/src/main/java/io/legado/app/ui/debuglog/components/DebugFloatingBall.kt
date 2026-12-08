package io.legado.app.ui.debuglog.components

import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.indication
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.systemGestureExclusion
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Info
import androidx.compose.material3.Badge
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import io.legado.app.R
import io.legado.app.constant.PreferKey
import io.legado.app.ui.debuglog.DebugBallPosition
import io.legado.app.ui.theme.AppDimens
import io.legado.app.utils.defaultSharedPreferences
import io.legado.app.utils.getPrefInt
import kotlin.math.roundToInt

@Composable
fun DebugFloatingBall(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    isVisible: Boolean = true,
    unreadCount: Int = 0,
    isInteractive: Boolean = true
) {
    if (!isVisible) return

    val interactionSource = remember { MutableInteractionSource() }
    val ballSize = AppDimens.debugBallSize
    var offset by remember { mutableStateOf(Offset.Zero) }
    var containerSize by remember { mutableStateOf(IntSize.Zero) }
    var initialized by remember { mutableStateOf(false) }
    val density = LocalDensity.current
    val context = LocalContext.current
    val preferences = remember(context) { context.defaultSharedPreferences }
    val ballSizePx = with(density) { ballSize.toPx() }
    val endMarginPx = with(density) { AppDimens.debugBallEndMargin.toPx() }
    val bottomMarginPx = with(density) { AppDimens.debugBallBottomMargin.toPx() }
    val initialInsetPx = with(density) { AppDimens.debugBallInitialInset.toPx() }
    val snapThresholdPx = with(density) { AppDimens.debugBallSnapThreshold.toPx() }

    fun savePosition(pos: Offset) {
        // 一次 apply 保存完整坐标，避免两次写入及只更新一个轴的中间状态。
        preferences.edit()
            .putInt(PreferKey.debugFloatingBallPosX, pos.x.roundToInt())
            .putInt(PreferKey.debugFloatingBallPosY, pos.y.roundToInt())
            .apply()
    }

    fun snapToEdge(position: Offset): Offset {
        val maxX = (containerSize.width - ballSizePx).coerceAtLeast(0f)
        val targetX = when {
            position.x <= snapThresholdPx -> -ballSizePx / 2f
            maxX - position.x <= snapThresholdPx -> maxX + ballSizePx / 2f
            else -> position.x
        }
        return DebugBallPosition.constrain(
            Offset(targetX, position.y), containerSize, ballSizePx
        )
    }

    fun restorePosition() {
        if (containerSize.width <= 0 || containerSize.height <= 0) return
        val maxX = (containerSize.width - ballSizePx).coerceAtLeast(0f)
        val maxY = (containerSize.height - ballSizePx).coerceAtLeast(0f)
        val position = DebugBallPosition.restore(
            context.getPrefInt(PreferKey.debugFloatingBallPosX).takeIf {
                preferences.contains(PreferKey.debugFloatingBallPosX)
            },
            context.getPrefInt(PreferKey.debugFloatingBallPosY).takeIf {
                preferences.contains(PreferKey.debugFloatingBallPosY)
            },
            Offset(
                (maxX - endMarginPx - initialInsetPx).coerceAtLeast(0f),
                (maxY - bottomMarginPx - initialInsetPx).coerceAtLeast(0f)
            )
        )
        offset = DebugBallPosition.constrain(position, containerSize, ballSizePx)
        initialized = true
    }

    // 应用内只有这一份位置；切页和面板显隐不再从持久化值回灌拖动状态。
    LaunchedEffect(containerSize, ballSizePx) {
        if (containerSize.width <= 0 || containerSize.height <= 0) return@LaunchedEffect
        if (initialized) {
            offset = DebugBallPosition.constrain(offset, containerSize, ballSizePx)
        } else {
            restorePosition()
        }
    }

    val startColor = lerp(MaterialTheme.colorScheme.primary, MaterialTheme.colorScheme.secondary, 0.28f)
    val endColor = lerp(MaterialTheme.colorScheme.secondary, MaterialTheme.colorScheme.tertiary, 0.22f)
    val ringColor = MaterialTheme.colorScheme.outline.copy(alpha = 0.28f)
    val glowColor = MaterialTheme.colorScheme.surface.copy(alpha = 0.18f)
    val gradient = remember(startColor, endColor) {
        Brush.linearGradient(colors = listOf(startColor, endColor))
    }

    Box(modifier = modifier.fillMaxSize().onSizeChanged { containerSize = it }) {
        if (initialized) {
            Box(
                modifier = Modifier
                    // 在布局阶段读取，拖拽不必重组整棵球的内容。
                    .offset {
                        val touch = DebugBallPosition.touchPosition(offset, containerSize, ballSizePx)
                        IntOffset(touch.x.roundToInt(), touch.y.roundToInt())
                    }
                    .size(ballSize)
                    // 仅球的触摸区域排除返回手势，不影响页面其他位置的边缘返回。
                    .then(if (isInteractive) Modifier.systemGestureExclusion() else Modifier)
                    .pointerInput(ballSizePx, snapThresholdPx, containerSize, isInteractive) {
                        if (!isInteractive) return@pointerInput
                        detectDragGestures(
                            onDragCancel = {
                                offset = snapToEdge(offset)
                                savePosition(offset)
                            },
                            onDragEnd = {
                                offset = snapToEdge(offset)
                                savePosition(offset)
                            },
                            onDrag = { change, dragAmount ->
                                change.consume()
                                val maxX = (containerSize.width - ballSizePx).coerceAtLeast(0f)
                                val maxY = (containerSize.height - ballSizePx).coerceAtLeast(0f)
                                offset = Offset(
                                    (offset.x + dragAmount.x).coerceIn(0f, maxX),
                                    (offset.y + dragAmount.y).coerceIn(0f, maxY)
                                )
                            }
                        )
                    }
                    .clickable(
                        enabled = isInteractive,
                        interactionSource = interactionSource,
                        indication = null,
                        onClick = onClick
                    ),
                contentAlignment = Alignment.Center
            ) {
                // 触摸层保持完整矩形，圆形裁剪与半隐藏位移只作用于视觉层。
                Box(
                    modifier = Modifier
                        .offset {
                            val touch = DebugBallPosition.touchPosition(offset, containerSize, ballSizePx)
                            IntOffset((offset.x - touch.x).roundToInt(), (offset.y - touch.y).roundToInt())
                        }
                        .size(ballSize)
                        .shadow(AppDimens.debugBallElevation, CircleShape, ambientColor = startColor, spotColor = endColor)
                        .clip(CircleShape)
                        .background(gradient)
                        .border(AppDimens.debugBallBorderWidth, ringColor, CircleShape)
                        // 点击层不裁剪；反馈跟随半隐藏的圆形外观，避免出现向内偏移的矩形灰块。
                        .indication(interactionSource, LocalIndication.current),
                    contentAlignment = Alignment.Center
                ) {
                    Surface(
                        modifier = Modifier.size(AppDimens.debugBallGlowSize),
                        shape = CircleShape,
                        color = glowColor
                    ) {}
                    Icon(
                        imageVector = Icons.Default.Info,
                        contentDescription = stringResource(R.string.debug_log),
                        tint = MaterialTheme.colorScheme.onPrimary,
                        modifier = Modifier.size(AppDimens.debugBallIconSize)
                    )
                    if (unreadCount > 0) {
                        Badge(
                            containerColor = MaterialTheme.colorScheme.error,
                            modifier = Modifier.align(Alignment.TopEnd).offset(
                                x = -AppDimens.debugBallBadgeInset,
                                y = AppDimens.debugBallBadgeInset
                            )
                        ) {
                            Text(
                                text = unreadCount.coerceAtMost(99).toString(),
                                color = MaterialTheme.colorScheme.onError,
                                style = MaterialTheme.typography.labelSmall
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun SmartDebugFloatingBall(
    currentRoute: String?,
    blackListRoutes: Set<String> = setOf("/splash", "/webview", "/reader"),
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    if (currentRoute !in blackListRoutes) {
        DebugFloatingBall(onClick = onClick, modifier = modifier)
    }
}
