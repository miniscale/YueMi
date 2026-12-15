package io.legado.app.ui.book.read.paragraphReview

import androidx.compose.runtime.Immutable
import androidx.compose.runtime.State
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.structuralEqualityPolicy

/** 顶部控制只依赖播放意图，进度和媒体准备事件不应重组控制条。 */
@Immutable
internal data class ParagraphAudioControlState(
    val url: String?,
    val playWhenReady: Boolean,
    val ended: Boolean,
) {
    val toggleAction: ParagraphAudioToggleAction
        get() = if (url != null && playWhenReady && !ended) ParagraphAudioToggleAction.PAUSE
        else ParagraphAudioToggleAction.RESUME
}

internal fun ParagraphAudioState.playbackBarProjection() = ParagraphAudioControlState(url, playWhenReady, ended)

private val idleAudioState = ParagraphAudioState()

/** 未匹配的 URL 使用相同空闲值，切曲时旧配音和新配音仍会同时收到状态变化。 */
internal fun ParagraphAudioState.forAudioUrl(url: String): ParagraphAudioState =
    if (this.url == url || failedUrl == url) this else idleAudioState

/** 显式结构相等策略让位置更新保持控制观察范围有效，不能使用默认的每次失效策略。 */
internal fun State<ParagraphAudioState>.playbackBarState(): State<ParagraphAudioControlState> =
    derivedStateOf(structuralEqualityPolicy()) { value.playbackBarProjection() }

internal fun State<ParagraphAudioState>.audioUrlState(url: String): State<ParagraphAudioState> =
    derivedStateOf(structuralEqualityPolicy()) { value.forAudioUrl(url) }
