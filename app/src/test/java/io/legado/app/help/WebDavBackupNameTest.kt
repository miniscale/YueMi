package io.legado.app.help

import android.content.Context
import android.content.SharedPreferences
import androidx.preference.PreferenceManager
import io.legado.app.constant.AppLog
import io.legado.app.constant.PreferKey
import io.legado.app.help.config.AppConfig
import io.legado.app.help.storage.BackupManifest
import io.legado.app.lib.webdav.WebDav
import io.legado.app.lib.webdav.WebDavFile
import io.legado.app.utils.GSON
import io.legado.app.utils.NetworkUtils
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkConstructor
import io.mockk.mockkObject
import io.mockk.mockkStatic
import io.mockk.unmockkAll
import io.mockk.verify
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import splitties.init.appCtx
import java.io.File

class WebDavBackupNameTest {

    private val context = mockk<Context>(relaxed = true)
    private val prefs = mockk<SharedPreferences>(relaxed = true)
    private var originalConfig: Any? = null

    @Before
    fun setUp() {
        mockkStatic("splitties.init.AppCtxKt")
        every { appCtx } returns context
        every { context.getSharedPreferences(any(), Context.MODE_PRIVATE) } returns prefs
        mockkStatic(PreferenceManager::class)
        every { PreferenceManager.getDefaultSharedPreferences(context) } returns prefs
        every { prefs.getString(any(), any()) } returns null
        mockkObject(AppConfig)
        every { AppConfig.webDavDir } returns null
        originalConfig = AppWebDav::class.java.getDeclaredField("connectionConfig")
            .apply { isAccessible = true }.get(AppWebDav)
        every { prefs.getString(PreferKey.webDavAccount, any()) } returns "account"
        every { prefs.getString(PreferKey.webDavPassword, any()) } returns "password"
        mockkConstructor(WebDav::class)
        coEvery { anyConstructed<WebDav>().check() } returns true
        coEvery { anyConstructed<WebDav>().makeAsDir() } returns true
    }

    @After
    fun tearDown() {
        AppWebDav::class.java.getDeclaredField("connectionConfig").apply { isAccessible = true }
            .set(AppWebDav, originalConfig)
        unmockkAll()
    }

    @Test
    fun backupArchiveNamesIncludeOnlyZipPackages() {
        assertTrue(isBackupArchiveName("backup-20261218.zip"))
        assertTrue(isBackupArchiveName("backup-latest-device.zip"))
        assertFalse(isBackupArchiveName("backup-20261218.zip.manifest.json"))
        assertFalse(isBackupArchiveName("backup-notes.txt"))
        assertFalse(isBackupArchiveName("notes-backup.zip"))
    }

    @Test
    fun deviceFilterMatchesWholeNameAfterLegacyDateTimestampOrLatest() {
        val prefixes = listOf(
            "backup2026-12-18", "backup20261218", "backup20261218123456",
            "backup-20261218-123456", "backup-latest", "backup-1"
        )
        for (prefix in prefixes) {
            val archive = "$prefix-home-reader.zip"
            assertTrue(archive, isBackupArchiveForDevice(archive, "home-reader"))
            assertFalse(archive, isBackupArchiveForDevice(archive, "reader"))
            assertFalse(archive, isBackupArchiveForDevice(archive, "home"))
            assertFalse(archive, isBackupArchiveForDevice("$prefix-reader2.zip", "reader"))
            assertFalse(archive, isBackupArchiveForDevice("$archive.manifest.json", "home-reader"))
        }
        assertTrue(isBackupArchiveForDevice("backup-latest-home_reader.zip", "home/reader"))
        assertFalse(isBackupArchiveForDevice("backup-20261218-123456.zip", "123456"))
        assertFalse(isBackupArchiveForDevice("backup-20261218-123456-reader.zip", "123456-reader"))
        assertTrue(isBackupArchiveForDevice("backup.zip", null))
        assertTrue(isBackupArchiveForDevice("backup-1-reader.zip", " "))
    }

