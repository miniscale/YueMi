package io.legado.app.model

import io.legado.app.data.entities.Book
import io.legado.app.help.config.NativeReviewCardSettings
import io.legado.app.ui.book.read.page.entities.TextPage
import io.legado.app.ui.book.read.page.entities.column.ImageColumn

/**
 * 正文卡片显示范围。临时隐藏只记住当前书的主键，同书重建保留，换书或退出阅读时清空。
 * 规则加载和排版分别按目标书取快照，不把临时开关写进书籍、全局配置或编辑草稿。
 */
internal class ReaderCardScope {
    @Volatile private var hiddenBookUrl: String? = null

    fun isHidden(bookUrl: String): Boolean = hiddenBookUrl == bookUrl

    fun setHidden(bookUrl: String, hidden: Boolean) {
        hiddenBookUrl = if (hidden) bookUrl else null
    }

    fun onBookChanged(bookUrl: String?) {
        if (hiddenBookUrl != bookUrl) clear()
    }

    /** 返回是否需要废弃按临时隐藏排出的页面。 */
    fun clear(): Boolean {
        if (hiddenBookUrl == null) return false
        hiddenBookUrl = null
        return true
    }

    /** 单书只覆盖类型，仍沿用全局样式、字号和旧 SVG 转换策略。 */
    fun resolve(
        book: Book,
        global: NativeReviewCardSettings.Snapshot = NativeReviewCardSettings.current(),
    ): NativeReviewCardSettings.Snapshot {
        val types = when {
            isHidden(book.bookUrl) -> emptySet()
            else -> book.readConfig?.reviewCardTypes ?: return global
        }
        return global.copy(showTypes = NativeReviewCardSettings.TYPES.intersect(types))
    }

    companion object {
        val active = ReaderCardScope()
    }
}

/** 卡片每个分片占一字符，最后一片还可能带段末换行。切换显示范围时以不含卡片的正文位置为准。 */
internal object ReaderCardPosition {
    fun ranges(page: TextPage): Sequence<IntRange> = page.lines.asSequence().mapNotNull { line ->
        if (!line.isImage) return@mapNotNull null
        val image = line.columns.singleOrNull() as? ImageColumn ?: return@mapNotNull null
        if (image.nativeCard == null && (!NativeReviewCard.hasMetadata(image.src) ||
                NativeReviewCard.parse(image.src) == null)) return@mapNotNull null
        val size = line.charSize + if (line.isParagraphEnd) 1 else 0
        line.chapterPosition until line.chapterPosition + size
    }

    /** 停在卡片上时定位到它紧邻的正文边界。 */
    fun toBody(position: Int, cards: Sequence<IntRange>): Int {
        var result = position
        for (range in cards) {
            if (range.first >= position) break
            result -= minOf(position - range.first, range.last - range.first + 1)
        }
        return result
    }

    /** 新排版逐页到达，累计跳过正文锚点前的卡片。 */
    fun toLayout(position: Int, cards: Sequence<IntRange>): Int {
        var result = position
        for (range in cards) {
            if (range.first > result) break
            result += range.last - range.first + 1
        }
        return result
    }
}
