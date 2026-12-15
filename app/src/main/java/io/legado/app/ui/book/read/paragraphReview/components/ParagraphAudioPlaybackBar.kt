package io.legado.app.ui.book.read.paragraphReview.components

import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import io.legado.app.R
import io.legado.app.ui.book.read.paragraphReview.ParagraphAudioState
import io.legado.app.ui.book.read.paragraphReview.ParagraphAudioToggleAction
import io.legado.app.ui.book.read.paragraphReview.playbackBarState
import io.legado.app.ui.theme.AppDimens

/**
 * 段评顶部的紧凑配音条：整行 48dp 可点切换连续播放，播放中提供暂停/继续与停止。
 * 开关本身不重复接收点击，由父行统一提供开关语义，避免读屏出现两个同名控件。
 */
@Composable
internal fun ParagraphAudioPlaybackBar(
    modifier: Modifier = Modifier,
    audioState: State<ParagraphAudioState>,
    hasAudioTracks: Boolean,
    continuousEnabled: Boolean,
    onContinuousChange: (Boolean) -> Unit,
    onAudioClick: (String) -> Unit,
    onStopAudio: () -> Unit,
) {
    val control by remember(audioState) { audioState.playbackBarState() }
    if (!hasAudioTracks && control.url == null && !continuousEnabled) return
    val activeUrl = control.url
    // 图标与读屏语义取真实 playWhenReady 与结束态：缓冲中暂停或自然结束后都显示“继续播放”。
    val pausing = control.toggleAction == ParagraphAudioToggleAction.PAUSE
    Row(
        modifier = modifier.fillMaxWidth().heightIn(min = AppDimens.paragraphReviewTouchTarget)
            .padding(start = AppDimens.screenPadding, end = AppDimens.paragraphReviewContentSpacing),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Row(
            modifier = Modifier.weight(1f).heightIn(min = AppDimens.paragraphReviewTouchTarget)
                .semantics(mergeDescendants = true) {}
                .toggleable(
                    value = continuousEnabled,
                    role = Role.Switch,
                    onValueChange = onContinuousChange,
                ),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = stringResource(R.string.paragraph_audio_continuous),
                modifier = Modifier.weight(1f),
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Switch(checked = continuousEnabled, onCheckedChange = null)
        }
        if (activeUrl != null) {
            IconButton(
                onClick = { onAudioClick(activeUrl) },
                modifier = Modifier.size(AppDimens.paragraphReviewTouchTarget),
            ) {
                Icon(
                    imageVector = if (pausing) Icons.Default.Pause else Icons.Default.PlayArrow,
                    contentDescription = stringResource(
                        if (pausing) R.string.paragraph_audio_pause
                        else R.string.paragraph_audio_resume,
                    ),
                    tint = MaterialTheme.colorScheme.primary,
                )
            }
            IconButton(
                onClick = onStopAudio,
                modifier = Modifier.size(AppDimens.paragraphReviewTouchTarget),
            ) {
                Icon(
                    imageVector = Icons.Default.Stop,
                    contentDescription = stringResource(R.string.paragraph_audio_stop),
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}
