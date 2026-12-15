package io.legado.app.ui.book.read.paragraphReview.components

import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.ui.tooling.preview.Preview
import io.legado.app.domain.model.ParagraphReviewBadge
import io.legado.app.domain.model.ParagraphReviewItem
import io.legado.app.ui.book.read.paragraphReview.ParagraphAudioState
import io.legado.app.ui.book.read.paragraphReview.ParagraphReviewUiState
import io.legado.app.ui.theme.LegadoTheme

@Preview(showBackground = true, heightDp = 600)
@Composable
private fun ParagraphReviewComponentsPreview() {
    LegadoTheme {
        ParagraphReviewList(
            listState = rememberLazyListState(), localFilter = false,
            state = ParagraphReviewUiState(hasMore = false,
                quote = "示例引用段落：阅读故事，也分享这一刻的想法。",
                items = listOf(ParagraphReviewItem(id = "preview", userName = "示例读者的较长昵称",
                    content = "示例段评内容", likes = 12, isGod = true,
                    badgeDetails = listOf(ParagraphReviewBadge("书友", highlighted = true)),
                    replies = listOf(ParagraphReviewItem(id = "reply-preview", userName = "示例回复者",
                        content = "示例回复内容", likes = 2)),
                )),
            ),
            audioState = remember { mutableStateOf(ParagraphAudioState()) }, onAction = {}, onAudioClick = {}, onAudioSeek = {},
        )
    }
}
