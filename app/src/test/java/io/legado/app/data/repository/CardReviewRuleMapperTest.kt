package io.legado.app.data.repository

import com.google.gson.Gson
import io.legado.app.data.entities.BookSource
import io.legado.app.domain.model.ReviewCardPlacement
import io.legado.app.domain.model.ReviewCardRequest
import io.legado.app.domain.model.ReviewCardRules
import io.legado.app.domain.model.ReviewCardTypeRule
import kotlinx.coroutines.test.runTest
import org.junit.Assert.*
import org.junit.Test

class CardReviewRuleMapperTest {
    private val gson = Gson()

    private fun source(cardRules: String): BookSource = gson.fromJson(
        """{"bookSourceUrl":"https://example.test","ruleReview":{"contentRule":"keep legacy","cardRules":$cardRules}}""",
        BookSource::class.java,
    )

    @Test fun nullKindDefaultsOnlyThatKindAndDoesNotMutateSource() {
        val source = source("""{"godReview":null,"authorSay":{"provider":"rule","listRule":"rows","payloadRule":"payload"}}""")
        val rules = CardReviewRuleMapper.fromEntity(source.ruleReview?.cardRules)
        assertEquals(ReviewCardTypeRule(), rules.types.getValue("godReview"))
        assertEquals("rule", rules.types.getValue("authorSay").provider)
        assertEquals("payload", rules.types.getValue("authorSay").payloadRule)
        assertNull(source.ruleReview?.cardRules?.godReview)
        assertEquals("keep legacy", source.ruleReview?.contentRule)
    }

    @Test fun explicitNullFieldsAreNormalizedWithoutResettingOtherKinds() {
        val rules = CardReviewRuleMapper.fromEntity(source("""{"chapterUrl":null,"godReview":{"provider":null,"listRule":null,"payloadRule":null,"paragraphIndexRule":null,"siteParagraphIdRule":null},"chapterSay":{"provider":"rule","listRule":"items","payloadRule":"json"}}""").ruleReview?.cardRules)
        assertEquals("", rules.chapterUrl)
        assertEquals(ReviewCardTypeRule(), rules.types.getValue("godReview"))
        assertEquals("items", rules.types.getValue("chapterSay").listRule)
    }

    @Test fun configuredRuleWithNullSelectorsFailsOnlyItsOwnKind() = runTest {
        val rules = CardReviewRuleMapper.fromEntity(source("""{"godReview":{"provider":"rule","listRule":null,"payloadRule":null,"paragraphIndexRule":null},"authorSay":null}""").ruleReview?.cardRules)
        val existing = listOf(ReviewCardPlacement("godReview", "old god", 1),
            ReviewCardPlacement("authorSay", "old author", null))
        val result = RuleReviewCardRepository(fetch = { error("must not request") },
            parse = { _, _, _, _ -> error("must validate first") }).load(
            ReviewCardRequest("test", "", "https://example.test/chapter", 1, rules, existing))
        assertEquals(existing, result.cards)
        assertEquals("missing_fields", result.diagnostics.first { it.kind == "godReview" }.reason)
        assertEquals("body", result.diagnostics.first { it.kind == "authorSay" }.status)
    }

    @Test fun normalizedEditorRoundTripPreservesUnrelatedAndValidRules() {
        val source = source("""{"authorReview":null,"chapterSay":{"provider":"rule","listRule":"chapterRows","payloadRule":"json"}}""")
        val draft = CardReviewRuleMapper.fromEntity(source.ruleReview?.cardRules)
        source.ruleReview = source.ruleReview?.copy(cardRules = CardReviewRuleMapper.toEntity(draft))
        val restored = gson.fromJson(gson.toJson(source), BookSource::class.java)
        assertEquals(draft, CardReviewRuleMapper.fromEntity(restored.ruleReview?.cardRules))
        assertEquals("keep legacy", restored.ruleReview?.contentRule)
        assertEquals("chapterRows", draft.types.getValue("chapterSay").listRule)
    }

    @Test fun nullWholeCardGroupKeepsDefaultProviders() {
        val rules = CardReviewRuleMapper.fromEntity(source("null").ruleReview?.cardRules)
        assertEquals(ReviewCardRules(), rules)
    }
}
