package io.legado.app.help

import android.content.Context
import android.content.SharedPreferences
import androidx.preference.PreferenceManager
import io.legado.app.constant.PreferKey
import io.legado.app.help.config.AppConfig
import io.legado.app.lib.webdav.WebDav
import io.legado.app.lib.webdav.WebDavFile
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkConstructor
import io.mockk.mockkObject
import io.mockk.mockkStatic
import io.mockk.unmockkAll
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import splitties.init.appCtx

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

    private fun backupFile(name: String, modified: Long): WebDavFile = mockk {
        every { displayName } returns name
        every { lastModify } returns modified
    }
}
