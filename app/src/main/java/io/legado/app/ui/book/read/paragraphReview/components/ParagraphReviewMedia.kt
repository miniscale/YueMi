package io.legado.app.ui.book.read.paragraphReview.components

import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.StartOffset
import androidx.compose.animation.core.StartOffsetType
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.MotionDurationScale
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import io.legado.app.R
import io.legado.app.domain.model.ParagraphReviewItem
import io.legado.app.help.config.AppConfig
import io.legado.app.ui.book.read.paragraphReview.ParagraphAudioState
import io.legado.app.ui.book.read.paragraphReview.ParagraphReviewAction
import io.legado.app.ui.book.read.paragraphReview.audioUrlState
import io.legado.app.ui.book.read.paragraphReview.displayDurationMs
import io.legado.app.ui.theme.AppDimens
import io.legado.app.ui.theme.composeActionShape
import io.legado.app.ui.widget.components.AppImage
import io.legado.app.ui.widget.components.image.AppLongImagePreview
import io.legado.app.ui.widget.components.image.paragraphImagePreviewHeight
/** 按评论中的非空地址展示图片和配音，播放状态与定位操作统一交由页面播放器管理。 */
@Composable
internal fun ParagraphReviewMedia(
    reviewItem: ParagraphReviewItem,
    audioState: State<ParagraphAudioState>,
    onAction: (ParagraphReviewAction) -> Unit,
    onAudioClick: (String) -> Unit,
    onAudioSeek: (Long) -> Unit,
    isReply: Boolean = false,
) {
    reviewItem.imageUrl?.takeIf(String::isNotBlank)?.let { url ->
        ParagraphReviewImage(url = url, reviewId = reviewItem.id, isReply = isReply,
            onClick = { onAction(ParagraphReviewAction.PreviewImage(url)) })
    }
    reviewItem.audioUrl?.takeIf(String::isNotBlank)?.let { url ->
        ParagraphReviewAudio(url = url, seconds = reviewItem.audioSeconds, audioState = audioState,
            onAudioClick = onAudioClick, onAudioSeek = onAudioSeek)
    }
}

@Composable
private fun ParagraphReviewImage(url: String, reviewId: String, isReply: Boolean, onClick: () -> Unit) {
    var ratio by remember(reviewId, url) { mutableStateOf<Float?>(null) }
    val description = stringResource(R.string.native_paragraph_review_image)
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val imageWidth = if (isReply) maxWidth.coerceAtMost(AppDimens.paragraphReviewReplyMediaMaxSize) else maxWidth
        val maxHeight = if (isReply) AppDimens.paragraphReviewReplyMediaMaxSize else AppDimens.paragraphReviewMediaMaxHeight
        val decodeSize = with(LocalDensity.current) {
            IntSize(imageWidth.roundToPx(), maxHeight.roundToPx())
                .takeIf { it.width > 0 && it.height > 0 }
        }
        val loadedRatio = ratio
        val imageHeight = if (loadedRatio == null) {
            paragraphImagePreviewHeight(imageWidth.value, maxHeight.value)?.dp
                ?: AppDimens.paragraphReviewMediaPlaceholderHeight
        } else (imageWidth / loadedRatio).coerceAtMost(maxHeight)
        val isLong = loadedRatio != null && imageWidth / loadedRatio > maxHeight
        Box(Modifier.width(imageWidth.coerceAtLeast(AppDimens.paragraphReviewTouchTarget).coerceAtMost(maxWidth))
            .heightIn(min = AppDimens.paragraphReviewMediaMinHeight)
            .clickable(interactionSource = remember { MutableInteractionSource() },
                indication = null, onClickLabel = description, onClick = onClick)
            .semantics(mergeDescendants = true) { contentDescription = description }) {
            val imageModifier = Modifier.width(imageWidth).height(imageHeight).clip(composeActionShape())
                .clearAndSetSemantics {}
            if (LocalParagraphReviewDeferred.current) {
                // 停稳后文字选择区域会首次创建，避免在这之前发起随即被销毁的图片请求。
                Spacer(imageModifier.background(MaterialTheme.colorScheme.surfaceVariant))
            } else if (isLong) {
                AppLongImagePreview(url, imageModifier)
            } else {
                AppImage(
                    modifier = imageModifier,
                    model = url, contentDescription = null,
                    placeholderRes = R.drawable.ic_image, errorRes = R.drawable.image_loading_error,
                    // 先按最终显示上界解码，比例回调只调整布局，不触发同图二次请求；Fit 保持原比例且不裁切。
                    contentScale = ContentScale.Fit,
                    decodeSize = decodeSize,
                    onImageDimensions = { width, height ->
                        if (ratio == null && width > 0 && height > 0) ratio = width.toFloat() / height
                    },
                )
            }
        }
    }
}

