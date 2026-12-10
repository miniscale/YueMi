package io.legado.app.help

import android.content.Context
import android.content.SharedPreferences
import androidx.preference.PreferenceManager
import io.legado.app.help.config.AppConfig
import io.legado.app.help.config.LocalConfig
import io.legado.app.help.storage.Backup
import io.legado.app.help.storage.BackupManifest
import io.legado.app.help.storage.BackupCrypto
import io.legado.app.lib.webdav.Authorization
import io.legado.app.lib.webdav.WebDav
import io.legado.app.lib.webdav.WebDavException
import io.legado.app.utils.NetworkUtils
import io.mockk.*
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import splitties.init.appCtx
import java.io.File

class AppWebDavEncryptionTest {
    @get:Rule val folder = TemporaryFolder()
    private val context = mockk<Context>(relaxed = true)
    private val prefs = mockk<SharedPreferences>(relaxed = true)
    private var originalConfig: Any? = null

    private fun connectionConfigField() = AppWebDav::class.java.getDeclaredField("connectionConfig")
        .apply { isAccessible = true }

    private fun newTestConfig(): Any {
        val configType = connectionConfigField().type
        val constructor = configType.declaredConstructors.single { it.parameterTypes.size == 3 }
            .apply { isAccessible = true }
        return constructor.newInstance("https://dav.jianguoyun.com/dav/", Authorization("test", "test"), null)
    }

    @Before fun setUp() {
        mockkStatic("splitties.init.AppCtxKt")
        every { appCtx } returns context
        every { context.filesDir } returns folder.root
        every { context.getExternalFilesDir(any()) } returns folder.root
        every { context.getSharedPreferences(any(), Context.MODE_PRIVATE) } returns prefs
        mockkStatic(PreferenceManager::class)
        every { PreferenceManager.getDefaultSharedPreferences(context) } returns prefs
        every { prefs.getString(any(), any()) } returns null
        mockkObject(AppConfig, LocalConfig, NetworkUtils)
        every { NetworkUtils.isAvailable() } returns true
        every { AppConfig.backupEncrypt } returns true
        every { AppConfig.backupKeepCount } returns 0
        every { AppConfig.webDavDir } returns null
        every { AppConfig.webDavDeviceName } returns null
        // 初始化时账号为空，避免真实网络访问；测试随后注入完整的已认证连接快照。
        originalConfig = connectionConfigField().get(AppWebDav)
        connectionConfigField().set(AppWebDav, newTestConfig())
        mockkObject(Backup)
        every { Backup.backupPath } returns folder.root.path
        every { Backup.zipFilePath } returns File(folder.root, "input.zip").path
        File(Backup.zipFilePath).writeText("backup payload")
        File(folder.root, BackupManifest.FILE_NAME).writeText("{}")
        mockkConstructor(WebDav::class)
        coEvery { anyConstructed<WebDav>().listFiles() } returns emptyList()
    }

    @After fun tearDown() {
        connectionConfigField().set(AppWebDav, originalConfig)
        unmockkAll()
    }

    @Test fun missingPasswordsRejectBothArchiveAndManifestUpload() = runTest {
        listOf(null, "", " \t\n").forEach { password ->
            every { LocalConfig.password } returns password
            val failure = try {
                Backup.uploadWebDavArchive("backup-test.zip", File(Backup.zipFilePath),
                    BackupManifest.read(File(folder.root, BackupManifest.FILE_NAME)))
                null
            } catch (error: WebDavException) {
                error
            }
            assertNotNull(failure)
            assertTrue(failure!!.message.orEmpty().contains("密码"))
        }
        coVerify(exactly = 0) { anyConstructed<WebDav>().upload(any<File>(), any()) }
        coVerify(exactly = 0) { anyConstructed<WebDav>().upload(any<ByteArray>(), any()) }
    }

    @Test fun configuredPasswordUploadsEncryptedArchiveAndManifest() = runTest {
        every { LocalConfig.password } returns "test-password"
        var uploaded: ByteArray? = null
        coEvery { anyConstructed<WebDav>().upload(any<File>(), any()) } answers {
            uploaded = firstArg<File>().readBytes()
        }
        coEvery { anyConstructed<WebDav>().upload(any<ByteArray>(), any()) } just Runs
        Backup.uploadWebDavArchive("backup-test.zip", File(Backup.zipFilePath),
                    BackupManifest.read(File(folder.root, BackupManifest.FILE_NAME)))
        assertEquals("LGBK2", uploaded!!.take(5).toByteArray().toString(Charsets.UTF_8))
        assertArrayEquals(
            File(Backup.zipFilePath).readBytes(),
            BackupCrypto.decryptBytes(uploaded!!, "test-password")
        )
        coVerify(exactly = 1) { anyConstructed<WebDav>().upload(any<ByteArray>(), any()) }
        assertFalse(File("${Backup.zipFilePath}.enc").exists())
    }

    @Test fun uploadFailureStillDeletesEncryptedTemporaryFile() = runTest {
        every { LocalConfig.password } returns "test-password"
        coEvery { anyConstructed<WebDav>().upload(any<File>(), any()) } throws WebDavException("upload failed")
        try {
            Backup.uploadWebDavArchive("backup-test.zip", File(Backup.zipFilePath), null)
            fail("Upload failure must propagate")
        } catch (_: WebDavException) {
            assertFalse(File("${Backup.zipFilePath}.enc").exists())
            assertTrue(File(Backup.zipFilePath).exists())
        }
    }

    @Test fun offlineSkipsEncryptionAndRetainsOutcome() = runTest {
        every { NetworkUtils.isAvailable() } returns false
        every { LocalConfig.password } returns null
        assertEquals(WebDavBackupOutcome.Offline,
            Backup.uploadWebDavArchive("backup-test.zip", File(Backup.zipFilePath), null))
        coVerify(exactly = 0) { anyConstructed<WebDav>().upload(any<File>(), any()) }
    }

    @Test fun disabledEncryptionKeepsExplicitPlaintextUpload() = runTest {
        every { AppConfig.backupEncrypt } returns false
        every { LocalConfig.password } returns null
        var uploaded: ByteArray? = null
        coEvery { anyConstructed<WebDav>().upload(any<File>(), any()) } answers {
            uploaded = firstArg<File>().readBytes()
        }
        coEvery { anyConstructed<WebDav>().upload(any<ByteArray>(), any()) } just Runs
        Backup.uploadWebDavArchive("backup-test.zip", File(Backup.zipFilePath),
                    BackupManifest.read(File(folder.root, BackupManifest.FILE_NAME)))
        assertArrayEquals(File(Backup.zipFilePath).readBytes(), uploaded)
    }
}
