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
import io.legado.app.ui.config.bubble.BubbleManageActivity
import io.legado.app.ui.config.review.NativeReviewCardSettingsActivity
import io.legado.app.ui.config.review.resolveReviewSettingsContext
import io.legado.app.ui.book.source.edit.BookSourceEditActivity
import kotlinx.coroutines.launch

/** Captures the retained panel identity; returning from style pages never reloads review data. */
@Composable
internal fun ParagraphReviewSettingsMenu(modifier: Modifier = Modifier, locator: ParagraphReviewLocator?, onDataIdentity: (String?) -> Unit) {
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
    fun openSettings(type: Class<*>, sourceRules: Boolean = false) {
        expanded = false
        scope.launch {
            verified = resolveReviewSettingsContext(identity)
            latestOnDataIdentity(verified?.dataFingerprint)
            if (!owner.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED) ||
                (sourceRules && verified == null)) return@launch
            context.startActivity(destination(type).apply {
                if (sourceRules) putExtra("cardRules", true)
            })
        }
    }
    Box(modifier) {
        IconButton(onClick = { expanded = true }) {
            Icon(Icons.Default.MoreVert, contentDescription = stringResource(R.string.review_nav_more))
        }
        DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
            DropdownMenuItem(text = { Text(stringResource(R.string.review_nav_bubble)) }, onClick = {
                openSettings(BubbleManageActivity::class.java)
            })
            DropdownMenuItem(text = { Text(stringResource(R.string.review_nav_cards)) }, onClick = {
                openSettings(NativeReviewCardSettingsActivity::class.java)
            })
            if (verified != null) {
                DropdownMenuItem(text = { Text(stringResource(R.string.review_nav_source_data)) }, onClick = {
                    openSettings(BookSourceEditActivity::class.java, sourceRules = true)
                })
            } else {
                DropdownMenuItem(text = { Text(stringResource(R.string.review_nav_context_missing)) }, enabled = false, onClick = {})
            }
        }
    }
}
