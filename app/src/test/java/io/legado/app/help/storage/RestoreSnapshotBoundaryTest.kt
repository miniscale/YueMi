package io.legado.app.help.storage

import android.content.Context
import android.content.SharedPreferences
import io.legado.app.constant.AppLog
import io.legado.app.data.AppDatabase
import io.legado.app.data.appDb
import io.legado.app.help.config.AppConfig
import io.legado.app.model.CacheBook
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
import java.io.IOException

/** 走真实恢复入口，证明保护失败在任何 DAO 写入和缓存关闭之前返回。 */
class RestoreSnapshotBoundaryTest {
    @get:Rule val folder = TemporaryFolder()
    private val context = mockk<Context>(relaxed = true)
    private val database = mockk<AppDatabase>(relaxed = true)

    @Before fun setUp() {
        mockkStatic("splitties.init.AppCtxKt")
        every { appCtx } returns context
        every { context.filesDir } returns folder.root
        every { context.getExternalFilesDir(any()) } returns folder.root
        every { context.getSharedPreferences(any(), Context.MODE_PRIVATE) } returns mockk<SharedPreferences>(relaxed = true)
        mockkStatic("io.legado.app.data.AppDatabaseKt")
        every { appDb } returns database
        mockkObject(AppConfig, Backup, AppLog, CacheBook, BackupInfoHelper)
        every { AppConfig.preRestoreSnapshot } returns true
        every { BackupInfoHelper.getDisplayName(any()) } answers { firstArg() }
        every { AppLog.put(any(), any(), any(), any(), any()) } just Runs
        File(folder.root, "servers.json").writeText("[]")
    }

    @After fun tearDown() = unmockkAll()

    @Test fun replacedBeforeFirstConfirmation() = runTest {
        val digest = Restore.sourceDigest(folder.root)
        File(folder.root, "servers.json").writeText("[{}]")
        val error = runCatching {
            Restore.restorePrepared(folder.root.path, digest, listOf("servers.json"), RestorePolicy.Replace)
        }.exceptionOrNull()
        assertTrue(error?.message.orEmpty().contains("重新选择"))
        coVerify(exactly = 0) { Backup.createSnapshot(any()) }
        verify { database wasNot Called }
    }

    @Test fun exceptionNullAndInvalidArchiveCannotReachOverwrite() = runTest {
        val invalid = folder.newFile("invalid.zip").apply { writeText("invalid zip") }
        for (create in listOf<suspend () -> File?>({ throw IOException("disk full") }, { null }, { invalid })) {
            coEvery { Backup.createSnapshot(any()) } coAnswers { create() }
            val result = Restore.restoreSelected(context, folder.root.path, listOf("servers.json"), RestorePolicy.Replace)
            assertEquals(RestoreStatus.Failed, result.status)
            assertEquals(listOf("preRestoreSnapshot"), result.retryKeys)
            assertNotNull(result.items.single().error)
            assertTrue(result.session!!.snapshotRequired)
        }
        verify { database wasNot Called }
        verify { CacheBook wasNot Called }
    }

    @Test fun cancellationPropagatesWithoutAnyOverwrite() = runTest {
        val cancellation = CancellationException("cancel snapshot")
        coEvery { Backup.createSnapshot(any()) } throws cancellation
        try {
            Restore.restoreSelected(context, folder.root.path, listOf("servers.json"), RestorePolicy.Replace)
            fail("Cancellation must propagate")
        } catch (caught: CancellationException) {
            assertSame(cancellation, caught)
        }
        verify { database wasNot Called }
        verify { CacheBook wasNot Called }
    }
}
