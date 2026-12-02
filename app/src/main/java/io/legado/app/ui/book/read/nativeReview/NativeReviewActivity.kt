package io.legado.app.ui.book.read.nativeReview

import android.os.Bundle
import androidx.activity.viewModels
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import io.legado.app.base.BaseComposeActivity
import io.legado.app.model.NativeReviewCard
import io.legado.app.model.NativeReviewPage
import io.legado.app.ui.widget.components.AppPageTopBar
import io.legado.app.ui.widget.components.AppScaffold
import io.legado.app.ui.widget.components.navigationBarBottomInset

/**
 * 展示已通过 NativeReviewCard 校验的评论数据。
 *
 * 该页面只展示协议中的数据，不执行 actionUrl、click 或 js；动态网页和书源交互仍由
 * 阅读页的原有回调处理，避免把不可信的书源数据升级成应用导航指令。
 */
class NativeReviewActivity : BaseComposeActivity() {

    private val viewModel: NativeReviewViewModel by viewModels {
        viewModelFactory {
            initializer {
                NativeReviewViewModel(
                    source = intent.getStringExtra(EXTRA_SOURCE),
                    sourceCacheKey = intent.getStringExtra(EXTRA_SOURCE_CACHE_KEY),
                )
            }
        }
    }

    override fun onActivityCreated(savedInstanceState: Bundle?) {
        if (viewModel.card == null) finish()
    }

    @Composable
    override fun ComposeContent() {
        val currentCard = viewModel.card ?: return
        NativeReviewScreen(
            card = currentCard,
            onBackClick = { finish() },
        )
    }

    companion object {
        const val EXTRA_SOURCE = "nativeReviewSource"
        const val EXTRA_SOURCE_CACHE_KEY = "nativeReviewSourceCacheKey"
    }
}

/** 静态卡片及其缓存租约随 ViewModelStore 存活，配置重建不重复取源或提前释放。 */
internal class NativeReviewViewModel(
    source: String?,
    sourceCacheKey: String?,
    retainSource: (String) -> String? = NativeReviewPage::retainCachedSource,
    private val releaseSource: (String) -> Unit = NativeReviewPage::releaseCachedSource,
) : ViewModel() {

    private val sourceCacheKey = sourceCacheKey?.takeIf { source == null }

    val card: NativeReviewCard.Card? = (source ?: this.sourceCacheKey?.let(retainSource))
        ?.takeIf(NativeReviewPage::canOpen)
        ?.let(NativeReviewCard::parse)

    override fun onCleared() {
        sourceCacheKey?.let(releaseSource)
        super.onCleared()
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun NativeReviewScreen(
    card: NativeReviewCard.Card,
    onBackClick: () -> Unit,
) {
    val title = when (card) {
        is NativeReviewCard.Review -> if (card.kind == "godReview") "神评论" else "作家评论"
        is NativeReviewCard.AuthorSay -> "作家说"
        is NativeReviewCard.ChapterSay -> "本章说"
    }
    AppScaffold(
        topBar = {
            AppPageTopBar(title = title, onBackClick = onBackClick)
        },
    ) { innerPadding ->
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding),
            contentPadding = PaddingValues(
                start = 12.dp,
                top = 12.dp,
                end = 12.dp,
                bottom = 12.dp + navigationBarBottomInset,
            ),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            when (card) {
                is NativeReviewCard.Review -> item {
                    ReviewBody(card.text)
                }
                is NativeReviewCard.AuthorSay -> item {
                    AuthorBody(card)
                }
                is NativeReviewCard.ChapterSay -> {
                    item {
                        Text(
                            text = "共 ${card.totalCount} 条评论",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.SemiBold,
                        )
                    }
                    items(card.reviews) { review ->
                        ChapterReviewBody(review)
                    }
                }
            }
        }
    }
}

@Composable
private fun ReviewBody(text: String) {
    NativeReviewCardContainer {
        Text(text = text, style = MaterialTheme.typography.bodyLarge)
    }
}

@Composable
private fun AuthorBody(card: NativeReviewCard.AuthorSay) {
    NativeReviewCardContainer {
        Text(card.authorName, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
        Spacer(Modifier.height(8.dp))
        Text(card.text, style = MaterialTheme.typography.bodyLarge)
        card.groups.forEach { group ->
            Spacer(Modifier.height(12.dp))
            Text(group.name, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
            if (group.tips.isNotBlank()) Text(group.tips, style = MaterialTheme.typography.bodyMedium)
            if (group.number.isNotBlank()) Text("群号：${group.number}", style = MaterialTheme.typography.bodyMedium)
        }
        if (card.replyCount > 0) {
            Spacer(Modifier.height(12.dp))
            Text("${card.replyCount} 条回复", style = MaterialTheme.typography.labelLarge)
        }
        if (card.footer.isNotBlank()) {
            Spacer(Modifier.height(8.dp))
            Text(card.footer, style = MaterialTheme.typography.bodyMedium)
        }
    }
}

@Composable
private fun ChapterReviewBody(review: NativeReviewCard.ChapterReview) {
    NativeReviewCardContainer {
        Row(modifier = Modifier.fillMaxWidth()) {
            Text(review.userName, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
            if (review.agreeAmount > 0) Text("${review.agreeAmount} 赞", style = MaterialTheme.typography.labelMedium)
        }
        Spacer(Modifier.height(6.dp))
        Text(review.text, style = MaterialTheme.typography.bodyLarge)
        if (review.createTime.isNotBlank()) {
            Spacer(Modifier.height(6.dp))
            Text(review.createTime, style = MaterialTheme.typography.labelMedium)
        }
    }
}

@Composable
private fun NativeReviewCardContainer(content: @Composable () -> Unit) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.medium,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            content()
        }
    }
}
