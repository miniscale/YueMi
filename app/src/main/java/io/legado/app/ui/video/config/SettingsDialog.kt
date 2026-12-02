package io.legado.app.ui.video.config

import androidx.compose.runtime.Composable
import io.legado.app.ui.widget.components.dialog.BaseComposeDialogFragment

class SettingsDialog : BaseComposeDialogFragment() {

    @Composable
    override fun DialogContent() {
        VideoSettingsContent(
            onDismiss = { dismiss() }
        )
    }

}
