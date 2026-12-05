package io.legado.app.help.storage

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.File
import java.io.InputStream
import java.io.OutputStream
import java.nio.ByteBuffer
import java.security.MessageDigest
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

/**
 * 带随机盐的备份信封。LGBK2 的完整头部参与认证，LGBK1 只保留读取能力。
 * 文件解密先写私有临时文件，认证成功才发布；调用方可传入协程取消检查。
 */
object BackupCrypto {
    private const val MAGIC = "LGBK2"
    private const val LEGACY_MAGIC = "LGBK1"
    private const val ITERATIONS = 600_000
    private const val MIN_ITERATIONS = 100_000
    private const val MAX_ITERATIONS = 2_000_000
    private const val SALT_LENGTH = 16
    private const val IV_LENGTH = 12
    private const val TAG_BITS = 128
    private const val BUFFER_SIZE = 64 * 1024

    /** 即使载荷截断，也识别加密前缀，交由解密报告损坏而非当作 ZIP。 */
    fun isEncrypted(file: File): Boolean = file.isFile && file.inputStream().use {
        val magic = ByteArray(5)
        if (file.length() < magic.size) return@use false
        DataInputStream(it).readFully(magic)
        magic.toString(Charsets.US_ASCII) in listOf(MAGIC, LEGACY_MAGIC)
    }

    /** 新导出禁止空密码；不生成设备密钥或固定密钥。 */
    fun requireExportPassword(password: String?) {
        require(!password.isNullOrBlank()) { "备份包含敏感配置，请先设置备份密码后再导出" }
    }

    /** 原子发布加密文件，失败或取消删除本次临时输出。 */
    fun encrypt(src: File, dst: File, password: String, checkCancelled: () -> Unit = {}) {
        transformFile(src, dst, password, true, checkCancelled)
    }

    /** 认证通过前绝不发布明文目标，保留既有目标文件。 */
    fun decrypt(src: File, dst: File, password: String, checkCancelled: () -> Unit = {}) {
        transformFile(src, dst, password, false, checkCancelled)
    }

    internal fun encryptBytes(bytes: ByteArray, password: String): ByteArray =
        ByteArrayOutputStream().also { transform(ByteArrayInputStream(bytes), it, password, true) {} }.toByteArray()

    internal fun decryptBytes(bytes: ByteArray, password: String): ByteArray =
        ByteArrayOutputStream().also { transform(ByteArrayInputStream(bytes), it, password, false) {} }.toByteArray()

    private fun transformFile(src: File, dst: File, password: String, encrypt: Boolean, checkCancelled: () -> Unit) {
        requireExportPassword(password)
        checkCancelled()
        val parent = dst.absoluteFile.parentFile!!
        check(parent.isDirectory || parent.mkdirs()) { "无法创建备份输出目录" }
        val temporary = File.createTempFile("backup-", ".partial", parent)
        try {
            src.inputStream().buffered().use { input ->
                temporary.outputStream().buffered().use { output ->
                    transform(input, output, password, encrypt, checkCancelled)
                }
            }
            checkCancelled()
            check(temporary.renameTo(dst)) { "无法发布备份输出文件" }
        } finally {
            temporary.delete()
        }
    }

    private fun transform(input: InputStream, output: OutputStream, password: String, encrypt: Boolean, checkCancelled: () -> Unit) {
        requireExportPassword(password)
        checkCancelled()
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        if (encrypt) {
            val salt = ByteArray(SALT_LENGTH).also { SecureRandom().nextBytes(it) }
            val iv = ByteArray(IV_LENGTH).also { SecureRandom().nextBytes(it) }
            val header = MAGIC.toByteArray(Charsets.US_ASCII) + ByteBuffer.allocate(4).putInt(ITERATIONS).array() + salt + iv
            cipher.init(Cipher.ENCRYPT_MODE, key(password, salt, ITERATIONS), GCMParameterSpec(TAG_BITS, iv))
            cipher.updateAAD(header)
            output.write(header)
        } else {
            val stream = DataInputStream(input)
            val magic = ByteArray(5).also { stream.readFully(it) }
            when (magic.toString(Charsets.US_ASCII)) {
                MAGIC -> {
                    val iterations = stream.readInt()
                    require(iterations in MIN_ITERATIONS..MAX_ITERATIONS) { "备份 KDF 参数超出安全范围" }
                    val salt = ByteArray(SALT_LENGTH).also { stream.readFully(it) }
                    val iv = ByteArray(IV_LENGTH).also { stream.readFully(it) }
                    val header = magic + ByteBuffer.allocate(4).putInt(iterations).array() + salt + iv
                    cipher.init(Cipher.DECRYPT_MODE, key(password, salt, iterations), GCMParameterSpec(TAG_BITS, iv))
                    cipher.updateAAD(header)
                }
                LEGACY_MAGIC -> {
                    val iv = ByteArray(IV_LENGTH).also { stream.readFully(it) }
                    val legacyKey = MessageDigest.getInstance("SHA-256").digest(password.toByteArray(Charsets.UTF_8))
                    cipher.init(Cipher.DECRYPT_MODE, SecretKeySpec(legacyKey, "AES"), GCMParameterSpec(TAG_BITS, iv))
                    legacyKey.fill(0)
                }
                else -> error("不是支持的加密备份文件")
            }
        }
        checkCancelled()
        val buffer = ByteArray(BUFFER_SIZE)
        while (true) {
            checkCancelled()
            val count = input.read(buffer)
            if (count < 0) break
            cipher.update(buffer, 0, count)?.let { output.write(it) }
        }
        // 不使用 CipherInputStream，确保认证失败由 doFinal 原样抛出。
        output.write(cipher.doFinal())
        checkCancelled()
    }

    private fun key(password: String, salt: ByteArray, iterations: Int): SecretKeySpec {
        val chars = password.toCharArray()
        val spec = PBEKeySpec(chars, salt, iterations, 256)
        chars.fill('\u0000')
        try {
            // Android API 23 支持 SHA1 变体；SHA256 变体需要 API 26。
            val bytes = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA1").generateSecret(spec).encoded
            return try { SecretKeySpec(bytes, "AES") } finally { bytes.fill(0) }
        } finally {
            spec.clearPassword()
        }
    }
}
