package io.legado.app.ui.config.theme.application.edit

import android.app.Application
import io.legado.app.R
import io.legado.app.base.BaseViewModel
import io.legado.app.data.repository.CoverGalleryRepository
import io.legado.app.help.config.ApplicationThemeComponents
import io.legado.app.help.config.ApplicationThemeManager
import io.legado.app.help.config.BubblePackageManager
import io.legado.app.help.config.NavigationBarConfig
import io.legado.app.help.config.ThemeConfig
import io.legado.app.help.config.TopBarConfig
import io.legado.app.model.NativeReviewCardTemplate
import io.legado.app.ui.config.theme.application.components.ThemeReaderPreviewData
import io.legado.app.ui.config.theme.application.components.buildThemeReaderPreview
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.receiveAsFlow
import splitties.init.appCtx
import java.util.UUID

/** 主题组件草稿；捕获与预览不应用主题，卡片组件只含模板和样式来源。 */
class ApplicationThemeEditViewModel(application: Application) : BaseViewModel(application) {
    private val _draft = MutableStateFlow<ApplicationThemeManager.Config?>(null)
    val draft: StateFlow<ApplicationThemeManager.Config?> = _draft.asStateFlow()
    private val _candidates = MutableStateFlow(EditCandidates())
    val candidates: StateFlow<EditCandidates> = _candidates.asStateFlow()
    private val _busy = MutableStateFlow(false)
    val busy = _busy.asStateFlow()
    private val _loadError = MutableStateFlow<String?>(null)
    val loadError = _loadError.asStateFlow()
    private val _readerPicker = MutableStateFlow(ThemeReaderPicker.NONE)
    val readerPicker = _readerPicker.asStateFlow()
    private val _readerPreview = MutableStateFlow<ThemeReaderPreviewData?>(null)
    val readerPreview = _readerPreview.asStateFlow()
    private val _previewError = MutableStateFlow<String?>(null)
    val previewError = _previewError.asStateFlow()
    private var previewGeneration = 0L
    private var requestedId: String? = null
    private val _events = Channel<ApplicationThemeEditEvent>(Channel.UNLIMITED)
    val events = _events.receiveAsFlow()
    var isNew = true
        private set

    fun load(id: String?) {
        if (_draft.value != null || _busy.value) return
        requestedId = id
        _busy.value = true
        _loadError.value = null
        execute {
            val existing = id?.takeIf(String::isNotBlank)?.let { ApplicationThemeManager.find(it) }
            val config = existing?.copy() ?: ApplicationThemeManager.captureCurrent(
                appCtx, appCtx.getString(R.string.application_theme_manage),
            ).copy(id = UUID.randomUUID().toString())
            Triple(config, existing == null, loadCandidates())
        }.onSuccess { (config, new, candidates) ->
            isNew = new
            _draft.value = config
            _candidates.value = candidates
            refreshReaderPreview(config)
        }.onError { _loadError.value = message(it) }
            .onFinally { _busy.value = false }
    }

    fun retryLoad() = load(requestedId)

    fun updateDraft(transform: (ApplicationThemeManager.Config) -> ApplicationThemeManager.Config) {
        val before = _draft.value ?: return
        val after = transform(before)
        _draft.value = after
        if (before.bubble != after.bubble || before.cardStyle != after.cardStyle) refreshReaderPreview(after)
    }

    fun openReaderPicker(picker: ThemeReaderPicker) {
        if (!_busy.value) _readerPicker.value = picker
    }

    fun dismissReaderPicker() { _readerPicker.value = ThemeReaderPicker.NONE }

    fun captureBubble(entry: BubblePackageManager.Entry? = null) {
        if (_busy.value || _draft.value == null) return
        _busy.value = true
        execute {
            if (entry == null) ApplicationThemeComponents.captureBubble()
            else ApplicationThemeComponents.captureBubble(entry)
        }.onSuccess { component ->
            updateDraft { it.copy(bubble = component) }
            _events.trySend(ApplicationThemeEditEvent.Toast(R.string.application_theme_reader_captured))
        }.onError { _events.trySend(ApplicationThemeEditEvent.ToastMsg(message(it))) }
            .onFinally { _busy.value = false }
    }

    fun captureCardStyle() {
        if (_busy.value || _draft.value == null) return
        _busy.value = true
        execute { ApplicationThemeComponents.captureCard() }.onSuccess { component ->
            updateDraft { it.copy(cardStyle = component) }
            _events.trySend(ApplicationThemeEditEvent.Toast(R.string.application_theme_reader_captured))
        }.onError { _events.trySend(ApplicationThemeEditEvent.ToastMsg(message(it))) }
            .onFinally { _busy.value = false }
    }

