package io.legado.app.ui.book.info.edit

import io.legado.app.data.entities.Book
import io.legado.app.domain.model.BookInfoEditCommand
import io.legado.app.domain.model.BookInfoEditSnapshot
import io.legado.app.model.ReadBook

/** 旧 View/封面组件仍接收 Book，仅在界面边界创建临时对象。 */
internal fun BookInfoEditSnapshot.toPreviewBook() = Book(
    bookUrl = bookUrl, name = name, author = author, type = type,
    customCoverUrl = customCoverUrl, customIntro = customIntro,
    coverUrl = coverUrl, intro = intro, origin = origin, originName = originName
)

internal fun Book.toEditCommand() = BookInfoEditCommand(
    bookUrl, name, author, type, customCoverUrl, customIntro
)

/** 提交后合并到当前阅读对象，保留提交期间产生的阅读进度与配置。 */
internal fun publishBookInfoEdit(saved: BookInfoEditSnapshot) {
    val current = ReadBook.book ?: return
    if (current.bookUrl != saved.bookUrl) return
    ReadBook.book = current.copy(
        name = saved.name, author = saved.author, type = saved.type,
        customCoverUrl = saved.customCoverUrl, customIntro = saved.customIntro
    )
}
