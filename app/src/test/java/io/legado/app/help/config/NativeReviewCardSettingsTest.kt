package io.legado.app.help.config

import io.legado.app.model.NativeReviewCardTemplate
import io.legado.app.model.NativeReviewCardTypography
import org.junit.Assert.*
import org.junit.Test

class NativeReviewCardSettingsTest {
    @Test fun snapshotRoundTripPreservesPersonalPreferences() {
        val value = NativeReviewCardSettings.Snapshot(revision = 7, showTypes = setOf("authorSay"), convertLegacySvg = false)
        assertEquals(value, NativeReviewCardSettings.decode(value.toJson()))
    }

    @Test fun rejectsUnknownVersionAndUnknownType() {
        val json = NativeReviewCardSettings.Snapshot().toJson()
        assertNull(NativeReviewCardSettings.decode(json.replace("\"v\":1", "\"v\":2")))
        assertNull(NativeReviewCardSettings.decode(json.replace("godReview", "unknown")))
    }

    @Test fun migrationRunsOnceAndLaterLegacyChangesCannotOverwriteIt() {
        var disk: String? = null
        var reads = 0
        var writes = 0
        var legacy = NativeReviewCardSettings.Snapshot(convertLegacySvg = false, legacyTextSize = 23)
        val store = NativeReviewCardSettings.Store(
            read = { disk },
            write = { disk = it; writes++ },
            legacy = { reads++; legacy },
        )
        val first = store.current()
        assertEquals(1L, first.revision)
        legacy = legacy.copy(convertLegacySvg = true, legacyTextSize = 16)
        assertEquals(first, store.current())
        assertEquals(1, reads)
        assertEquals(1, writes)
        val reopened = NativeReviewCardSettings.Store({ disk }, { fail("must not write") }, { fail("must not migrate"); legacy })
        assertEquals(first, reopened.current())
    }

    @Test fun failedMigrationReturnsTransientFallbackAndRetriesWithoutCompletionMarker() {
        var writes = 0
        val store = NativeReviewCardSettings.Store(
            read = { null },
            write = { if (++writes == 1) error("disk full") },
            legacy = { NativeReviewCardSettings.Snapshot(convertLegacySvg = false) },
        )
        assertEquals(0L, store.current().revision)
        assertFalse(store.current().convertLegacySvg)
        assertNotNull(store.loadError)
        assertEquals(1, writes)
        assertEquals(1L, store.retryLoad().revision)
        assertNull(store.loadError)
        assertEquals(2, writes)
    }

    @Test fun staleRevisionAndWriteFailureDoNotPublishDraft() {
        val before = NativeReviewCardSettings.Snapshot(revision = 9)
        var rejectWrite = false
        var disk = before.toJson()
        var writes = 0
        val store = NativeReviewCardSettings.Store(
            read = { disk },
            write = { if (rejectWrite) error("disk full"); disk = it; writes++ },
            legacy = { error("must not migrate") },
        )
        assertTrue(store.apply(8, before.copy(showTypes = emptySet())) is NativeReviewCardSettings.ApplyResult.Conflict)
        assertEquals(0, writes)
        rejectWrite = true
        assertTrue(store.apply(9, before.copy(showTypes = emptySet())) is NativeReviewCardSettings.ApplyResult.Failure)
        assertEquals(before, store.current())
        assertEquals(before.toJson(), disk)
        rejectWrite = false
        assertTrue(store.apply(9, before.copy(showTypes = emptySet())) is NativeReviewCardSettings.ApplyResult.Success)
        assertEquals(10L, store.current().revision)
    }

    @Test fun corruptSnapshotIsNeverOverwrittenByLegacyMigration() {
        var writes = 0
        val store = NativeReviewCardSettings.Store({ "{broken" }, { writes++ }, { NativeReviewCardSettings.Snapshot() })
        assertEquals(0L, store.current().revision)
        assertTrue(store.apply(0, NativeReviewCardSettings.Snapshot()) is NativeReviewCardSettings.ApplyResult.Failure)
        assertEquals(0, writes)
    }

