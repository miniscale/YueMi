package io.legado.app.help.storage

import cn.hutool.core.codec.Base64
import cn.hutool.crypto.symmetric.AES
import io.legado.app.help.config.LocalConfig
import io.legado.app.utils.MD5Utils

/** 敏感字段使用带认证的新信封；旧 MD5/AES 仅用于读取历史备份。 */
class BackupAES(private val password: String = LocalConfig.password.orEmpty()) {
    /** 新导出拒绝空密码，任何失败均交给调用方，不允许回退明文。 */
    fun encryptBase64(value: String): String {
        BackupCrypto.requireExportPassword(password)
        return PREFIX + Base64.encode(BackupCrypto.encryptBytes(value.toByteArray(Charsets.UTF_8), password))
    }

    /** 新前缀的认证失败不得回退到旧算法或明文。 */
    fun decryptStr(value: String): String {
        if (value.isEmpty()) return ""
        if (value.startsWith(PREFIX)) {
            return BackupCrypto.decryptBytes(Base64.decode(value.substring(PREFIX.length)), password)
                .toString(Charsets.UTF_8)
        }
        // 历史空密码导出仍可读取；绝不使用此算法写入新备份。
        return AES(MD5Utils.md5Encode(password).encodeToByteArray(0, 16)).decryptStr(value)
    }

    companion object {
        private const val PREFIX = "LGBF2:"
    }
}
