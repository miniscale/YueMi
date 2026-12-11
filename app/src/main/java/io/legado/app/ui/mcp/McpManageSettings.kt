package io.legado.app.ui.mcp

import io.legado.app.constant.PreferKey
import io.legado.app.help.config.AppConfig
import io.legado.app.service.McpService
import io.legado.app.utils.getPrefStringSet
import io.legado.app.utils.putPrefBoolean
import io.legado.app.utils.putPrefStringSet
import splitties.init.appCtx

/** 管理页依赖的配置与真实服务状态，隔离平台访问以验证状态迁移。 */
internal interface McpManageSettings {
    var port: Int
    val webPort: Int
    var disabledModules: Set<String>
    var keepAliveBall: Boolean
    fun serviceSnapshot(): McpManageServiceSnapshot
    fun permissions(): List<McpManagePermission>
}

internal data class McpManageServiceSnapshot(
    val running: Boolean,
    val starting: Boolean,
    val addresses: List<String>,
)

/** 沿用现有 viewModels 工厂；平台依赖集中在此适配器，ViewModel 可注入纯内存配置。 */
internal class DefaultMcpManageSettings : McpManageSettings {
    override var port: Int
        get() = AppConfig.mcpPort
        set(value) { AppConfig.mcpPort = value }
    override val webPort: Int get() = AppConfig.webPort
    override var disabledModules: Set<String>
        get() = appCtx.getPrefStringSet(PreferKey.mcpDisabledToolModules)?.toSet().orEmpty()
        set(value) { appCtx.putPrefStringSet(PreferKey.mcpDisabledToolModules, value.toMutableSet()) }
    override var keepAliveBall: Boolean
        get() = AppConfig.mcpKeepAliveBall
        set(value) { appCtx.putPrefBoolean(PreferKey.mcpKeepAliveBall, value) }

    override fun serviceSnapshot() = McpManageServiceSnapshot(
        running = McpService.isRun,
        starting = McpService.isStarting,
        addresses = if (McpService.isRun) McpService.addresses else emptyList(),
    )

    override fun permissions() = McpKeepAlivePermission.applicable().map {
        McpManagePermission(it, it.isGranted(), it.required)
    }
}