    @Test
    fun getBackupNamesExcludesSidecarsAndNonZipFilesAndHandlesEmptyList() = runTest {
        AppWebDav.upConfig()
        val files = listOf(
            backupFile("backup-2.zip", 300L),
            backupFile("backup-10.zip.manifest.json", 500L),
            backupFile("backup-notes.txt", 600L),
            backupFile("notes-backup.zip", 700L),
            backupFile("backup-10.zip", 200L),
            backupFile("backup-1.zip", 100L)
        )
        coEvery { anyConstructed<WebDav>().listFiles() } returnsMany listOf(files, emptyList())

        assertEquals(
            listOf("backup-10.zip", "backup-2.zip", "backup-1.zip"),
            AppWebDav.getBackupNames()
        )
        assertTrue(AppWebDav.getBackupNames().isEmpty())
        coVerify(exactly = 2) { anyConstructed<WebDav>().listFiles() }
    }

    @Test
    fun lastBackUpSelectsZipByModificationTimeAndHandlesEmptyList() = runTest {
        AppWebDav.upConfig()
        val newestZip = backupFile("backup-2.zip", 300L)
        val files = listOf(
            backupFile("backup-10.zip", 200L),
            backupFile("backup-2.zip.manifest.json", 500L),
            newestZip,
            backupFile("backup-notes.txt", 600L),
            backupFile("notes-backup.zip", 700L),
            backupFile("backup-1.zip", 100L)
        )
        coEvery { anyConstructed<WebDav>().listFiles() } returnsMany listOf(files, emptyList())

        assertSame(newestZip, AppWebDav.lastBackUp().getOrThrow())
        assertNull(AppWebDav.lastBackUp().getOrThrow())
        coVerify(exactly = 2) { anyConstructed<WebDav>().listFiles() }
    }

    @Test
    fun autoCheckOnlyLogsRealFailuresAndRethrowsCancellation() = runTest {
        AppWebDav.upConfig()
        mockkObject(AppLog)
        every { AppLog.put(any(), any(), any(), any(), any()) } returns Unit
        coEvery { anyConstructed<WebDav>().listFiles() } returns emptyList()
        assertNull(AppWebDav.latestBackupForAutoCheck())
        verify(exactly = 0) { AppLog.put(any(), any(), any(), any(), any()) }

        coEvery { anyConstructed<WebDav>().listFiles() } throws java.io.IOException("private detail")
        assertNull(AppWebDav.latestBackupForAutoCheck())
        verify(exactly = 1) { AppLog.put("自动检查云端备份失败（IOException）") }

        val cancelled = CancellationException("stop")
        coEvery { anyConstructed<WebDav>().listFiles() } throws cancelled
        val result = runCatching { AppWebDav.latestBackupForAutoCheck() }
        assertSame(cancelled, result.exceptionOrNull())
        verify(exactly = 1) { AppLog.put(any(), any(), any(), any(), any()) }
    }

    @Test
    fun orphanManifestCannotSkipUploadOrDisplaceLegacyZip() = runTest {
        prepareUpload(keep = 2)
        val before = listOf(
            backupFile("backup-1-reader.zip", 100),
            backupFile("backup-2-reader.zip.manifest.json", 900),
            backupFile("backup-3-reader.zip", 800, directory = true),
            backupFile("backup-3-reader.zip.manifest.json", 801),
            backupFile("backup-other.zip", 700),
            backupFile("backup-other.zip.manifest.json", 701),
        )
        val after = before + listOf(
            backupFile("backup-4-reader.zip", 400),
            backupFile("backup-4-reader.zip.manifest.json", 401),
        )
        coEvery { anyConstructed<WebDav>().listFiles() } returnsMany listOf(before, after)

        assertEquals(WebDavBackupOutcome.Uploaded, upload())
        coVerify(exactly = 0) { anyConstructed<WebDav>().download() }
        coVerify(exactly = 1) { anyConstructed<WebDav>().upload(any<File>(), any()) }
        coVerify(exactly = 1) { anyConstructed<WebDav>().upload(any<ByteArray>(), any()) }
        coVerify(exactly = 0) { anyConstructed<WebDav>().delete() }
    }