    @Test fun duplicateNestedFieldsAreRejected() {
        val json = NativeReviewCardSettings.Snapshot().toJson()
        assertNull(NativeReviewCardSettings.decode(json.replace("\"paddingEm\":0.75", "\"paddingEm\":0.75,\"paddingEm\":1")))
    }

    @Test fun styleReplacementKeepsPersonalSettings() {
        val before = NativeReviewCardSettings.Snapshot(showTypes = emptySet(), convertLegacySvg = false)
        val after = before.withStyle(NativeReviewCardTemplate.Config(paddingEm = 2f), "theme")
        assertEquals(before.showTypes, after.showTypes)
        assertEquals(before.typography, after.typography)
        assertEquals(before.convertLegacySvg, after.convertLegacySvg)
        assertEquals(2f, after.template.paddingEm)
    }

    @Test fun oldBackupAndDraftSnapshotRetainZeroParagraphSpacing() {
        val current = NativeReviewCardSettings.Snapshot()
        val v2 = current.toJson()
        val oldTypography = current.typography.toJson()
            .replace(",\"paragraphSpacingDp\":0.0", "")
            .replaceFirst("\"v\":2", "\"v\":1")
        val oldSnapshot = v2.replace(current.typography.toJson(), oldTypography)
        val migrated = requireNotNull(NativeReviewCardSettings.decode(oldSnapshot))
        assertTrue(migrated.typography.styles.values.all { it.paragraphSpacingDp == 0f })
        val restoredDraft = requireNotNull(NativeReviewCardSettings.decode(migrated.toJson()))
        assertEquals(migrated.typography, restoredDraft.typography)
    }

    @Test fun completeBackupRestoresPersonalItemsAndAdvancesLocalRevision() {
        val before = NativeReviewCardSettings.Snapshot(revision = 12)
        var disk = before.toJson()
        val store = NativeReviewCardSettings.Store({ disk }, { disk = it }, { error("must not migrate") })
        val restored = before.copy(
            revision = 300,
            showTypes = setOf("authorSay"),
            convertLegacySvg = false,
            template = NativeReviewCardTemplate.Config(paddingEm = 1.1f),
            typography = before.typography.withStyle(
                NativeReviewCardTypography.Item.AUTHOR_SAY_BODY,
                NativeReviewCardTypography.Style(21.5f, 1.4f, 11.5f),
            ),
            styleSource = "personal-backup",
        )
        assertTrue(store.restoreBackup(restored.toJson()) is NativeReviewCardSettings.ApplyResult.Success)
        val expected = restored.copy(revision = 13)
        assertEquals(expected, store.current())
        assertEquals(expected, NativeReviewCardSettings.decode(disk))
        assertTrue(store.apply(12, before) is NativeReviewCardSettings.ApplyResult.Conflict)
        val reopened = NativeReviewCardSettings.Store({ disk }, { fail("must not write") }, { error("must not migrate") })
        assertEquals(expected, reopened.current())
    }

    @Test fun invalidBackupDoesNotReadMigrateOrWriteCurrentSettings() {
        var ioCalls = 0
        val store = NativeReviewCardSettings.Store(
            { ioCalls++; null }, { ioCalls++ }, { ioCalls++; NativeReviewCardSettings.Snapshot() },
        )
        assertTrue(store.restoreBackup("{broken") is NativeReviewCardSettings.ApplyResult.Failure)
        assertEquals(0, ioCalls)
    }

    @Test fun backupWriteFailureKeepsAppliedSnapshotAndOriginalFile() {
        val before = NativeReviewCardSettings.Snapshot(revision = 9, convertLegacySvg = false)
        val disk = before.toJson()
        val store = NativeReviewCardSettings.Store({ disk }, { error("disk full") }, { error("must not migrate") })
        assertTrue(store.restoreBackup(before.copy(showTypes = emptySet()).toJson()) is NativeReviewCardSettings.ApplyResult.Failure)
        assertEquals(before, store.current())
        assertEquals(before, NativeReviewCardSettings.decode(disk))
    }
}
