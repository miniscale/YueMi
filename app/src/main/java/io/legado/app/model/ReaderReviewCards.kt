package io.legado.app.model

import io.legado.app.constant.AppPattern
import io.legado.app.domain.model.ReviewCardPlacement
import io.legado.app.domain.model.ReviewCardRules

/** Immutable view of the exact normalized paragraphs supplied to the reader layout. */
internal object ReaderReviewCards {
    // Optional network enrichment must not spend the explicit rule tester's 30-second budget.
    const val OPTIONAL_REQUEST_TIMEOUT_MILLIS = 1_200L

    private data class Image(val start: Int, val end: Int, val source: String)

    data class Snapshot(val paragraphs: List<String>, val paragraphCount: Int, val existing: List<ReviewCardPlacement>) {
        /** Auth failures discard every card, but may not prevent the still-current body from layout. */
        suspend fun mergeLoaded(
            visibleKinds: Set<String>,
            validateLayout: suspend () -> Unit,
            load: suspend () -> io.legado.app.domain.model.ReviewCardResult,
        ): List<String> {
            val cards = try {
                load().cards
            } catch (_: io.legado.app.data.repository.ReviewCardContextChangedException) {
                // Existing body cards may belong to the previous account as well.
                emptyList()
            }
            validateLayout()
            return merge(cards, visibleKinds)
        }

        /** Gateway results are a complete selection: empty success must remove previous cards too. */
        fun merge(cards: List<ReviewCardPlacement>, visibleKinds: Set<String>): List<String> {
            val selected = cards.filter { it.kind in visibleKinds && NativeReviewCard.parse(it.source)?.kind == it.kind }
                .map { if (it.kind in ReviewCardRules.paragraphKinds) it else it.copy(paragraphIndex = null) }
                .distinctBy { Triple(it.kind, it.paragraphIndex, it.source) }
            val positioned = selected.filter { it.kind in ReviewCardRules.paragraphKinds && it.paragraphIndex in 1..paragraphCount }
                .groupBy { it.paragraphIndex }
            val result = mutableListOf<String>()
            var bodyIndex = 0
            paragraphs.forEach { paragraph ->
                val clean = removeCards(paragraph)
                // Preserve intentional blank rows; remove only rows made empty by card removal.
                if (clean.isNotBlank() || clean == paragraph) {
                    result += clean
                    if (isBodyParagraph(clean)) {
                        bodyIndex++
                        positioned[bodyIndex]?.forEach { result += image(it.source) }
                    }
                }
            }
            selected.filter { it.kind !in ReviewCardRules.paragraphKinds }.forEach { result += image(it.source) }
            return result
        }
    }

    /** For already-normalized plain content. Reader production code uses ContentProcessor.textList. */
    fun snapshotFromContent(content: String): Snapshot = snapshot(content.split('\n').map { it.trim() })

    fun snapshot(paragraphs: List<String>): Snapshot {
        var bodyIndex = 0
        val existing = mutableListOf<ReviewCardPlacement>()
        paragraphs.forEach { paragraph ->
            if (isBodyParagraph(removeCards(paragraph))) bodyIndex++
            images(paragraph).forEach { image ->
                NativeReviewCard.parse(image.source)?.let { card ->
                    existing += ReviewCardPlacement(card.kind, image.source,
                        bodyIndex.takeIf { it > 0 && card.kind in ReviewCardRules.paragraphKinds },
                        (card as? NativeReviewCard.Review)?.paragraphId.orEmpty())
                }
            }
        }
        return Snapshot(paragraphs.toList(), bodyIndex, existing.distinctBy { Triple(it.kind, it.paragraphIndex, it.source) })
    }

    private fun removeCards(value: String): String {
        val cards = images(value).filter { NativeReviewCard.parse(it.source) != null }
        if (cards.isEmpty()) return value
        val result = StringBuilder(value)
        cards.asReversed().forEach { result.delete(it.start, it.end) }
        return result.toString()
    }

    private fun isBodyParagraph(value: String): Boolean {
        val text = value.trim()
        if (text.isEmpty() || text.startsWith("<usehtml>", true) || text.startsWith("<html", true) ||
            text.startsWith("<title", true) || text.startsWith("[newpage]", true)) return false
        var withoutImages = text
        images(text).asReversed().forEach { withoutImages = withoutImages.removeRange(it.start, it.end) }
        return withoutImages.isNotBlank()
    }

    private fun images(value: String): List<Image> {
        val result = mutableListOf<Image>()
        val matcher = AppPattern.imgPattern.matcher(value)
        while (matcher.find()) result += Image(matcher.start(), matcher.end(), matcher.group(1))
        // Older imported chapters may use single quotes around an otherwise identical carrier.
        SINGLE_IMAGE.findAll(value).forEach { match ->
            if (result.none { match.range.first < it.end && match.range.last >= it.start }) {
                result += Image(match.range.first, match.range.last + 1, match.groupValues[1])
            }
        }
        return result.sortedBy { it.start }
    }

    private fun image(source: String) = "<img src=\"$source\">"
    private val SINGLE_IMAGE = Regex("<img[^>]*src='([^']*)'[^>]*>", RegexOption.IGNORE_CASE)
}
