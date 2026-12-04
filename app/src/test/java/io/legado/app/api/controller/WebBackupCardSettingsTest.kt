package io.legado.app.api.controller

import android.content.SharedPreferences
import io.legado.app.help.config.NativeReviewCardSettings
import io.legado.app.model.NativeReviewCardTemplate
import io.legado.app.model.NativeReviewCardTypography
import io.mockk.*
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test

class WebBackupCardSettingsTest {
    private val editor = mockk<SharedPreferences.Editor>(relaxed = true)
    private val source = NativeReviewCardSettings.Snapshot(
        revision = 7,
        showTypes = setOf("authorSay"),
        convertLegacySvg = false,
        template = NativeReviewCardTemplate.Config(paddingEm = 1.1f),
        typography = NativeReviewCardTypography.Config().withStyle(
            NativeReviewCardTypography.Item.AUTHOR_SAY_BODY,
            NativeReviewCardTypography.Style(21.5f, 1.4f, 11.5f),
        ),
    )

    @Before fun setUp() {
        mockkObject(NativeReviewCardSettings)
        every { NativeReviewCardSettings.retryLoad() } returns source
        every { NativeReviewCardSettings.loadError() } returns null
        every { editor.commit() } returns true
    }

    @After fun tearDown() = unmockkAll()

    @Test fun webConfigPayloadRestoresAllPersonalFields() {
        val payload = slot<String>()
        every { editor.putString(NativeReviewCardSettings.BACKUP_KEY, capture(payload)) } returns editor
        BackupController.commitMainConfigBackup(editor)
        val before = NativeReviewCardSettings.Snapshot(revision = 12)
        var disk = before.toJson()
        val target = NativeReviewCardSettings.Store({ disk }, { disk = it }, { error("不应迁移") })
        assertTrue(target.restoreBackup(payload.captured) is NativeReviewCardSettings.ApplyResult.Success)
        assertEquals(source.copy(revision = 13), target.current())
        verifyOrder {
            NativeReviewCardSettings.retryLoad()
            NativeReviewCardSettings.loadError()
            editor.putString(NativeReviewCardSettings.BACKUP_KEY, any())
            editor.commit()
        }
    }

    @Test fun unreadableSnapshotDoesNotCommitFallback() {
        every { NativeReviewCardSettings.loadError() } returns "disk error"
        assertThrows(IllegalStateException::class.java) { BackupController.commitMainConfigBackup(editor) }
        verify(exactly = 0) { editor.commit() }
        verify(exactly = 0) { editor.putString(any(), any()) }
    }

    @Test fun failedCommitAbortsBackup() {
        every { editor.commit() } returns false
        val failure = assertThrows(IllegalStateException::class.java) {
            BackupController.commitMainConfigBackup(editor)
        }
        assertEquals("应用配置备份写入失败", failure.message)
    }
}
