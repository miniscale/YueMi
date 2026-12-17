package io.legado.app.help.storage

import io.legado.app.constant.PreferKey

/**
 * 可迁移备份中的设备本地认证凭据策略。
 *
 * 这些凭据只属于当前设备。导出时排除，恢复时也排除，避免把源设备的认证身份
 * 带到目标设备；其他配置（包括已有的 WebDAV 密码加解密流程）继续由调用方处理。
 */
object BackupCredentialPolicy {
    private val deviceLocalCredentialKeys = setOf(
        PreferKey.webServiceToken,
        PreferKey.backupPassword,
    )

    /** 判断配置键是否允许随备份迁移，不应用用户自定义忽略项。 */
    fun shouldMigrate(key: String): Boolean = key !in deviceLocalCredentialKeys

    /** 导出及恢复旧包共用过滤边界，保留所有其他键和值的原始类型。 */
    fun <V> filterMigratable(values: Map<String, V>): Map<String, V> =
        values.filterKeys(::shouldMigrate)
}
