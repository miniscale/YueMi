package io.legado.app.ui.config.review

import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import io.legado.app.help.config.NativeReviewCardDrafts
import io.legado.app.help.config.NativeReviewCardSettings
import io.legado.app.help.config.NativeReviewCardTemplateImportRequests
import io.legado.app.model.NativeReviewCardTemplate

/**
 * Serializes editor transactions shared by recreated fragments.
 *
 * Draft generation changes and settings application must be one ordered operation; otherwise an
 * old fragment can invalidate a newly recreated fragment after its load has completed.
 */
internal object NativeReviewCardEditorOperations {
    val mutex = Mutex()

    suspend fun <T> serialized(block: suspend () -> T): T = mutex.withLock { block() }
}

/** Keep a recovered editor draft visible until the user explicitly resolves a revision conflict. */
internal fun recoverReviewCardDraft(
    restored: NativeReviewCardDrafts.Draft?,
    loaded: NativeReviewCardDrafts.Session,
): NativeReviewCardDrafts.Draft {
    if (restored == null) return loaded.draft
    val alreadyApplied = restored.value.copy(revision = loaded.draft.value.revision) == loaded.draft.value &&
        NativeReviewCardTemplate.parse(restored.templateText) == loaded.draft.value.template
    return if (!restored.isDirty || alreadyApplied) {
        loaded.draft.copy(selectedType = restored.selectedType)
    } else restored
}

/** Imports only template/source into an unapplied draft, retaining every personal preference. */
internal fun importedReviewCardDraft(
    base: NativeReviewCardSettings.Snapshot,
    selectedType: String,
    request: NativeReviewCardTemplateImportRequests.Request,
): NativeReviewCardDrafts.Draft = NativeReviewCardDrafts.Draft(
    base = base,
    value = base.withStyle(request.template, "legacyBubble:${request.packageId}"),
    templateText = request.template.toJson(),
    selectedType = selectedType,
)