    @Test
    fun similarDevicesCannotSkipUploadOrConsumeRetentionSlots() = runTest {
        prepareUpload(keep = 1)
        val before = listOf(
            backupFile("backup-20261218-123456-reader2.zip", 500),
            backupFile("backup-20261218-123456-reader2.zip.manifest.json", 501),
            backupFile("backup2026-12-18-home-reader.zip", 100),
        )
        val after = before + backupFile("backup-4-reader.zip", 400)
        coEvery { anyConstructed<WebDav>().listFiles() } returnsMany listOf(before, after)

        assertEquals(WebDavBackupOutcome.Uploaded, upload())
        coVerify(exactly = 0) { anyConstructed<WebDav>().download() }
        coVerify(exactly = 0) { anyConstructed<WebDav>().delete() }
    }

    @Test
    fun matchingManifestWithItsArchiveStillSkipsUpload() = runTest {
        prepareUpload(keep = 1)
        coEvery { anyConstructed<WebDav>().listFiles() } returns listOf(
            backupFile("backup-latest-reader.zip.manifest.json", 301),
            backupFile("backup-latest-reader.zip", 300),
        )

        assertEquals(WebDavBackupOutcome.AlreadyPresent, upload())
        coVerify(exactly = 1) { anyConstructed<WebDav>().download() }
        coVerify(exactly = 0) { anyConstructed<WebDav>().upload(any<File>(), any()) }
    }

    @Test
    fun cleanupExpiresArchiveAndSidecarTogetherButNotFixedName() = runTest {
        prepareUpload(keep = 1)
        coEvery { anyConstructed<WebDav>().listFiles() } returns listOf(
            backupFile("backup-latest-reader.zip", 100),
            backupFile("backup-latest-reader.zip.manifest.json", 101),
            backupFile("backup-1-reader.zip", 200),
            backupFile("backup-1-reader.zip.manifest.json", 201),
            backupFile("backup-4-reader.zip", 400),
        )

        assertEquals(WebDavBackupOutcome.Uploaded, upload(manifest = null))
        coVerify(exactly = 2) { anyConstructed<WebDav>().delete() }
    }

    @Test
    fun cancelledManifestLookupDoesNotFallBackToUpload() = runTest {
        prepareUpload(keep = 0)
        coEvery { anyConstructed<WebDav>().listFiles() } throws CancellationException("停止")

        assertTrue(runCatching { upload() }.exceptionOrNull() is CancellationException)
        coVerify(exactly = 0) { anyConstructed<WebDav>().upload(any<File>(), any()) }
    }

    private suspend fun prepareUpload(keep: Int) {
        AppWebDav.upConfig()
        mockkObject(NetworkUtils, AppLog)
        every { NetworkUtils.isAvailable() } returns true
        every { AppLog.put(any(), any(), any(), any(), any()) } returns Unit
        every { AppConfig.webDavDeviceName } returns "reader"
        every { AppConfig.backupKeepCount } returns keep
        coEvery { anyConstructed<WebDav>().download() } returns GSON.toJson(BackupManifest()).toByteArray()
        coEvery { anyConstructed<WebDav>().upload(any<File>(), any()) } returns Unit
        coEvery { anyConstructed<WebDav>().upload(any<ByteArray>(), any()) } returns Unit
        coEvery { anyConstructed<WebDav>().delete() } returns true
    }

    private suspend fun upload(manifest: BackupManifest? = BackupManifest()) =
        AppWebDav.backUpWebDav("backup-4-reader.zip", File("archive.zip"), manifest)

    private fun backupFile(name: String, modified: Long, directory: Boolean = false): WebDavFile = mockk {
        every { displayName } returns name
        every { lastModify } returns modified
        every { isDir } returns directory
    }
}
