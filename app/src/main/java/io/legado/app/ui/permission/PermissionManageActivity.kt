package io.legado.app.ui.permission

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.legado.app.base.BaseComposeActivity
import io.legado.app.help.config.ScriptPermissionConfig

class PermissionManageActivity : BaseComposeActivity() {

    @Composable
    override fun ComposeContent() {
        val permissions by ScriptPermissionConfig.permissions.collectAsStateWithLifecycle()
        PermissionManageScreen(
            permissions = permissions,
            onPermissionChange = ScriptPermissionConfig::setAllowed,
            onBackClick = { finish() }
        )
    }
}
