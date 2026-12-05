package io.legado.app.help.storage

import org.junit.Assert.*
import org.junit.Test
import java.io.File
import java.nio.ByteBuffer
import java.security.MessageDigest
import java.util.concurrent.CancellationException
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

class BackupCryptoTest {
    private fun inDirectory(block: (File) -> Unit) {
        val dir = kotlin.io.path.createTempDirectory("backup-crypto").toFile()
        try { block(dir) } finally { dir.deleteRecursively() }
    }

    @Test fun randomSaltAndRoundTrip() = inDirectory { dir ->
        val source = File(dir, "source").apply { writeText("敏感备份") }
        val first = File(dir, "first")
        val second = File(dir, "second")
        BackupCrypto.encrypt(source, first, "password")
        BackupCrypto.encrypt(source, second, "password")
        assertFalse(first.readBytes().contentEquals(second.readBytes()))
        assertTrue(BackupCrypto.isEncrypted(first))
        val restored = File(dir, "restored")
        BackupCrypto.decrypt(first, restored, "password")
        assertEquals(source.readText(), restored.readText())
    }

    @Test fun wrongPasswordTamperTruncationAndBoundsNeverPublish() = inDirectory { dir ->
        val source = File(dir, "source").apply { writeText("secret") }
        val encrypted = File(dir, "encrypted")
        BackupCrypto.encrypt(source, encrypted, "password")
        val valid = encrypted.readBytes()
        val mutations = listOf(
            valid to "wrong", valid.copyOf(valid.size - 1) to "password",
            valid.clone().apply { this[lastIndex] = (this[lastIndex].toInt() xor 1).toByte() } to "password",
            valid.clone().apply { this[10] = (this[10].toInt() xor 1).toByte() } to "password",
            valid.clone().apply { ByteBuffer.wrap(this, 5, 4).putInt(99999) } to "password",
            valid.clone().apply { ByteBuffer.wrap(this, 5, 4).putInt(2000001) } to "password"
        )
        mutations.forEach { (bytes, password) ->
            encrypted.writeBytes(bytes)
            val output = File(dir, "output")
            assertThrows(Exception::class.java) { BackupCrypto.decrypt(encrypted, output, password) }
            assertFalse(output.exists())
            assertFalse(dir.listFiles()!!.any { it.name.endsWith(".partial") })
        }
    }

    @Test fun failurePreservesExistingDestinationAndTruncatedHeaderIsRejected() = inDirectory { dir ->
        val source = File(dir, "source").apply { writeText("private") }
        val encrypted = File(dir, "encrypted")
        BackupCrypto.encrypt(source, encrypted, "password")
        val valid = encrypted.readBytes()
        val output = File(dir, "output").apply { writeText("existing") }
        listOf(5, 8, 20, 36).forEach { length ->
            encrypted.writeBytes(valid.copyOf(length))
            assertTrue(BackupCrypto.isEncrypted(encrypted))
            assertThrows(Exception::class.java) { BackupCrypto.decrypt(encrypted, output, "password") }
            assertEquals("existing", output.readText())
            assertFalse(dir.listFiles()!!.any { it.name.endsWith(".partial") })
        }
    }

    @Test fun legacyLgbk1IsReadOnlyCompatible() = inDirectory { dir ->
        val iv = ByteArray(12) { it.toByte() }
        val key = MessageDigest.getInstance("SHA-256").digest("password".toByteArray())
        val cipher = Cipher.getInstance("AES/GCM/NoPadding").apply {
            init(Cipher.ENCRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(128, iv))
        }
        val old = File(dir, "old").apply {
            writeBytes("LGBK1".toByteArray() + iv + cipher.doFinal("legacy".toByteArray()))
        }
        val output = File(dir, "output")
        BackupCrypto.decrypt(old, output, "password")
        assertEquals("legacy", output.readText())
    }

    @Test fun kdfBoundsAcceptOnlyAuthenticatedHeaders() = inDirectory { dir ->
        listOf(100_000, 2_000_000).forEach { iterations ->
            val salt = ByteArray(16) { it.toByte() }
            val iv = ByteArray(12) { (it + 1).toByte() }
            val header = "LGBK2".toByteArray() + ByteBuffer.allocate(4).putInt(iterations).array() + salt + iv
            val spec = javax.crypto.spec.PBEKeySpec("password".toCharArray(), salt, iterations, 256)
            val key = javax.crypto.SecretKeyFactory.getInstance("PBKDF2WithHmacSHA1").generateSecret(spec).encoded
            spec.clearPassword()
            val cipher = Cipher.getInstance("AES/GCM/NoPadding").apply {
                init(Cipher.ENCRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(128, iv))
                updateAAD(header)
            }
            val input = File(dir, "input").apply { writeBytes(header + cipher.doFinal("bounds".toByteArray())) }
            val output = File(dir, "output-$iterations")
            BackupCrypto.decrypt(input, output, "password")
            assertEquals("bounds", output.readText())
        }
    }

    @Test fun cancellationCleansOutput() = inDirectory { dir ->
        val source = File(dir, "source").apply { writeText("secret") }
        val encrypted = File(dir, "encrypted")
        BackupCrypto.encrypt(source, encrypted, "password")
        val output = File(dir, "output")
        var checks = 0
        assertThrows(CancellationException::class.java) {
            BackupCrypto.decrypt(encrypted, output, "password") {
                if (++checks >= 6) throw CancellationException("cancelled")
            }
        }
        assertFalse(output.exists())
        assertFalse(dir.listFiles()!!.any { it.name.endsWith(".partial") })
    }
}
