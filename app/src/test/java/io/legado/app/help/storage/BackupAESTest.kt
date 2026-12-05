package io.legado.app.help.storage

import cn.hutool.core.codec.Base64
import cn.hutool.crypto.symmetric.AES
import io.legado.app.utils.MD5Utils
import org.junit.Assert.*
import org.junit.Test

class BackupAESTest {
    @Test fun newFieldsUseRandomAuthenticatedEnvelope() {
        val aes = BackupAES("password")
        val first = aes.encryptBase64("敏感字段")
        val second = aes.encryptBase64("敏感字段")
        assertTrue(first.startsWith("LGBF2:"))
        assertNotEquals(first, second)
        assertEquals("敏感字段", aes.decryptStr(first))
        assertThrows(Exception::class.java) { BackupAES("wrong").decryptStr(first) }
        val bytes = Base64.decode(first.removePrefix("LGBF2:"))
        bytes[bytes.lastIndex] = (bytes.last().toInt() xor 1).toByte()
        assertThrows(Exception::class.java) { aes.decryptStr("LGBF2:" + Base64.encode(bytes)) }
        assertThrows(Exception::class.java) { aes.decryptStr("LGBF2:" + Base64.encode(bytes.copyOf(20))) }
    }

    @Test fun oldFieldsIncludingEmptyPasswordRemainReadable() {
        listOf("password", "").forEach { password ->
            val old = AES(MD5Utils.md5Encode(password).encodeToByteArray(0, 16)).encryptBase64("legacy")
            assertEquals("legacy", BackupAES(password).decryptStr(old))
        }
    }

    @Test fun emptyPasswordCannotWriteAndEmptySettingRemainsEmpty() {
        assertThrows(IllegalArgumentException::class.java) { BackupAES("").encryptBase64("secret") }
        assertEquals("", BackupAES("").decryptStr(""))
    }
}
