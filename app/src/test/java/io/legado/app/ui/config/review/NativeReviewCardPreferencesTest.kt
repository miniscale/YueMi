package io.legado.app.ui.config.review

import io.legado.app.model.NativeReviewCardTypography
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class NativeReviewCardPreferencesTest {
    @Test
    fun decimalPlacesRetainHistoricalFloatPrecision() {
        assertEquals(2, reviewCardDecimalPlaces(12.16f))
        assertEquals(3, reviewCardDecimalPlaces(14.592f))
        assertEquals(2, reviewCardDecimalPlaces(16f))
        assertEquals(7, reviewCardDecimalPlaces(1.2345678f))
        assertEquals(2, reviewCardDecimalPlaces(Float.NaN))
    }

    @Test
    fun threeFieldsValidateTheirOwnUnitsAndBounds() {
        assertTrue(ReviewCardNumberField.SIZE.accepts(1f))
        assertTrue(ReviewCardNumberField.SIZE.accepts(160f))
        assertFalse(ReviewCardNumberField.SIZE.accepts(0.99f))
        assertFalse(ReviewCardNumberField.SIZE.accepts(160.01f))
        assertTrue(ReviewCardNumberField.LINE_SPACING.accepts(0.8f))
        assertTrue(ReviewCardNumberField.LINE_SPACING.accepts(2f))
        assertFalse(ReviewCardNumberField.LINE_SPACING.accepts(0.79f))
        assertFalse(ReviewCardNumberField.LINE_SPACING.accepts(2.01f))
        assertTrue(ReviewCardNumberField.PARAGRAPH_SPACING.accepts(0f))
        assertTrue(ReviewCardNumberField.PARAGRAPH_SPACING.accepts(96f))
        assertFalse(ReviewCardNumberField.PARAGRAPH_SPACING.accepts(-0.1f))
        assertFalse(ReviewCardNumberField.PARAGRAPH_SPACING.accepts(96.01f))
        ReviewCardNumberField.entries.forEach {
            assertFalse(it.accepts(Float.NaN))
            assertFalse(it.accepts(Float.POSITIVE_INFINITY))
        }
    }

    @Test
    fun updatesCopyOnlyTheSelectedFieldAndItem() {
        val item = NativeReviewCardTypography.Item.AUTHOR_SAY_BODY
        val before = NativeReviewCardTypography.Style(13.6f, 1.2f, 4f)
        val config = NativeReviewCardTypography.Config().withStyle(item, before)
        val expected = listOf(before.copy(sizeSp = 14.592f),
            before.copy(lineSpacingMultiplier = 1.5f), before.copy(paragraphSpacingDp = 8f))
        ReviewCardNumberField.entries.zip(listOf(14.592f, 1.5f, 8f)).forEachIndexed { index, (field, value) ->
            val updated = config.withStyle(item, field.update(config[item], value))
            assertEquals(expected[index], updated[item])
            NativeReviewCardTypography.Item.entries.filter { it != item }.forEach {
                assertEquals(config[it], updated[it])
            }
            assertEquals(before, config[item])
        }
    }
}
