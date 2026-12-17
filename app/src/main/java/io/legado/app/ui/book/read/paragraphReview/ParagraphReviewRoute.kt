package io.legado.app.ui.book.read.paragraphReview

import android.content.Context
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import io.legado.app.R
import io.legado.app.help.config.AppConfig
import io.legado.app.help.config.ParagraphReviewMotion
import io.legado.app.ui.book.read.paragraphReview.components.ParagraphReviewDisplayDialog
import io.legado.app.ui.book.read.paragraphReview.components.ReviewBlockDialog
import io.legado.app.ui.book.read.paragraphReview.components.ReviewFavoritesDialog
import io.legado.app.ui.widget.components.dialog.AppRadioChoiceDialog
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private const val PARAGRAPH_AUDIO_PREFERENCES = "paragraph_review_audio"
private const val CONTINUOUS_PLAYBACK_KEY = "continuous_enabled"

/** 宿主需使用 setLegadoContent，以提供主题和 AppScaffold 的背景。 */
@Composable
internal fun ParagraphReviewRoute(
    modifier: Modifier = Modifier,
    viewModel: ParagraphReviewViewModel,
    onBack: () -> Unit,
    onLegacy: () -> Unit,
    locator: io.legado.app.domain.model.ParagraphReviewLocator? = null,
    chapterNavigation: @Composable (Boolean, Boolean, Boolean, Boolean) -> Unit = { _, _, _, _ -> },
    onGestureDismiss: (ParagraphReviewDismiss) -> Unit = { onBack() },
    onFirstPageResolved: () -> Unit = {},
    displayState: ParagraphReviewDisplayState? = null,
    onHeightChanged: (() -> Unit)? = null,
) {
    val currentPage by viewModel.uiState.collectAsStateWithLifecycle()
    val filtered by viewModel.projection.collectAsStateWithLifecycle(
        initialValue = ReviewBlockProjection(ParagraphReviewUiState(loading = true)),
    )
    val projection = filtered.forCurrentPage(currentPage)
    val state = projection.visible
    val rules by viewModel.rules.collectAsStateWithLifecycle()
    val saving by viewModel.savingBlocks.collectAsStateWithLifecycle()
    val favoriteState by viewModel.favoriteState.collectAsStateWithLifecycle()
    // 在结果提交后、这一帧绘制前结束入场，不延迟请求或列表显示。
    if (state.firstPageResolved) SideEffect(onFirstPageResolved)
    val context = LocalContext.current
    val application = context.applicationContext
    val source = locator?.sourceUrl.orEmpty()
    // 收藏由 ViewModel 独占读写；切段只重算当前条目的收藏键，不重新打开存储或丢失全局列表。
    LaunchedEffect(viewModel, locator) {
        viewModel.prepareFavorites(locator) { ReviewFavoriteStore(application) }
    }
    LaunchedEffect(viewModel, source, state.showBlocks) {
        viewModel.prepareBlocks { ReviewBlockStore(application, source) }
    }
    LaunchedEffect(application, viewModel, favoriteState.error) {
        val error = favoriteState.error ?: return@LaunchedEffect
        val message = when (error) {
            ReviewFavoriteError.SAVE_FAILED -> R.string.review_favorite_save_failed
            ReviewFavoriteError.REMOVE_FAILED -> R.string.review_favorite_remove_failed
            ReviewFavoriteError.SAVE_LIMIT_EXCEEDED -> R.string.review_favorite_limit_reached
        }
        Toast.makeText(application, message, Toast.LENGTH_SHORT).show()
        viewModel.onAction(ParagraphReviewAction.DismissFavoriteError)
    }
    val appearance = displayState ?: remember(context) { ParagraphReviewDisplayState(context) }
    var showDisplay by rememberSaveable { mutableStateOf(false) }
    val owner = LocalLifecycleOwner.current
    val audio = remember(viewModel) { ParagraphAudioPlayer(context, viewModel::reportMediaError) }
    val queueFeed = remember(audio) { ParagraphAudioQueueFeed(audio::updateQueue) }
    val showVisibleState = remember(queueFeed) { queueFeed::show }
    // 仅本机持久化连播偏好，不写入全局配置，避免影响其他段评会话的默认行为。
    val audioPreferences = remember(application) {
        application.getSharedPreferences(PARAGRAPH_AUDIO_PREFERENCES, Context.MODE_PRIVATE)
    }
    val audioPreferenceGate = remember(audio, audioPreferences) { ParagraphAudioPreferenceGate() }
    LaunchedEffect(audio, audioPreferences, audioPreferenceGate) {
        val readVersion = audioPreferenceGate.snapshotVersion()
        val enabled = withContext(Dispatchers.IO) {
            audioPreferences.getBoolean(CONTINUOUS_PLAYBACK_KEY, false)
        }
        // IO 读取期间用户可能已手动切换；只应用未被本次选择取代的初读结果，避免旧值覆盖新开关。
        if (audioPreferenceGate.canApplyInitial(readVersion)) audio.setContinuous(enabled)
    }
    val stopAudio = {
        audio.release()
        // release 会清空播放器队列；停止后立即按最近一次可见状态重填，保留下一次手动连播能力。
        queueFeed.resume()
    }
    val back by rememberUpdatedState(onBack)
    val gestureDismiss by rememberUpdatedState(onGestureDismiss)
    val legacy by rememberUpdatedState(onLegacy)
    DisposableEffect(owner, audio, queueFeed) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_STOP -> audio.release()
                Lifecycle.Event.ON_START -> queueFeed.resume()
                else -> Unit
            }
        }
        owner.lifecycle.addObserver(observer)
        onDispose {
            owner.lifecycle.removeObserver(observer)
            audio.release()
        }
    }
    DisposableEffect(state.filter, state.dataEpoch, audio) { onDispose { audio.release() } }
    LaunchedEffect(owner, viewModel) {
        owner.repeatOnLifecycle(Lifecycle.State.STARTED) {
            viewModel.events.collect { event ->
                stopAudio()
                when (event) {
                    is ParagraphReviewEvent.Dismiss -> gestureDismiss(event.direction)
                    ParagraphReviewEvent.Back -> back()
                    ParagraphReviewEvent.OpenLegacy -> legacy()
                    ParagraphReviewEvent.BlockError -> Toast.makeText(application, R.string.review_block_failed, Toast.LENGTH_SHORT).show()
                }
            }
        }
    }
    val display = appearance.display
    CompositionLocalProvider(LocalParagraphReviewDisplay provides display) {
        ParagraphReviewScreen(
            modifier = modifier,
            state = state,
            hiddenRoots = projection.hiddenRoots,
            manualReplies = projection.manualReplies,
            // 总览显隐直接跟随同步状态，不能被后台屏蔽投影的旧快照重新打开。
            chapterNavigation = {
                chapterNavigation(
                    currentPage.firstPageResolved,
                    currentPage.showChapterOverview,
                    display.showContinuousNavigation,
                    display.showChapterOverview,
                )
            },
            audioState = audio.snapshots,
            onAction = viewModel::onAction,
            onAudioClick = audio::toggle,
            onAudioSeek = audio::seekTo,
            onStopAudio = stopAudio,
            onVisibleStateChange = showVisibleState,
            favoriteKeys = favoriteState.favoriteKeys,
            favoriteBusy = favoriteState.busy,
            settingsActions = {
                ParagraphReviewSettingsMenu(
                    locator = locator,
                    supportsLegacyFallback = state.supportsLegacyFallback,
                    onDataIdentity = viewModel::revalidateDataIdentity,
                    onDisplaySettings = { showDisplay = true },
                    onBlockSettings = { viewModel.onAction(ParagraphReviewAction.BlockUser()) },
                    onCloseDuration = { viewModel.onAction(ParagraphReviewAction.ShowCloseDuration(true)) },
                    onLegacy = { viewModel.onAction(ParagraphReviewAction.OpenLegacy) },
                    onFavorites = { viewModel.onAction(ParagraphReviewAction.ShowFavorites) },
                    continuousEnabled = audio.continuousEnabled,
                    onContinuousChange = { enabled ->
                        audioPreferenceGate.markUserSelection()
                        audio.setContinuous(enabled)
                        audioPreferences.edit().putBoolean(CONTINUOUS_PLAYBACK_KEY, enabled).apply()
                    },
                )
            },
        )
    }
    if (state.showBlocks) rules?.let { current ->
        ReviewBlockDialog(
            rules = current, candidate = state.blockCandidate, saving = saving,
            onSave = { stopAudio(); viewModel.saveBlocks(it) },
            onDismiss = { viewModel.onAction(ParagraphReviewAction.DismissBlock) },
        )
    }
    if (favoriteState.showList) {
        ReviewFavoritesDialog(
            favorites = favoriteState.favorites,
            busy = favoriteState.busy,
            onRemove = { viewModel.onAction(ParagraphReviewAction.RemoveFavorite(it)) },
            onDismiss = { viewModel.onAction(ParagraphReviewAction.DismissFavorites) },
        )
    }
    if (showDisplay) {
        val dismiss = { showDisplay = false }
        BackHandler(onBack = dismiss)
        ParagraphReviewDisplayDialog(
            display = display,
            showHeight = onHeightChanged != null,
            onChange = { value ->
                appearance.update(value)
                if (value.heightPercent != display.heightPercent) onHeightChanged?.invoke()
            },
            onDismiss = dismiss,
        )
    }
    if (state.showCloseDuration) {
        val dismiss = { viewModel.onAction(ParagraphReviewAction.ShowCloseDuration(false)) }
        BackHandler(onBack = dismiss)
        val choices = ParagraphReviewMotion.closeOptionsMs
        AppRadioChoiceDialog(
            title = stringResource(R.string.native_paragraph_review_close_duration),
            options = choices.map { ms ->
                when (ms) {
                    0 -> stringResource(R.string.native_paragraph_review_close_instant)
                    ParagraphReviewMotion.DEFAULT_CLOSE_MS -> stringResource(R.string.native_paragraph_review_close_default, ms)
                    else -> stringResource(R.string.native_paragraph_review_close_ms, ms)
                }
            },
            selectedIndex = choices.indexOf(remember { AppConfig.paragraphReviewCloseDurationMs }),
            onSelect = { index ->
                AppConfig.paragraphReviewCloseDurationMs = choices[index]
                dismiss()
            },
            onDismissRequest = dismiss,
        )
    }
}
