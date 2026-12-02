package io.legado.app.ui.widget.components.image

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.remember
import androidx.compose.ui.semantics.Role
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Remove
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material.icons.filled.SkipPrevious
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.path
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import io.legado.app.R
import io.legado.app.ui.theme.AppDimens
import io.legado.app.ui.theme.AppImagePreviewStyle

/** Transparent wrapping layout: only the individual circular buttons have a Material container. */
@Composable
internal fun AppImagePreviewToolbar(
    modifier: Modifier = Modifier,
    imageEnabled: Boolean,
    hasPrevious: Boolean,
    hasNext: Boolean,
    playing: Boolean,
    failed: Boolean,
    onZoomIn: () -> Unit,
    onZoomOut: () -> Unit,
    onActualSize: () -> Unit,
    onReset: () -> Unit,
    onPrevious: () -> Unit,
    onTogglePlay: () -> Unit,
    onNext: () -> Unit,
) {
    FlowRow(
        modifier = modifier.padding(AppDimens.paragraphPreviewControlPadding),
        horizontalArrangement = Arrangement.spacedBy(AppDimens.paragraphPreviewControlSpacing, Alignment.CenterHorizontally),
        verticalArrangement = Arrangement.spacedBy(AppDimens.paragraphPreviewControlSpacing),
    ) {
        PreviewIconButton(icon = Icons.Default.Add, description = stringResource(R.string.paragraph_preview_zoom_in), enabled = imageEnabled, onClick = onZoomIn)
        PreviewIconButton(icon = Icons.Default.Remove, description = stringResource(R.string.paragraph_preview_zoom_out), enabled = imageEnabled, onClick = onZoomOut)
        PreviewIconButton(icon = actualSizeIcon, description = stringResource(R.string.paragraph_preview_actual_size), enabled = imageEnabled, onClick = onActualSize)
        PreviewIconButton(
            icon = Icons.Default.Refresh,
            description = stringResource(if (failed) R.string.native_paragraph_review_retry else R.string.native_paragraph_review_zoom_reset),
            enabled = imageEnabled || failed,
            onClick = onReset,
        )
        PreviewIconButton(icon = Icons.Default.SkipPrevious, description = stringResource(R.string.paragraph_preview_previous), enabled = hasPrevious, onClick = onPrevious)
        PreviewIconButton(
            modifier = Modifier.semantics { selected = playing },
            icon = if (playing) Icons.Default.Pause else Icons.Default.PlayArrow,
            description = stringResource(if (playing) R.string.paragraph_preview_pause else R.string.paragraph_preview_play),
            enabled = hasNext && !failed,
            emphasized = playing,
            onClick = onTogglePlay,
        )
        PreviewIconButton(icon = Icons.Default.SkipNext, description = stringResource(R.string.paragraph_preview_next), enabled = hasNext, onClick = onNext)
    }
}

@Composable
internal fun AppImagePreviewCloseButton(
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    PreviewIconButton(
        modifier = modifier.padding(AppDimens.paragraphPreviewControlPadding),
        icon = Icons.Default.Close,
        description = stringResource(R.string.native_paragraph_review_close_image),
        onClick = onClick,
    )
}

@Composable
private fun PreviewIconButton(
    modifier: Modifier = Modifier,
    icon: ImageVector,
    description: String,
    enabled: Boolean = true,
    emphasized: Boolean = false,
    onClick: () -> Unit,
) {
    // Keep a generous target without making the floating circle obscure the image.
    Box(
        modifier = modifier.size(AppDimens.paragraphPreviewTouchSize).clickable(
            enabled = enabled,
            role = Role.Button,
            interactionSource = remember { MutableInteractionSource() },
            indication = null,
            onClick = onClick,
        ),
        contentAlignment = Alignment.Center,
    ) {
        Box(
            modifier = Modifier.size(AppDimens.paragraphPreviewButtonSize).background(
                AppImagePreviewStyle.buttonContainer.copy(
                    alpha = if (emphasized) AppImagePreviewStyle.emphasizedContainerAlpha
                    else AppImagePreviewStyle.containerAlpha,
                ),
                CircleShape,
            ),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                icon,
                contentDescription = description,
                tint = AppImagePreviewStyle.buttonContent.copy(
                    alpha = if (enabled) 1f else AppImagePreviewStyle.disabledContentAlpha,
                ),
                modifier = Modifier.size(AppDimens.paragraphPreviewIconSize),
            )
        }
    }
}

// A vector 1:1 glyph stays an icon (and ignores font scaling), rather than a tiny text button.
private val actualSizeIcon: ImageVector by lazy {
    ImageVector.Builder(
        name = "ActualSize",
        defaultWidth = AppDimens.paragraphPreviewIconSize,
        defaultHeight = AppDimens.paragraphPreviewIconSize,
        viewportWidth = 24f,
        viewportHeight = 24f,
    ).apply {
        path(fill = SolidColor(Color.Black)) {
            moveTo(3f, 7f); lineTo(6f, 5f); lineTo(8f, 5f); lineTo(8f, 19f)
            lineTo(6f, 19f); lineTo(6f, 8f); lineTo(3f, 10f); close()
            moveTo(11f, 8f); lineTo(13f, 8f); lineTo(13f, 10f); lineTo(11f, 10f); close()
            moveTo(11f, 14f); lineTo(13f, 14f); lineTo(13f, 16f); lineTo(11f, 16f); close()
            moveTo(16f, 7f); lineTo(19f, 5f); lineTo(21f, 5f); lineTo(21f, 19f)
            lineTo(19f, 19f); lineTo(19f, 8f); lineTo(16f, 10f); close()
        }
    }.build()
}
