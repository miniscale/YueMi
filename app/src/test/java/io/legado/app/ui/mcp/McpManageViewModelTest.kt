package io.legado.app.ui.mcp

import app.cash.turbine.test
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class McpManageViewModelTest {

    private val settings = FakeSettings()
    private val viewModel = McpManageViewModel(settings)

    @Test
    fun `无效Web偏好仍保护默认HTTP和WebSocket端口`() = runTest {
        settings.webPort = 0
        viewModel.refresh()
        for (port in listOf("1122", "1123", "0", "65531", "")) {
            viewModel.updatePortDraft(port)
            assertEquals(McpPortCommit.Invalid, viewModel.commitPortDraft())
            assertEquals(1124, settings.port)
        }
        viewModel.uiState.test {
            assertTrue(awaitItem().portError)
        }
    }

    @Test
    fun `合法端口只在确认后保存且刷新保留空草稿`() = runTest {
        viewModel.refresh()
        viewModel.updatePortDraft("")
        viewModel.refresh()
        assertEquals("", viewModel.uiState.value.portDraft)
        viewModel.updatePortDraft("1200")
        assertEquals(1124, settings.port)
        assertEquals(McpPortCommit.Changed(1200), viewModel.commitPortDraft())
        assertEquals(1200, settings.port)
        assertEquals(McpPortCommit.Unchanged, viewModel.commitPortDraft())
    }

    @Test
    fun `服务停止和重启中不提供过期配置地址`() = runTest {
        settings.snapshot = McpManageServiceSnapshot(true, false, listOf("http://host:1124/mcp"))
        viewModel.refresh()
        assertTrue(viewModel.uiState.value.canCopyConfig)
        settings.snapshot = McpManageServiceSnapshot(false, true, emptyList())
        viewModel.refresh()
        viewModel.uiState.test {
            val state = awaitItem()
            assertTrue(state.starting)
            assertFalse(state.canCopyConfig)
            assertTrue(state.addresses.isEmpty())
        }
        settings.snapshot = McpManageServiceSnapshot(false, false, emptyList())
        viewModel.refresh()
        assertFalse(viewModel.uiState.value.starting)
    }

    @Test
    fun `关闭已启模块后可恢复且不丢未知禁用项`() = runTest {
        settings.disabledModules = setOf("future_module")
        viewModel.setModuleEnabled("general", false)
        assertEquals(setOf("future_module", "general"), settings.disabledModules)
        viewModel.setModuleEnabled("general", true)
        assertEquals(setOf("future_module"), settings.disabledModules)
    }

    @Test
    fun `缺权限可关闭提醒并在授权后恢复状态`() = runTest {
        settings.permissionStates = listOf(McpManagePermission(McpKeepAlivePermission.OVERLAY, false, true))
        viewModel.setKeepAliveBall(true)
        assertTrue(viewModel.uiState.value.keepAlivePermissionDialogVisible)
        viewModel.dismissPermissionDialog()
        assertTrue(settings.keepAliveBall)
        assertFalse(viewModel.uiState.value.keepAlivePermissionDialogVisible)
        settings.permissionStates = listOf(McpManagePermission(McpKeepAlivePermission.OVERLAY, true, true))
        viewModel.onPermissionResult()
        assertEquals(0, viewModel.uiState.value.missingRequiredPermissionCount)
        assertTrue(viewModel.missingPermissions().isEmpty())
    }

    private class FakeSettings : McpManageSettings {
        override var port = 1124
        override var webPort = 1122
        override var disabledModules: Set<String> = emptySet()
        override var keepAliveBall = false
        var snapshot = McpManageServiceSnapshot(false, false, emptyList())
        var permissionStates: List<McpManagePermission> = emptyList()
        override fun serviceSnapshot() = snapshot
        override fun permissions() = permissionStates
    }
}
