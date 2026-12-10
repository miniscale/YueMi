package io.legado.app.help.storage

import android.content.Context
import android.content.SharedPreferences
import android.net.Uri
import io.legado.app.constant.AppLog
import io.legado.app.help.config.LocalConfig
import io.legado.app.utils.compress.ZipUtils
import io.mockk.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import splitties.init.appCtx
import java.io.File

class RestoreInputFailureTest {
    @get:Rule val folder = TemporaryFolder()
    private val context = mockk<Context>(relaxed = true)
    private val uri = mockk<Uri>(relaxed = true)

    @Before fun setUp() {
        mockkStatic("splitties.init.AppCtxKt")
        every { appCtx } returns context
        every { context.filesDir } returns folder.root
        every { context.getExternalFilesDir(any()) } returns folder.root
        every { context.getSharedPreferences(any(), Context.MODE_PRIVATE) } returns mockk<SharedPreferences>(relaxed = true)
        mockkObject(Backup, LocalConfig, BackupInfoHelper, AppLog, ZipUtils, Restore)
        every { Backup.backupPath } returns File(folder.root, "work").path
        every { Backup.zipFilePath } returns File(folder.root, "input.zip").path
        every { BackupInfoHelper.getDisplayName("unzipBackup") } returns "解压备份"
        every { LocalConfig.password } returns null
        every { AppLog.put(any(), any(), any(), any(), any()) } just Runs
        coEvery { Restore.restoreLocked(any(), any(), any()) } returns RestoreResult(emptyList())
        every { uri.scheme } returns "file"
        every { uri.path } returns File(folder.root, "missing.zip").path
    }

    @After fun tearDown() = unmockkAll()

    @Test fun copyFailureIsVisibleExactlyOnceAndDoesNotRestore() = runTest {
        Restore.restore(context, uri, RestorePolicy.Merge)
        assertInputFailure("missing.zip")
    }

    @Test fun encryptedBackupWithoutPasswordIsVisibleAndDoesNotRestore() = runTest {
        val plain = folder.newFile("plain.zip").apply { writeText("backup payload") }
        val encrypted = File(folder.root, "encrypted.zip")
        BackupCrypto.encrypt(plain, encrypted, "test-password")
        every { uri.path } returns encrypted.path
        Restore.restore(context, uri, RestorePolicy.Merge)
        assertInputFailure("请先设置备份密码")
    }

    @Test fun wrongPasswordIsVisibleAndDoesNotRestore() = runTest {
        val plain = folder.newFile("plain.zip").apply { writeText("backup payload") }
        val encrypted = File(folder.root, "encrypted.zip")
        BackupCrypto.encrypt(plain, encrypted, "test-password")
        every { uri.path } returns encrypted.path
        every { LocalConfig.password } returns "wrong-password"
        Restore.restore(context, uri, RestorePolicy.Merge)
        assertInputFailure("")
    }

    @Test fun unzipFailureIsVisibleAndDoesNotRestore() = runTest {
        val source = folder.newFile("broken.zip").apply { writeText("broken archive") }
        every { uri.path } returns source.path
        every { ZipUtils.unZipToPath(any<File>(), any<String>(), any<ZipUtils.ExtractionLimits>(), any(), any()) } throws IllegalStateException("bad zip")
        Restore.restore(context, uri, RestorePolicy.Merge)
        assertInputFailure("bad zip")
    }

    @Test fun cancellationIsRethrownWithoutFailureNoticeOrRestore() = runTest {
        val cancellation = CancellationException("cancel restore")
        val caught = try {
            Restore.restore(context, uri, RestorePolicy.Merge) { throw cancellation }
            null
        } catch (error: CancellationException) {
            error
        }
        assertSame(cancellation, caught)
        verify(exactly = 0) { AppLog.put(any(), any(), any(), any(), any()) }
        coVerify(exactly = 0) { Restore.restoreLocked(any(), any(), any()) }
    }

    @Test fun cancelledExtractionDeletesEntireStagingAndInputFiles() = runTest {
        val source = folder.newFile("valid.zip").apply { writeText("plain payload") }
        every { uri.path } returns source.path
        every { ZipUtils.unZipToPath(any<File>(), any<String>(), any<ZipUtils.ExtractionLimits>(), any(), any()) } answers {
            File(Backup.backupPath).mkdirs()
            File(Backup.backupPath, "already-extracted").writeText("partial")
            throw CancellationException("cancel extraction")
        }
        try {
            Restore.prepareRestore(context, uri)
            fail("Cancellation must propagate")
        } catch (_: CancellationException) {
            assertFalse(File(Backup.backupPath).exists())
            assertFalse(File(Backup.zipFilePath).exists())
            assertFalse(File("${Backup.zipFilePath}.dec").exists())
        }
    }

    private fun assertInputFailure(reason: String) {
        verify(exactly = 1) {
            AppLog.put(match { it.orEmpty().contains("复制解压文件出错") && it.orEmpty().contains(reason) }, any(), true, any(), any())
        }
        verify(exactly = 1) { AppLog.put(any(), any(), any(), any(), any()) }
        coVerify(exactly = 0) { Restore.restoreLocked(any(), any(), any()) }
    }
}
