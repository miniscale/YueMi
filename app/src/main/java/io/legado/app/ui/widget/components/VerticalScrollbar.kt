package io.legado.app.ui.widget.components

import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.SpringSpec
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.ScrollableState
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.drag
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.lazy.staggeredgrid.LazyStaggeredGridState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.KeyboardArrowUp
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import io.legado.app.help.config.AppConfig
import io.legado.app.ui.theme.AppDimens
import io.legado.app.utils.ColorUtils
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

/**
 * 停止滚动后拖柄淡出的等待时长。
 *
 * 这是参考分支 NG_main 目录抽屉滚动块的显隐节奏（业务节奏，不属于动画时长档位），
 * 不是可以随手调小的过渡值：太大显得滚动条赖着不走，太小会在惯性滚动间隙闪断。
 */
private const val ScrollbarHideDelayMillis = 1_000L

// ==================== LazyListState ====================

/**
 * 通用的可拖拽垂直滚动条。
 *
 * 外观与显隐节奏对齐参考分支 NG_main 阅读页目录抽屉的快速滚动块（FLOATING_HANDLE 变体）：
 * 无常驻轨道，只有一块圆角浮动拖柄、内含上下箭头；内容不可滚动时完全不显示，
 * 滚动中或拖拽中显示、停止 [ScrollbarHideDelayMillis] 后淡出，淡出后不再拦截触摸。
 * 尺寸见 [AppDimens] 的 scrollbar* 令牌，颜色取自 [MaterialTheme]。
 *
 * 用法：将滚动条和内容放在同一个 Box 中，滚动条对齐右侧。
 *
 * ```
 * Box(Modifier.fillMaxSize()) {
 *     val state = rememberLazyListState()
 *     LazyColumn(state = state, modifier = Modifier.fillMaxSize()) { ... }
 *     VerticalScrollbar(state = state, modifier = Modifier.align(Alignment.CenterEnd))
 * }
 * ```
 *
 * 另有 [LazyGridState] 与 [ScrollState] 两个重载，行为一致。
 *
 * @param state 被控制内容的滚动状态，拖拽按比例反过来驱动它
 * @param modifier 施加在拖拽感应区上的修饰符，调用点通常只做 `align(Alignment.CenterEnd)`
 * @param bottomInset 轨道底部内缩。主界面 Tab 页的底栏是浮在内容之上的，
 *   传底栏高度（`MainActivity.mainContentBottomPadding()` 下发的 px 换算成 dp）可让拖柄行程止于底栏之上；
 *   弹窗、独立 Activity 内容不被底栏遮挡，保持默认 0
 */
@Composable
fun VerticalScrollbar(
    state: LazyListState,
    modifier: Modifier = Modifier,
    bottomInset: Dp = 0.dp
) {
    LazyScrollbar(
        state = state,
        totalItemsCount = { state.layoutInfo.totalItemsCount },
        scrollToItem = { index, offset -> state.scrollToItem(index, offset) },
        itemScrollInfo = { index ->
            state.layoutInfo.visibleItemsInfo.firstOrNull { it.index == index }?.let {
                Triple(-it.offset, 0, (it.size - 1).coerceAtLeast(0))
            }
        },
        modifier = modifier,
        bottomInset = bottomInset,
        scrollToBoundary = { end ->
            val lastIndex = state.layoutInfo.totalItemsCount - 1
            if (lastIndex >= 0) {
                state.scrollToItem(if (end) lastIndex else 0)
                if (end) {
                    val info = state.layoutInfo
                    val remaining = (info.visibleItemsInfo.maxOfOrNull { it.size } ?: 0) +
                        info.afterContentPadding
                    state.scrollBy(remaining.toFloat())
                }
            }
        }
    )
}

// ==================== LazyGridState ====================

@Composable
fun VerticalScrollbar(
    state: LazyGridState,
    modifier: Modifier = Modifier,
    bottomInset: Dp = 0.dp
) {
    LazyScrollbar(
        state = state,
        totalItemsCount = { state.layoutInfo.totalItemsCount },
        scrollToItem = { index, offset -> state.scrollToItem(index, offset) },
        itemScrollInfo = { index ->
            state.layoutInfo.visibleItemsInfo.firstOrNull { it.index == index }?.let {
                Triple(-it.offset.y, 0, (it.size.height - 1).coerceAtLeast(0))
            }
        },
        modifier = modifier,
        bottomInset = bottomInset,
        scrollToBoundary = { end ->
            val lastIndex = state.layoutInfo.totalItemsCount - 1
            if (lastIndex >= 0) {
                state.scrollToItem(if (end) lastIndex else 0)
                if (end) {
                    val info = state.layoutInfo
                    val remaining = (info.visibleItemsInfo.maxOfOrNull { it.size.height } ?: 0) +
                        info.afterContentPadding
                    state.scrollBy(remaining.toFloat())
                }
            }
        }
    )
}

