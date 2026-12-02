package io.legado.app.ui.config.review

import io.legado.app.help.config.NativeReviewCardDrafts
import io.legado.app.help.config.NativeReviewCardSettings
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.async
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** 重建后的加载不能插入旧页面已应用配置与失效草稿之间。 */
class NativeReviewCardEditorOperationsTest {
    @Test
    fun recreatedEditorWaitsForOldNonCancellableApplyAndPublishesNewGeneration() = runTest {
        var generation = 7L
        var base = NativeReviewCardSettings.Snapshot(revision = 10)
        val applied = CompletableDeferred<Unit>()
        val finishApply = CompletableDeferred<Unit>()
        val oldApply = launch {
            withContext(NonCancellable) {
                NativeReviewCardEditorOperations.serialized {
                    base = base.copy(revision = 11, showTypes = setOf("authorSay"))
                    applied.complete(Unit)
                    finishApply.await()
                    generation++
                }
            }
        }
        applied.await()
        val recreated = async {
            NativeReviewCardEditorOperations.serialized {
                NativeReviewCardDrafts.Session(generation, NativeReviewCardDrafts.Draft(base))
            }
        }
        runCurrent()
        assertFalse("Load must wait for the old NonCancellable apply", recreated.isCompleted)
        finishApply.complete(Unit)
        oldApply.join()
        val session = recreated.await()
        assertEquals(8L, session.generation)
        assertEquals(11L, session.draft.base.revision)
        val dirty = session.draft.copy(templateText = "{ still editing")
        assertTrue(dirty.isDirty)
        assertEquals("{ still editing", dirty.templateText)
    }

    @Test
    fun importedTemplateStaysInDraftAndPreservesAllPersonalPreferences() {
        val item = io.legado.app.model.NativeReviewCardTypography.Item.AUTHOR_SAY_BODY
        val base = NativeReviewCardSettings.Snapshot(
            revision = 19, showTypes = setOf("chapterSay"), convertLegacySvg = false,
            typography = io.legado.app.model.NativeReviewCardTypography.Config().withStyle(item,
                io.legado.app.model.NativeReviewCardTypography.Style(23.5f, 1.4f)),
        )
        val template = io.legado.app.model.NativeReviewCardTemplate.Config(paddingEm = 1.2f)
        val request = io.legado.app.help.config.NativeReviewCardTemplateImportRequests.Request(template, "pkg-id", "旧包")
        val imported = importedReviewCardDraft(base, "authorSay", request)
        assertEquals(base, imported.base)
        assertEquals(base.showTypes, imported.value.showTypes)
        assertEquals(base.typography, imported.value.typography)
        assertEquals(base.convertLegacySvg, imported.value.convertLegacySvg)
        assertEquals(base.legacyTextSize, imported.value.legacyTextSize)
        assertEquals(19L, imported.value.revision)
        assertEquals(template, imported.value.template)
        assertEquals(template.toJson(), imported.templateText)
        assertEquals("authorSay", imported.selectedType)
        assertTrue(imported.isDirty)
    }

    @Test
    fun recoveryAfterSuccessfulApplyDoesNotResurrectTheOldDirtyRevision() {
        val before = NativeReviewCardSettings.Snapshot(revision = 10)
        val oldDraft = NativeReviewCardDrafts.Draft(before, before.copy(showTypes = setOf("authorSay")), selectedType = "authorSay")
        val applied = oldDraft.value.copy(revision = 11)
        val loaded = NativeReviewCardDrafts.Session(8, NativeReviewCardDrafts.Draft(applied))
        val restored = recoverReviewCardDraft(oldDraft, loaded)
        assertEquals(applied, restored.base)
        assertEquals(applied, restored.value)
        assertEquals("authorSay", restored.selectedType)
        assertFalse(restored.isDirty)
    }

    @Test
    fun invalidatedRecoveryKeepsUnsavedTextInsteadOfSilentlyLoadingAppliedDefaults() {
        val old = NativeReviewCardSettings.Snapshot(revision = 10)
        val restored = NativeReviewCardDrafts.Draft(old, templateText = "{ invalid but important")
        val loaded = NativeReviewCardDrafts.Session(8, NativeReviewCardDrafts.Draft(old.copy(revision = 11)))
        assertEquals(restored, recoverReviewCardDraft(restored, loaded))
        assertEquals(loaded.draft, recoverReviewCardDraft(null, loaded))
    }
}