    fun omitBubble() { updateDraft { it.copy(bubble = null) } }
    fun omitCardStyle() { updateDraft { it.copy(cardStyle = null) } }

    fun useDefaultCardStyle() {
        updateDraft { it.copy(cardStyle = ApplicationThemeComponents.CardStyle(
            template = NativeReviewCardTemplate.Config().toJson(), source = "builtin",
        )) }
    }

    fun save() {
        val draft = _draft.value ?: return
        if (_busy.value) return
        val name = draft.name.trim()
        if (name.isBlank()) {
            _events.trySend(ApplicationThemeEditEvent.Toast(R.string.input_is_empty))
            return
        }
        _busy.value = true
        execute {
            val config = draft.copy(name = name, updatedAt = System.currentTimeMillis())
            if (isNew) ApplicationThemeManager.add(config) else ApplicationThemeManager.replace(config)
        }.onSuccess { _events.trySend(ApplicationThemeEditEvent.Saved) }
            .onError { _events.trySend(ApplicationThemeEditEvent.ToastMsg(message(it))) }
            .onFinally { _busy.value = false }
    }

    fun delete() {
        val draft = _draft.value ?: return
        if (isNew || _busy.value) return
        _busy.value = true
        execute { ApplicationThemeManager.delete(appCtx, draft.id) }
            .onSuccess { _events.trySend(ApplicationThemeEditEvent.Deleted) }
            .onError { _events.trySend(ApplicationThemeEditEvent.ToastMsg(message(it))) }
            .onFinally { _busy.value = false }
    }

    private fun refreshReaderPreview(config: ApplicationThemeManager.Config) {
        val generation = ++previewGeneration
        _readerPreview.value = null
        _previewError.value = null
        execute { buildThemeReaderPreview(config) }.onSuccess {
            if (generation == previewGeneration) _readerPreview.value = it
        }.onError {
            if (generation == previewGeneration) _previewError.value = message(it)
        }
    }

    private fun message(error: Throwable) = error.localizedMessage ?: appCtx.getString(R.string.error)

    private fun loadCandidates(): EditCandidates {
        val themes = runCatching { ThemeConfig.configList }.getOrDefault(emptyList())
        val dayTopBars = runCatching { TopBarConfig.loadEntries(appCtx, false) }.getOrDefault(emptyList())
        val nightTopBars = runCatching { TopBarConfig.loadEntries(appCtx, true) }.getOrDefault(emptyList())
        val bottomBars = runCatching { NavigationBarConfig.loadConfigs(appCtx) }.getOrDefault(emptyList())
        val covers = runCatching {
            CoverGalleryRepository().allGroupsWithImages().map { it.group.id to it.group.name }
        }.getOrDefault(emptyList())
        return EditCandidates(
            dayThemes = themes.filter { !it.isNightTheme }, nightThemes = themes.filter { it.isNightTheme },
            dayTopBars = dayTopBars, nightTopBars = nightTopBars,
            dayBottomBars = bottomBars.filter { !it.isNight }, nightBottomBars = bottomBars.filter { it.isNight },
            covers = covers,
            bubbles = runCatching { BubblePackageManager.loadEntries() }.getOrDefault(emptyList()),
        )
    }
}

data class EditCandidates(
    val dayThemes: List<ThemeConfig.Config> = emptyList(),
    val nightThemes: List<ThemeConfig.Config> = emptyList(),
    val dayTopBars: List<TopBarConfig.Entry> = emptyList(),
    val nightTopBars: List<TopBarConfig.Entry> = emptyList(),
    val dayBottomBars: List<NavigationBarConfig> = emptyList(),
    val nightBottomBars: List<NavigationBarConfig> = emptyList(),
    val covers: List<Pair<Long, String>> = emptyList(),
    val bubbles: List<BubblePackageManager.Entry> = emptyList(),
)

enum class ThemeReaderPicker { NONE, BUBBLE, CARD, BUBBLE_LIBRARY }

sealed interface ApplicationThemeEditEvent {
    data class Toast(val resId: Int) : ApplicationThemeEditEvent
    data class ToastMsg(val message: String) : ApplicationThemeEditEvent
    data object Saved : ApplicationThemeEditEvent
    data object Deleted : ApplicationThemeEditEvent
}