// ==================== LazyStaggeredGridState ====================

/** 瀑布流使用布局自身的滚动指标，避免将独立堆叠的列误当成等高行。 */
@Composable
fun VerticalScrollbar(
    state: LazyStaggeredGridState,
    modifier: Modifier = Modifier,
    bottomInset: Dp = 0.dp
) {
    LazyScrollbar(
        state = state,
        totalItemsCount = { state.layoutInfo.totalItemsCount },
        scrollToItem = { index, offset -> state.scrollToItem(index, offset) },
        itemScrollInfo = { index ->
            val visible = state.layoutInfo.visibleItemsInfo
            visible.firstOrNull { it.index == index }?.let { item ->
                val offset = -item.offset.y
                // 只在所有可见列的已测量覆盖区内大跳，不能沿巨卡旁的短项列逐项测量。
                val minOffset = (visible.maxOf { it.offset.y } - item.offset.y)
                    .coerceAtMost(offset)
                val maxOffset = (visible.minOf { it.offset.y + it.size.height } - item.offset.y - 1)
                    .coerceAtLeast(offset)
                Triple(offset, minOffset, maxOffset)
            }
        },
        modifier = modifier,
        bottomInset = bottomInset,
        scrollToBoundary = { end ->
            val lastIndex = state.layoutInfo.totalItemsCount - 1
            if (lastIndex >= 0) {
                state.scrollToItem(if (end) lastIndex else 0)
                if (end) {
                    val info = state.layoutInfo
                    val remaining = (info.visibleItemsInfo.maxOfOrNull { it.size.height } ?: 0) +
                        info.afterContentPadding
                    state.scrollBy(remaining.toFloat())
                }
            }
        }
    )
}

/**
 * 布局指标包含内容间距和前后 padding；按像素差驱动，保留高卡片内的滚动位置。
 * 未测量项的总高仍是框架估算，因此两端单独定位，不能依赖估算值判断是否已经到底。
 */
@Composable
private fun LazyScrollbar(
    state: ScrollableState,
    totalItemsCount: () -> Int,
    scrollToItem: suspend (Int, Int) -> Unit,
    itemScrollInfo: (Int) -> Triple<Int, Int, Int>?,
    modifier: Modifier,
    bottomInset: Dp,
    scrollToBoundary: suspend (Boolean) -> Unit
) {
    val scrollFraction by remember(state) {
        derivedStateOf {
            val indicator = state.scrollIndicatorState
            val maxScroll = indicator?.let { it.contentSize - it.viewportSize } ?: 0
            when {
                !state.canScrollBackward -> 0f
                !state.canScrollForward -> 1f
                indicator == null || maxScroll <= 0 -> 0f
                else -> (indicator.scrollOffset.toFloat() / maxScroll).coerceIn(0f, 1f)
            }
        }
    }
    val scope = rememberCoroutineScope()
    var scrollJob by remember(state) { mutableStateOf<Job?>(null) }
    ScrollbarHandle(
        scrollFraction = scrollFraction,
        canScroll = state.canScrollForward || state.canScrollBackward,
        isScrollInProgress = state.isScrollInProgress,
        onScrollFractionChange = { fraction ->
            scrollJob?.cancel()
            scrollJob = scope.launch {
                when {
                    fraction <= 0f -> scrollToBoundary(false)
                    fraction >= 1f -> scrollToBoundary(true)
                    else -> scrollLazyToFraction(
                        state, fraction, totalItemsCount, scrollToItem, itemScrollInfo
                    )
                }
            }
        },
        modifier = modifier,
        bottomInset = bottomInset
    )
}

