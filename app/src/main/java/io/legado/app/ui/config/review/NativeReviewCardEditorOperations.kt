package io.legado.app.ui.config.review

import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import io.legado.app.help.config.NativeReviewCardDrafts
import io.legado.app.help.config.NativeReviewCardSettings
import io.legado.app.help.config.NativeReviewCardTemplateImportRequests
import io.legado.app.model.NativeReviewCardTemplate

/**
 * 在 Fragment 重建前后的实例之间串行执行编辑事务。
 *
 * 草稿会话代次的变更与设置应用必须按顺序完成，防止旧 Fragment 的操作
 * 在新 Fragment 加载完成后又使其会话失效。
 */
internal object NativeReviewCardEditorOperations {
    val mutex = Mutex()

    suspend fun <T> serialized(block: suspend () -> T): T = mutex.withLock { block() }
}

/**
 * 合并页面恢复的输入与刚加载的草稿，不在此处写回持久化存储。
 *
 * 恢复值无改动或与加载值等价时采用加载值并保留所选类型；否则保留恢复值，交由用户处理冲突。
 * 等价判断忽略 revision 差异，并确认 templateText 能解析为加载值的模板。
 */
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

/** 仅将模板和来源导入未应用的草稿，其余个人偏好沿用 base。 */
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
