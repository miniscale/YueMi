package io.legado.app.ui.book.read.paragraphReview

import androidx.activity.compose.BackHandler
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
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
import io.legado.app.ui.widget.components.dialog.AppRadioChoiceDialog

/** 宿主需使用 setLegadoContent，以提供主题和 AppScaffold 的背景。 */
@Composable
internal fun ParagraphReviewRoute(
    modifier: Modifier = Modifier,
    viewModel: ParagraphReviewViewModel,
    onBack: () -> Unit,
    onLegacy: () -> Unit,
    locator: io.legado.app.domain.model.ParagraphReviewLocator? = null,
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val owner = LocalLifecycleOwner.current
    val audio = remember(viewModel) { ParagraphAudioPlayer(context, viewModel::reportMediaError) }
    val back by rememberUpdatedState(onBack)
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
    DisposableEffect(state.filter, audio) { onDispose { audio.release() } }
    LaunchedEffect(owner, viewModel) {
        owner.repeatOnLifecycle(Lifecycle.State.STARTED) {
            viewModel.events.collect { event ->
                audio.release()
                when (event) {
                    ParagraphReviewEvent.Back -> back()
                    ParagraphReviewEvent.OpenLegacy -> legacy()
                }
            }
        }
    }
    ParagraphReviewScreen(
        modifier = modifier,
        state = state,
        audioState = audio.state,
        onAction = viewModel::onAction,
        onAudioClick = audio::toggle,
        onAudioSeek = audio::seekTo,
        settingsActions = {
            ParagraphReviewSettingsMenu(
                locator = locator,
                onDataIdentity = viewModel::revalidateDataIdentity,
                onCloseDuration = { viewModel.onAction(ParagraphReviewAction.ShowCloseDuration(true)) },
            )
        },
    )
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
