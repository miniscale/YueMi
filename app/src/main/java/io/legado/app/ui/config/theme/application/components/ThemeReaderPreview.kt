package io.legado.app.ui.config.theme.application.components

import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Checkbox
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.viewinterop.AndroidView
import io.legado.app.R
import io.legado.app.help.config.ApplicationThemeComponents
import io.legado.app.help.config.ApplicationThemeManager
import io.legado.app.help.config.BubblePackageManager
import io.legado.app.help.config.NativeReviewCardDrafts
import io.legado.app.help.config.NativeReviewCardSettings
import io.legado.app.model.NativeReviewCardTemplate
import io.legado.app.model.ParagraphBubbleRenderer
import io.legado.app.ui.config.review.NativeReviewCardPreviewView
import io.legado.app.ui.theme.AppDimens
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** 只供离线预览的快照。构造与显示都不触碰卡片草稿仓库或任何 apply API。 */
data class ThemeReaderPreviewData(
    val bubble: BubblePackageManager.Config?,
    val cardDraft: NativeReviewCardDrafts.Draft,
)

/** 在 IO 调用；缺失/未选组件 Keep，卡片仅替换模板与来源，复用当前个人 19 项排版。 */
internal fun buildThemeReaderPreview(
    config: ApplicationThemeManager.Config,
    selection: ThemeComponentSelection = ThemeComponentSelection(),
): ThemeReaderPreviewData {
    val personal = NativeReviewCardSettings.current()
    check(NativeReviewCardSettings.loadError() == null) { NativeReviewCardSettings.loadError().orEmpty() }
    val cardStyle = when (selection.cardStyle) {
        ThemeReaderAction.KEEP -> personal
        ThemeReaderAction.SET -> config.cardStyle?.let { style ->
            ApplicationThemeComponents.validate(style)
            personal.withStyle(requireNotNull(NativeReviewCardTemplate.parse(style.template)), style.source)
        } ?: personal
        ThemeReaderAction.RESET -> personal.withStyle(NativeReviewCardTemplate.Config(), "builtin")
    }
    val bubble = when (selection.bubble) {
        ThemeReaderAction.KEEP -> null
        ThemeReaderAction.SET -> config.bubble?.let(ApplicationThemeComponents::previewConfig)
        ThemeReaderAction.RESET -> BubblePackageManager.builtinEntry().config
    }
    return ThemeReaderPreviewData(bubble, NativeReviewCardDrafts.Draft(base = personal, value = cardStyle))
}

/** 列表仅按需打开此完整预览，避免在每张主题缩略卡片里排版四类大卡片。 */
@Composable
fun ThemeReaderPreview(data: ThemeReaderPreviewData, modifier: Modifier = Modifier) {
    var night by rememberSaveable { mutableStateOf(false) }
    var hasReviews by rememberSaveable { mutableStateOf(true) }
    var kind by rememberSaveable { mutableStateOf("godReview") }
    val kindLabels = listOf(
        "godReview" to R.string.application_theme_reader_god_review,
        "authorReview" to R.string.application_theme_reader_author_review,
        "authorSay" to R.string.application_theme_reader_author_say,
        "chapterSay" to R.string.application_theme_reader_chapter_say,
    )
    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(AppDimens.manageRowSpacing)) {
        Text(stringResource(R.string.application_theme_reader_preview_hint), style = MaterialTheme.typography.bodySmall)
        Row(verticalAlignment = Alignment.CenterVertically) {
            TextButton(onClick = { night = false }) {
                Text(stringResource(R.string.day), fontWeight = if (!night) FontWeight.Bold else FontWeight.Normal)
            }
            TextButton(onClick = { night = true }) {
                Text(stringResource(R.string.night), fontWeight = if (night) FontWeight.Bold else FontWeight.Normal)
            }
        }
        Text(stringResource(R.string.application_theme_reader_bubble), style = MaterialTheme.typography.titleSmall)
        val bubble = data.bubble
        if (bubble == null) {
            Text(stringResource(R.string.application_theme_reader_preview_current), style = MaterialTheme.typography.bodySmall)
        } else {
            val bitmap by produceState<Result<ImageBitmap>?>(initialValue = null, bubble, night) {
                value = null
                value = withContext(Dispatchers.IO) {
                    runCatching {
                        val color = (if (night) bubble.nightEmphasisColor else bubble.dayEmphasisColor)
                            ?: BubblePackageManager.DEFAULT_EMPHASIS_COLOR
                        requireNotNull(ParagraphBubbleRenderer.renderBitmap(
                            bubble.svgTemplate, "12", color, badgeText = "♪",
                            audioBadgeSvgTemplate = bubble.audioBadgeSvgTemplate,
                            width = BUBBLE_PREVIEW_PX, height = BUBBLE_PREVIEW_PX,
                        )).asImageBitmap()
                    }
                }
            }
            bitmap?.getOrNull()?.let { image ->
                Image(image, contentDescription = stringResource(R.string.application_theme_reader_bubble),
                    modifier = Modifier.size(AppDimens.managePreviewBoxSize * bubble.sizeScale))
            }
            if (bitmap?.isFailure == true) Text(
                stringResource(R.string.application_theme_reader_preview_failed),
                style = MaterialTheme.typography.bodySmall,
            )
        }
        Text(stringResource(R.string.application_theme_reader_card), style = MaterialTheme.typography.titleSmall)
        Row(Modifier.fillMaxWidth()) {
            kindLabels.forEach { (value, label) ->
                TextButton(onClick = { kind = value }, modifier = Modifier.weight(1f)) {
                    Text(stringResource(label), fontWeight = if (kind == value) FontWeight.Bold else FontWeight.Normal)
                }
            }
        }
        if (kind == "chapterSay") Row(verticalAlignment = Alignment.CenterVertically) {
            Checkbox(checked = hasReviews, onCheckedChange = { hasReviews = it })
            Text(stringResource(R.string.application_theme_reader_has_reviews), style = MaterialTheme.typography.bodySmall)
        }
        if (kind !in data.cardDraft.value.showTypes) Text(
            stringResource(R.string.application_theme_reader_preview_hidden), style = MaterialTheme.typography.bodySmall,
        )
        val preview = data.cardDraft.copy(selectedType = kind)
        AndroidView(
            factory = { NativeReviewCardPreviewView(it) },
            update = { view ->
                view.setPreviewMode(night = night, chapterHasReviews = hasReviews)
                view.setDraft(preview)
            },
            modifier = Modifier.fillMaxWidth(),
        )
    }
}

private const val BUBBLE_PREVIEW_PX = 128