/** 大跨距先跳项，再最多微调一屏，避免 lazy 布局为一次快滚逐项测量整个列表。 */
private suspend fun scrollLazyToFraction(
    state: ScrollableState,
    fraction: Float,
    totalItemsCount: () -> Int,
    scrollToItem: suspend (Int, Int) -> Unit,
    // 返回当前项内偏移和已测量范围允许的最小、最大绝对偏移；null 表示目标项不可见。
    itemScrollInfo: (Int) -> Triple<Int, Int, Int>?
) {
    val count = totalItemsCount()
    if (count <= 0) return
    var indicator = state.scrollIndicatorState ?: return
    var maxScroll = (indicator.contentSize - indicator.viewportSize).coerceAtLeast(0)
    if (count == 1) {
        // 唯一项的高度已经测得；项内跳转不会经过任何中间项。
        scrollToItem(0, (fraction * maxScroll).roundToInt())
        return
    }
    if (maxScroll == 0) {
        // 混合 span 等布局可能低估总高，但不应因此让可滚动内容完全无法拖动。
        scrollToItem((fraction * (count - 1)).roundToInt(), 0)
        return
    }
    var delta = fraction * maxScroll - indicator.scrollOffset
    var limit = indicator.viewportSize.coerceAtLeast(1).toFloat()
    if (delta < -limit || delta > limit) {
        val index = (fraction * maxScroll / indicator.contentSize * count)
            .toInt().coerceIn(0, count - 1)
        var item = itemScrollInfo(index)
        // 已可见的高项不能每次归零，否则连续拖动始终只能停在第一屏。
        if (item == null) {
            scrollToItem(index, 0)
            item = itemScrollInfo(index)
        }
        indicator = state.scrollIndicatorState ?: return
        maxScroll = (indicator.contentSize - indicator.viewportSize).coerceAtLeast(0)
        if (maxScroll == 0) return
        delta = fraction * maxScroll - indicator.scrollOffset
        if (item != null) {
            val offset = (item.first + delta).roundToInt().coerceIn(item.second, item.third)
            if (offset != item.first) scrollToItem(index, offset)
        }
        // 项内绝对跳转也只允许使用已测量覆盖区；其余差值仍最多微调一屏。
        indicator = state.scrollIndicatorState ?: return
        maxScroll = (indicator.contentSize - indicator.viewportSize).coerceAtLeast(0)
        if (maxScroll == 0) return
        delta = fraction * maxScroll - indicator.scrollOffset
        limit = indicator.viewportSize.coerceAtLeast(1).toFloat()
    }
    state.scrollBy(delta.coerceIn(-limit, limit))
}

// ==================== ScrollState ====================

@Composable
fun VerticalScrollbar(
    state: ScrollState,
    modifier: Modifier = Modifier,
    bottomInset: Dp = 0.dp
) {
    val canScroll = state.maxValue > 0
    val scrollFraction by remember(state) {
        derivedStateOf {
            if (state.maxValue > 0) {
                (state.value.toFloat() / state.maxValue).coerceIn(0f, 1f)
            } else {
                0f
            }
        }
    }
    val scope = rememberCoroutineScope()
    var scrollJob by remember { mutableStateOf<Job?>(null) }
    ScrollbarHandle(
        scrollFraction = scrollFraction,
        canScroll = canScroll,
        isScrollInProgress = state.isScrollInProgress,
        onScrollFractionChange = { fraction ->
            val maxValue = state.maxValue
            if (maxValue > 0) {
                scrollJob?.cancel()
                scrollJob = scope.launch { state.scrollTo((fraction * maxValue).roundToInt()) }
            }
        },
        modifier = modifier,
        bottomInset = bottomInset
    )
}

// ==================== 共享拖柄 ====================

