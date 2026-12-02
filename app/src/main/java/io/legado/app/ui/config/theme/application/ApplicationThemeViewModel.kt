package io.legado.app.ui.config.theme.application

import android.app.Application
import io.legado.app.R
import io.legado.app.base.BaseViewModel
import io.legado.app.help.config.ApplicationThemeManager
import io.legado.app.help.config.NativeReviewCardDrafts
import io.legado.app.help.config.NativeReviewCardSettings
import io.legado.app.ui.config.theme.application.components.ThemeComponentSelection
import io.legado.app.ui.config.theme.application.components.ThemeReaderAction
import io.legado.app.ui.config.theme.application.components.ThemeReaderPreviewData
import io.legado.app.ui.config.theme.application.components.buildThemeReaderPreview
import io.legado.app.ui.config.theme.application.components.toDeleteOptions
import io.legado.app.ui.config.theme.application.components.toImportOptions
import io.legado.app.ui.config.theme.application.components.toSelection
import io.legado.app.utils.GSON
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.receiveAsFlow
import splitties.init.appCtx
import java.io.File

/** 应用主题库与应用确认状态；导入入库和应用选中组件是两个独立操作。 */
class ApplicationThemeViewModel(application: Application) : BaseViewModel(application) {
    private val _items = MutableStateFlow<List<ApplicationThemeManager.Config>>(emptyList())
    val items: StateFlow<List<ApplicationThemeManager.Config>> = _items.asStateFlow()
    private val _currentId = MutableStateFlow("")
    val currentId: StateFlow<String> = _currentId.asStateFlow()
    private val _summaries = MutableStateFlow<Map<String, String>>(emptyMap())
    val summaries: StateFlow<Map<String, String>> = _summaries.asStateFlow()
    private val _applyDialog = MutableStateFlow<ThemeApplyDialogState?>(null)
    val applyDialog = _applyDialog.asStateFlow()
    private val _previewDialog = MutableStateFlow<ThemePreviewDialogState?>(null)
    val previewDialog = _previewDialog.asStateFlow()
    private var previewGeneration = 0L
    private val _events = Channel<ApplicationThemeEvent>(Channel.UNLIMITED)
    val events = _events.receiveAsFlow()

    fun load() {
        execute { refresh() }
    }

    /** 明确应用前捕获版本；普通列表展示与导入库都不在组合期读取卡片设置。 */
    fun apply(config: ApplicationThemeManager.Config) {
        if (_applyDialog.value != null) return
        val pending = ThemeApplyDialogState(config, selection = ThemeComponentSelection(
            bubble = if (config.bubble == null) ThemeReaderAction.KEEP else ThemeReaderAction.SET,
            cardStyle = if (config.cardStyle == null) ThemeReaderAction.KEEP else ThemeReaderAction.SET,
        ))
        _applyDialog.value = pending
        execute {
            val snapshot = NativeReviewCardSettings.retryLoad()
            check(NativeReviewCardSettings.loadError() == null) { NativeReviewCardSettings.loadError().orEmpty() }
            snapshot.revision
        }.onSuccess { revision ->
            if (_applyDialog.value === pending) _applyDialog.value = pending.copy(
                expectedCardRevision = revision, phase = ThemeApplyPhase.SELECTING,
            )
        }.onError { error ->
            if (_applyDialog.value === pending) {
                _applyDialog.value = null
                showError(error)
            }
        }
    }

    fun cancelApply() {
        if (_applyDialog.value?.phase != ThemeApplyPhase.APPLYING) _applyDialog.value = null
    }

    fun updateApplySelection(selection: ThemeComponentSelection) {
        val pending = _applyDialog.value?.takeIf { it.phase == ThemeApplyPhase.SELECTING } ?: return
        _applyDialog.value = pending.copy(selection = selection)
    }

    fun confirmApply(selection: ThemeComponentSelection) {
        val pending = _applyDialog.value?.takeIf { it.phase == ThemeApplyPhase.SELECTING } ?: return
        applySelected(pending.copy(selection = selection), ApplicationThemeManager.DraftDecision.CANCEL)
    }

    fun discardDraftAndApply() {
        val pending = _applyDialog.value?.takeIf { it.phase == ThemeApplyPhase.DRAFT_CONFLICT } ?: return
        applySelected(pending, ApplicationThemeManager.DraftDecision.DISCARD_DRAFT)
    }

    fun continueCardDraft() {
        if (_applyDialog.value?.phase != ThemeApplyPhase.DRAFT_CONFLICT) return
        _applyDialog.value = null
        _events.trySend(ApplicationThemeEvent.OpenCardEditor)
    }

    private fun applySelected(pending: ThemeApplyDialogState, decision: ApplicationThemeManager.DraftDecision) {
        _applyDialog.value = pending.copy(phase = ThemeApplyPhase.APPLYING)
        execute {
            val changesCard = pending.selection.requestsCardStyle(pending.config.cardStyle != null)
            if (changesCard && decision == ApplicationThemeManager.DraftDecision.CANCEL && NativeReviewCardDrafts.hasDraft()) {
                false
            } else {
                ApplicationThemeManager.apply(
                    context = appCtx,
                    config = pending.config,
                    options = pending.selection.toImportOptions(),
                    draftDecision = decision,
                    resetBubble = pending.selection.bubble == ThemeReaderAction.RESET,
                    resetCardStyle = pending.selection.cardStyle == ThemeReaderAction.RESET,
                    expectedCardRevision = pending.expectedCardRevision,
                )
                true
            }
        }.onSuccess { applied ->
            if (applied) {
                _applyDialog.value = null
                _currentId.value = pending.config.id
                _events.trySend(ApplicationThemeEvent.Applied)
            } else {
                _applyDialog.value = pending.copy(phase = ThemeApplyPhase.DRAFT_CONFLICT)
            }
        }.onError { error ->
            // 失败后重新进入确认会重新捕获版本；不自动覆盖并发卡片编辑。
            _applyDialog.value = null
            showError(error)
        }
    }

