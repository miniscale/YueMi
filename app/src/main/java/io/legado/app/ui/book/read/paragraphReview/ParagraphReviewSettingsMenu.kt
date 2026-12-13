package io.legado.app.ui.book.read.paragraphReview

import android.content.Intent
import androidx.compose.foundation.layout.Box
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import io.legado.app.R
import io.legado.app.domain.model.ParagraphReviewLocator
import io.legado.app.domain.model.ReviewSettingsContext
import io.legado.app.domain.model.ReviewSettingsIdentity
import io.legado.app.lib.theme.eInkGrayscale
import io.legado.app.ui.config.bubble.BubbleManageActivity
import io.legado.app.ui.config.review.NativeReviewCardSettingsActivity
import io.legado.app.ui.config.review.resolveReviewSettingsContext
import kotlinx.coroutines.launch

/** 保留面板的书籍章节身份；恢复前台及跳转前重新核验上下文，用数据指纹区分数据变化与纯样式变化。 */
@Composable
internal fun ParagraphReviewSettingsMenu(
    modifier: Modifier = Modifier,
    locator: ParagraphReviewLocator?,
    onDataIdentity: (String?) -> Unit,
    onCloseDuration: () -> Unit,
) {
    val context = LocalContext.current
    val owner = LocalLifecycleOwner.current
    val scope = rememberCoroutineScope()
    val latestOnDataIdentity by rememberUpdatedState(onDataIdentity)
    var expanded by remember { mutableStateOf(false) }
    var verified by remember(locator) { mutableStateOf<ReviewSettingsContext?>(null) }
    val identity = remember(locator) { locator?.let {
        ReviewSettingsIdentity(it.sourceUrl, it.bookUrl, it.chapterUrl, it.chapterIndex)
    } }
    LaunchedEffect(owner, identity) {
        owner.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            verified = null
            verified = resolveReviewSettingsContext(identity)
            latestOnDataIdentity(verified?.dataFingerprint)
        }
    }
    fun destination(type: Class<*>): Intent = Intent(context, type).apply {
        identity?.let {
            putExtra("sourceUrl", it.sourceUrl); putExtra("bookUrl", it.bookUrl)
            putExtra("chapterUrl", it.chapterUrl); putExtra("chapterIndex", it.chapterIndex)
        }
        verified?.let { putExtra("bookName", it.bookName); putExtra("chapterName", it.chapterName) }
    }
    fun openSettings(type: Class<*>) {
        expanded = false
        scope.launch {
            verified = resolveReviewSettingsContext(identity)
            latestOnDataIdentity(verified?.dataFingerprint)
            if (!owner.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) return@launch
            context.startActivity(destination(type))
        }
    }
    Box(modifier) {
        IconButton(onClick = { expanded = true }) {
            Icon(Icons.Default.MoreVert, contentDescription = stringResource(R.string.review_nav_more))
        }
        DropdownMenu(modifier = Modifier.eInkGrayscale(), expanded = expanded, onDismissRequest = { expanded = false }) {
            DropdownMenuItem(
                text = { Text(stringResource(R.string.native_paragraph_review_close_duration)) },
                onClick = {
                    expanded = false
                    onCloseDuration()
                },
            )
            DropdownMenuItem(text = { Text(stringResource(R.string.review_nav_bubble)) }, onClick = {
                openSettings(BubbleManageActivity::class.java)
            })
            DropdownMenuItem(text = { Text(stringResource(R.string.review_nav_cards)) }, onClick = {
                openSettings(NativeReviewCardSettingsActivity::class.java)
            })
        }
    }
}
