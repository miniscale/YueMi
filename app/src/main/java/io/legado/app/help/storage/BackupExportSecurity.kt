package io.legado.app.help.storage

import java.io.File

/** 三个导出入口共享的敏感字段策略与整包保护，保持显式加密开关语义。 */
object BackupExportSecurity {
    /** 已知敏感项目不允许用空密码导出；不扫描任意书源脚本中的嵌入凭据。 */
    fun checkPassword(
        selectedFiles: Collection<String>,
        encryptWhole: Boolean,
        password: String?,
        hasServers: Boolean = true,
        hasWebDavPassword: Boolean = true,
    ) {
        if (encryptWhole || (hasServers && "servers.json" in selectedFiles) ||
            (hasWebDavPassword && "config.xml" in selectedFiles)
        ) {
            BackupCrypto.requireExportPassword(password)
        }
    }

    /** 仅操作调用方拥有的临时 ZIP；失败/取消时删除原始临时明文。 */
    fun protectArchive(archive: File, encryptWhole: Boolean, password: String?, checkCancelled: () -> Unit = {}) {
        checkCancelled()
        if (!encryptWhole) return
        BackupCrypto.requireExportPassword(password)
        val plaintext = File.createTempFile("backup-", ".plain", archive.absoluteFile.parentFile)
        try {
            check(plaintext.delete() && archive.renameTo(plaintext)) { "无法暂存备份以执行加密" }
            BackupCrypto.encrypt(plaintext, archive, password!!, checkCancelled)
        } finally {
            plaintext.delete()
        }
    }
}
