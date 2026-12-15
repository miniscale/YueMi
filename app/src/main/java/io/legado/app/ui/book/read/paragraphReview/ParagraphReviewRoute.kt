package io.legado.app.ui.book.read.paragraphReview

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
import io.legado.app.ui.widget.components.dialog.AppRadioChoiceDialog

/** 宿主需使用 setLegadoContent，以提供主题和 AppScaffold 的背景。 */
@Composable
internal fun ParagraphReviewRoute(
    modifier: Modifier = Modifier,
    viewModel: ParagraphReviewViewModel,
    onBack: () -> Unit,
    onLegacy: () -> Unit,
    locator: io.legado.app.domain.model.ParagraphReviewLocator? = null,
    onGestureDismiss: (ParagraphReviewDismiss) -> Unit = { onBack() },
    onFirstPageResolved: () -> Unit = {},
    displayState: ParagraphReviewDisplayState? = null,
    onHeightChanged: (() -> Unit)? = null,
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    // 在结果提交后、这一帧绘制前结束入场，不延迟请求或列表显示。
    if (state.firstPageResolved) SideEffect(onFirstPageResolved)
    val context = LocalContext.current
    val appearance = displayState ?: remember(context) { ParagraphReviewDisplayState(context) }
    var showDisplay by rememberSaveable { mutableStateOf(false) }
    val owner = LocalLifecycleOwner.current
    val audio = remember(viewModel) { ParagraphAudioPlayer(context, viewModel::reportMediaError) }
    val back by rememberUpdatedState(onBack)
    val gestureDismiss by rememberUpdatedState(onGestureDismiss)
    val legacy by rememberUpdatedState(onLegacy)
    DisposableEffect(owner, audio) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_STOP) audio.release()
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
                audio.release()
                when (event) {
                    is ParagraphReviewEvent.Dismiss -> gestureDismiss(event.direction)
                    ParagraphReviewEvent.Back -> back()
                    ParagraphReviewEvent.OpenLegacy -> legacy()
                }
            }
        }
    }
    val display = appearance.display
    CompositionLocalProvider(LocalParagraphReviewDisplay provides display) {
        ParagraphReviewScreen(
            modifier = modifier,
            state = state,
            audioState = audio.state,
            onAction = viewModel::onAction,
            onAudioClick = audio::toggle,
            onAudioSeek = audio::seekTo,
            onStopAudio = audio::release,
            settingsActions = {
                ParagraphReviewSettingsMenu(
                    locator = locator,
                    supportsLegacyFallback = state.supportsLegacyFallback,
                    onDataIdentity = viewModel::revalidateDataIdentity,
                    onDisplaySettings = { showDisplay = true },
                    onCloseDuration = { viewModel.onAction(ParagraphReviewAction.ShowCloseDuration(true)) },
                    onLegacy = { viewModel.onAction(ParagraphReviewAction.OpenLegacy) },
                )
            },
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