@Composable
private fun ParagraphReviewAudio(
    url: String,
    seconds: Int,
    audioState: State<ParagraphAudioState>,
    onAudioClick: (String) -> Unit,
    onAudioSeek: (Long) -> Unit,
) {
    val snapshot by remember(audioState, url) { audioState.audioUrlState(url) }
    val active = snapshot.url == url
    val playing = active && snapshot.playing
    val loading = active && snapshot.loading
    val failure = snapshot.failedUrl == url
    val durationMs = snapshot.displayDurationMs(url, seconds)
    val hasDuration = durationMs > 0L
    val roundedDurationSeconds = durationMs / MILLIS_PER_SECOND +
        if (durationMs % MILLIS_PER_SECOND == 0L) 0L else 1L
    val durationSeconds = roundedDurationSeconds.coerceAtMost(Int.MAX_VALUE.toLong()).toInt()
    val description = if (hasDuration) {
        stringResource(if (playing) R.string.native_paragraph_review_pause
            else R.string.native_paragraph_review_play, durationSeconds)
    } else {
        stringResource(if (playing) R.string.native_paragraph_review_pause_audio
            else R.string.native_paragraph_review_play_audio)
    }
    val loadingDescription = stringResource(R.string.native_paragraph_review_loading)
    val failureDescription = stringResource(R.string.native_paragraph_review_audio_failed)
    val colors = MaterialTheme.colorScheme
    // Compose 的副作用上下文已提供系统动画缩放比例。
    val motionScale = rememberCoroutineScope().coroutineContext[MotionDurationScale]?.scaleFactor ?: 1f
    val animate = !AppConfig.isEInkMode && motionScale >= 0.5f
    val positionMs = if (active) snapshot.positionMs.coerceIn(0L, durationMs) else 0L
    val progress = if (durationMs > 0L) (positionMs.toFloat() / durationMs).coerceIn(0f, 1f) else 0f
    val latestOnAudioSeek by rememberUpdatedState(onAudioSeek)
    val latestDurationMs by rememberUpdatedState(if (active && snapshot.seekable) snapshot.durationMs else 0L)
    var surfaceSize by remember(url) { mutableStateOf(IntSize.Zero) }
    val latestSurfaceWidth by rememberUpdatedState(surfaceSize.width)

    Column(verticalArrangement = Arrangement.spacedBy(AppDimens.paragraphReviewFooterSpacing)) {
        Surface(
            modifier = Modifier.heightIn(min = AppDimens.paragraphReviewAudioMinHeight)
                .onSizeChanged { surfaceSize = it }
                .pointerInput(url) {
                    fun seekAt(x: Float) {
                        val duration = latestDurationMs
                        if (duration <= 0L || latestSurfaceWidth <= 0) return
                        val fraction = (x / latestSurfaceWidth).coerceIn(0f, 1f)
                        latestOnAudioSeek((duration * fraction).toLong())
                    }
                    detectHorizontalDragGestures(
                        onDragStart = { offset -> seekAt(offset.x) },
                        onHorizontalDrag = { change, _ ->
                            change.consume()
                            seekAt(change.position.x)
                        },
                    )
                }
                .semantics(mergeDescendants = true) {
                    contentDescription = description
                    if (loading) stateDescription = loadingDescription
                    else if (failure) stateDescription = failureDescription
                    if (snapshot.seekable && active && snapshot.durationMs > 0L) {
                        progressBarRangeInfo = ProgressBarRangeInfo(progress, 0f..1f)
                        setProgress { fraction ->
                            val duration = latestDurationMs
                            if (duration > 0L) {
                                latestOnAudioSeek((duration * fraction.coerceIn(0f, 1f)).toLong())
                                true
                            } else {
                                false
                            }
                        }
                    }
                },
            shape = composeActionShape(),
            // 神评与回复共用的卡片底色和 secondaryContainer 同色，灰阶下也要有独立轮廓。
            color = lerp(colors.surface, colors.primary, AUDIO_TINT),
            contentColor = colors.onSurface,
            border = BorderStroke(AppDimens.manageCardBorderWidth, colors.onSurface.copy(alpha = AUDIO_OUTLINE_ALPHA)),
            onClick = { onAudioClick(url) },
        ) {
            Row(Modifier.padding(horizontal = AppDimens.paragraphReviewAudioHorizontalPadding,
                vertical = AppDimens.paragraphReviewFooterSpacing).clearAndSetSemantics {},
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(AppDimens.manageActionSpacing)) {
                Surface(shape = CircleShape, color = colors.primary,
                    modifier = Modifier.size(AppDimens.paragraphReviewAudioIconSize)) {
                    if (loading && !animate) {
                        CircularProgressIndicator(
                            progress = 0.75f,
                            modifier = Modifier.padding(AppDimens.paragraphReviewAudioIconPadding),
                            color = colors.onPrimary,
                            strokeWidth = AppDimens.paragraphReviewAudioWaveBarWidth,
                        )
                    } else if (loading) {
                        CircularProgressIndicator(
                            modifier = Modifier.padding(AppDimens.paragraphReviewAudioIconPadding),
                            color = colors.onPrimary,
                            strokeWidth = AppDimens.paragraphReviewAudioWaveBarWidth,
                        )
                    } else {
                        Icon(if (playing) Icons.Default.Pause else Icons.Default.PlayArrow,
                            contentDescription = null, tint = colors.onPrimary,
                            modifier = Modifier.padding(AppDimens.paragraphReviewAudioIconPadding))
                    }
                }
                ParagraphAudioWaveform(
                    progress = progress,
                    animate = playing && animate,
                )
                if (hasDuration) {
                    Text(stringResource(R.string.native_paragraph_review_audio_seconds, durationSeconds),
                        style = MaterialTheme.typography.labelLarge)
                }
            }
        }
        if (failure) {
            Text(failureDescription, style = MaterialTheme.typography.bodySmall, color = colors.error)
        }
    }
}

