package io.legado.app.ui.permission

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import com.script.rhino.ScriptPermission
import io.legado.app.R
import io.legado.app.ui.permission.components.PermissionSectionCard
import io.legado.app.ui.theme.AppDimens
import io.legado.app.ui.theme.pageSecondaryTextColor
import io.legado.app.ui.widget.components.AppPageTopBar
import io.legado.app.ui.widget.components.AppScaffold
import io.legado.app.ui.widget.components.navigationBarBottomInset
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text

@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
@Composable
fun PermissionManageScreen(
    permissions: Map<ScriptPermission, Boolean>,
    onPermissionChange: (ScriptPermission, Boolean) -> Unit,
    onBackClick: () -> Unit
) {
    AppScaffold(
        topBar = {
            AppPageTopBar(
                title = stringResource(R.string.permission_manage),
                onBackClick = onBackClick
            )
        }
    ) { paddingValues ->
        LazyColumn(
            modifier = Modifier.fillMaxSize().padding(paddingValues),
            contentPadding = PaddingValues(
                top = AppDimens.panelTopPadding,
                bottom = AppDimens.panelTopPadding + navigationBarBottomInset
            )
        ) {
            item(key = "permission_scope") {
                Text(
                    text = stringResource(R.string.perm_manage_scope),
                    style = MaterialTheme.typography.bodySmall,
                    color = pageSecondaryTextColor(),
                    modifier = Modifier.padding(AppDimens.screenPadding)
                )
            }
            items(permissionSections.size, key = { permissionSections[it].titleRes }) { index ->
                PermissionSectionCard(
                    section = permissionSections[index],
                    permissions = permissions,
                    onPermissionChange = onPermissionChange
                )
            }
        }
    }
}