@Composable
private fun ScrollbarHandle(
    scrollFraction: Float,
    canScroll: Boolean,
    isScrollInProgress: Boolean,
    onScrollFractionChange: (Float) -> Unit,
    modifier: Modifier = Modifier,
    bottomInset: Dp = 0.dp
) {
    var dragging by remember { mutableStateOf(false) }
    var visible by remember { mutableStateOf(false) }
    // 显隐节奏：不能滚动就永不出现；滚动中/拖拽中立即出现；静止满 ScrollbarHideDelayMillis 后淡出
    LaunchedEffect(canScroll, isScrollInProgress, dragging) {
        when {
            !canScroll -> visible = false
            isScrollInProgress || dragging -> visible = true
            else -> {
                delay(ScrollbarHideDelayMillis)
                visible = false
            }
        }
    }
    val alpha by animateFloatAsState(
        targetValue = if (visible) 1f else 0f,
        animationSpec = SpringSpec(stiffness = Spring.StiffnessMediumLow),
        label = "VerticalScrollbarAlpha"
    )
    val currentOnScrollFractionChange by rememberUpdatedState(onScrollFractionChange)
    val density = LocalDensity.current
    val isDark = AppConfig.isNightTheme
    val isEInk = AppConfig.isEInkMode
    val primary = MaterialTheme.colorScheme.primary
    // 底色对齐参考实现的取色口径：浅色主题用白、深色主题用比背景更亮的容器色
    // （本仓库深色主题的 surfaceContainer* 是往黑调、比书架卡片还暗，拖柄会糊在卡片里，
    // 所以这里取 surfaceVariant 这档"往上调"的容器色），再掺一点主色避免死灰
    val baseColor = if (isDark) MaterialTheme.colorScheme.surfaceVariant else Color.White
    val containerColor = Color(
        ColorUtils.blendColors(
            baseColor.toArgb(),
            primary.toArgb(),
            if (isDark) AppDimens.SCROLLBAR_HANDLE_BLEND_DARK else AppDimens.SCROLLBAR_HANDLE_BLEND_LIGHT
        )
    ).copy(
        alpha = when {
            isEInk -> 1f
            isDark -> AppDimens.SCROLLBAR_HANDLE_ALPHA_DARK
            else -> AppDimens.SCROLLBAR_HANDLE_ALPHA_LIGHT
        }
    )
    val borderColor = primary.copy(
        alpha = if (isEInk) {
            AppDimens.SCROLLBAR_HANDLE_BORDER_ALPHA_EINK
        } else {
            AppDimens.SCROLLBAR_HANDLE_BORDER_ALPHA
        }
    )
    val shadowColor = Color.Black.copy(
        alpha = if (isDark) {
            AppDimens.SCROLLBAR_HANDLE_SHADOW_ALPHA_DARK
        } else {
            AppDimens.SCROLLBAR_HANDLE_SHADOW_ALPHA_LIGHT
        }
    )
    val handleShape = RoundedCornerShape(AppDimens.scrollbarHandleCornerRadius)
    var railHeightPx by remember { mutableStateOf(0f) }
    val paddingPx = with(density) { AppDimens.scrollbarVerticalPadding.toPx() }
    val handleHeightPx = with(density) { AppDimens.scrollbarHandleHeight.toPx() }
    val travelPx = (railHeightPx - paddingPx * 2f - handleHeightPx).coerceAtLeast(1f)

    Box(
        modifier = modifier
            .width(AppDimens.scrollbarRailWidth)
            .fillMaxHeight()
            // 底栏浮在内容之上时把轨道整体收在底栏之上，否则滚到底部拖柄会被底栏盖住
            .padding(bottom = bottomInset)
            .onSizeChanged { railHeightPx = it.height.toFloat() }
            .then(
                // 淡出后不吃触摸，避免挡住内容右缘的点击与滑动
                if ((visible || dragging) && canScroll) {
                    Modifier.pointerInput(canScroll, railHeightPx) {
                        // 手指绝对位置映射到滚动比例：轨道顶部 = 开头，底部 = 结尾
                        fun scrollTo(positionY: Float) {
                            val fraction = ((positionY - paddingPx - handleHeightPx / 2f) / travelPx)
                                .coerceIn(0f, 1f)
                            currentOnScrollFractionChange(fraction)
                        }

                        awaitEachGesture {
                            val down = awaitFirstDown()
                            // 按下即接管，避免等待拖动阈值时超时淡出并移除触摸节点。
                            dragging = true
                            down.consume()
                            try {
                                scrollTo(down.position.y)
                                drag(down.id) { change ->
                                    change.consume()
                                    scrollTo(change.position.y)
                                }
                            } finally {
                                // 包括抬手、手势被取消和触摸节点销毁。
                                dragging = false
                            }
                        }
                    }
                } else {
                    Modifier
                }
            )
    ) {
        // 只在拿到真实高度后绘制，避免首帧用 0 计算偏移
        if (railHeightPx > 0f) {
            Column(
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .offset {
                        IntOffset(
                            x = 0,
                            y = (paddingPx + travelPx * scrollFraction.coerceIn(0f, 1f)).roundToInt()
                        )
                    }
                    .width(AppDimens.scrollbarHandleWidth)
                    .height(AppDimens.scrollbarHandleHeight)
                    .graphicsLayer { this.alpha = alpha }
                    .shadow(
                        elevation = if (isEInk) {
                            AppDimens.scrollbarHandleShadowElevationEInk
                        } else {
                            AppDimens.scrollbarHandleShadowElevation
                        },
                        shape = handleShape,
                        clip = false,
                        ambientColor = shadowColor,
                        spotColor = shadowColor
                    )
                    .clip(handleShape)
                    .background(containerColor)
                    .border(
                        width = AppDimens.scrollbarHandleBorderWidth,
                        color = borderColor,
                        shape = handleShape
                    ),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center
            ) {
                Icon(
                    imageVector = Icons.Rounded.KeyboardArrowUp,
                    contentDescription = null,
                    modifier = Modifier.size(AppDimens.scrollbarChevronSize),
                    tint = primary.copy(alpha = AppDimens.SCROLLBAR_HANDLE_ICON_ALPHA)
                )
                Box(Modifier.height(AppDimens.scrollbarChevronSpacing))
                Icon(
                    imageVector = Icons.Rounded.KeyboardArrowDown,
                    contentDescription = null,
                    modifier = Modifier.size(AppDimens.scrollbarChevronSize),
                    tint = primary.copy(alpha = AppDimens.SCROLLBAR_HANDLE_ICON_ALPHA)
                )
            }
        }
    }
}