@Composable
private fun ParagraphAudioWaveform(progress: Float, animate: Boolean) {
    // 暂停或离开组合时移除无限动画，停止持续逐帧更新。
    val transition = if (animate) rememberInfiniteTransition(label = "paragraphAudioWaveform") else null
    val bars = AppDimens.paragraphReviewAudioWaveBars
    Row(Modifier.width(AppDimens.paragraphReviewAudioWaveWidth).height(AppDimens.paragraphReviewAudioWaveHeight),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween) {
        bars.forEachIndexed { index, barHeight ->
            val scale = transition?.animateFloat(
                initialValue = 0.45f,
                targetValue = 1f,
                animationSpec = infiniteRepeatable(
                    animation = tween(WAVEFORM_ANIMATION_DURATION_MS),
                    repeatMode = RepeatMode.Reverse,
                    initialStartOffset = StartOffset(
                        offsetMillis = index % WAVEFORM_PHASE_COUNT * WAVEFORM_PHASE_DELAY_MS,
                        offsetType = StartOffsetType.FastForward,
                    ),
                ),
                label = "paragraphAudioWaveformBar$index",
            )
            val color = MaterialTheme.colorScheme.onSurface
            Box(
                Modifier.width(AppDimens.paragraphReviewAudioWaveBarWidth)
                    .height(barHeight)
                    .graphicsLayer {
                        scaleY = scale?.value ?: 1f
                    }
                    .clip(composeActionShape())
                    .background(color.copy(alpha = if (progress >= (index + 1f) / bars.size) 1f else 0.38f)),
            )
        }
    }
}

private const val AUDIO_TINT = 0.10f
private const val AUDIO_OUTLINE_ALPHA = 0.65f
private const val MILLIS_PER_SECOND = 1_000L
private const val WAVEFORM_ANIMATION_DURATION_MS = 300
private const val WAVEFORM_PHASE_DELAY_MS = 150
private const val WAVEFORM_PHASE_COUNT = 3