    fun preview(config: ApplicationThemeManager.Config, selection: ThemeComponentSelection = ThemeComponentSelection()) {
        val generation = ++previewGeneration
        _previewDialog.value = ThemePreviewDialogState()
        execute { buildThemeReaderPreview(config, selection) }.onSuccess { data ->
            if (generation == previewGeneration) _previewDialog.value = ThemePreviewDialogState(data)
        }.onError { error ->
            if (generation == previewGeneration) {
                _previewDialog.value = null
                showError(error)
            }
        }
    }

    fun dismissPreview() {
        previewGeneration++
        _previewDialog.value = null
    }

    fun rename(id: String, name: String) {
        execute { ApplicationThemeManager.rename(id, name); refresh() }
    }

    fun updateFromCurrent(config: ApplicationThemeManager.Config) {
        execute {
            val captured = ApplicationThemeManager.captureCurrent(appCtx, config.name, config.id)
            ApplicationThemeManager.replace(captured)
            refresh()
        }.onSuccess { _events.trySend(ApplicationThemeEvent.Toast(R.string.success)) }
            .onError { showError(it) }
    }

    fun copyJson(config: ApplicationThemeManager.Config) {
        _events.trySend(ApplicationThemeEvent.CopyText(GSON.toJson(config)))
    }

    fun export(config: ApplicationThemeManager.Config, format: ApplicationThemeManager.ExportFormat) {
        execute { ApplicationThemeManager.exportConfig(appCtx, config, format) }
            .onSuccess { _events.trySend(ApplicationThemeEvent.ExportFile(it)) }
            .onError { showError(it) }
    }

    /** 只写主题库，绝不顺带应用主题或保存书源。 */
    fun importFile(file: File) {
        execute {
            ApplicationThemeManager.importFile(file, ApplicationThemeManager.getImportOptions(appCtx))
            refresh()
        }.onSuccess { _events.trySend(ApplicationThemeEvent.Toast(R.string.import_success)) }
            .onError { showError(it) }
    }

    fun delete(id: String, selection: ThemeComponentSelection) {
        execute {
            ApplicationThemeManager.deleteWithComponents(appCtx, id, selection.toDeleteOptions())
            refresh()
        }.onSuccess { _events.trySend(ApplicationThemeEvent.Toast(R.string.success)) }
            .onError { showError(it) }
    }

    fun deleteMany(configs: List<ApplicationThemeManager.Config>) {
        val removable = configs.filterNot { ApplicationThemeManager.isBuiltin(it) }
        if (removable.isEmpty()) return
        execute {
            removable.forEach { ApplicationThemeManager.delete(appCtx, it.id) }
            refresh()
        }
    }

    fun toTop(configs: List<ApplicationThemeManager.Config>) {
        val ids = configs.filterNot { ApplicationThemeManager.isBuiltin(it) }.map { it.id }.toSet()
        if (ids.isEmpty()) return
        execute { ApplicationThemeManager.toTop(ids); refresh() }
    }

    fun saveImportOptions(selection: ThemeComponentSelection) {
        ApplicationThemeManager.saveImportOptions(appCtx, selection.toImportOptions())
    }

    fun saveDeleteOptions(selection: ThemeComponentSelection) {
        ApplicationThemeManager.saveDeleteOptions(appCtx, selection.toDeleteOptions())
    }

    fun importSelection(): ThemeComponentSelection = ApplicationThemeManager.getImportOptions(appCtx).toSelection()
    fun deleteSelection(): ThemeComponentSelection = ApplicationThemeManager.getDeleteOptions(appCtx).toSelection()

    fun copyJsonList(configs: List<ApplicationThemeManager.Config>) {
        if (configs.isNotEmpty()) _events.trySend(ApplicationThemeEvent.CopyText(GSON.toJson(configs)))
    }

    private fun showError(error: Throwable) {
        _events.trySend(ApplicationThemeEvent.ToastMsg(error.localizedMessage ?: appCtx.getString(R.string.error)))
    }

    private fun refresh() {
        val list = ApplicationThemeManager.load()
        _items.value = list
        _summaries.value = list.associate { it.id to ApplicationThemeManager.summary(appCtx, it) }
        _currentId.value = ApplicationThemeManager.currentId(appCtx)
    }
}

enum class ThemeApplyPhase { PREPARING, SELECTING, APPLYING, DRAFT_CONFLICT }

data class ThemeApplyDialogState(
    val config: ApplicationThemeManager.Config,
    val expectedCardRevision: Long = -1,
    val selection: ThemeComponentSelection = ThemeComponentSelection(),
    val phase: ThemeApplyPhase = ThemeApplyPhase.PREPARING,
)

data class ThemePreviewDialogState(val data: ThemeReaderPreviewData? = null)

sealed interface ApplicationThemeEvent {
    data class Toast(val resId: Int) : ApplicationThemeEvent
    data class ToastMsg(val msg: String) : ApplicationThemeEvent
    data class CopyText(val text: String) : ApplicationThemeEvent
    data class ExportFile(val file: File) : ApplicationThemeEvent
    data object OpenCardEditor : ApplicationThemeEvent
    data object Applied : ApplicationThemeEvent
}
