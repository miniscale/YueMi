package io.legado.app.ui.book.read.paragraphReview.components

import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import io.legado.app.R
import io.legado.app.ui.book.read.paragraphReview.ParagraphAudioState
import io.legado.app.ui.book.read.paragraphReview.ParagraphAudioToggleAction
import io.legado.app.ui.book.read.paragraphReview.playbackBarState
import io.legado.app.ui.theme.AppDimens

/**
 * 段评顶部仅在配音播放时显示暂停/继续与停止；连续播放由设置菜单控制。
 */
@Composable
internal fun ParagraphAudioPlaybackBar(
    modifier: Modifier = Modifier,
    audioState: State<ParagraphAudioState>,
    onAudioClick: (String) -> Unit,
    onStopAudio: () -> Unit,
) {
    val control by remember(audioState) { audioState.playbackBarState() }
    val activeUrl = control.url
    if (activeUrl == null) return
    // 图标与读屏语义取真实 playWhenReady 与结束态：缓冲中暂停或自然结束后都显示“继续播放”。
    val pausing = control.toggleAction == ParagraphAudioToggleAction.PAUSE
    Row(
        modifier = modifier.fillMaxWidth().heightIn(min = AppDimens.paragraphReviewTouchTarget)
            .padding(start = AppDimens.screenPadding, end = AppDimens.paragraphReviewContentSpacing),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Spacer(Modifier.weight(1f))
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
