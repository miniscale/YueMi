package io.legado.app.ui.code

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class RuleSearchMatchLocatorTest {
    @Test
    fun recalculatesMatchAfterTextBeforeItChanges() {
        assertEquals(11, RuleSearchMatchLocator.locate("new prefix needle", "needle", 0))
    }

    @Test
    fun retainsSelectedOccurrenceWhenQueryAppearsMoreThanOnce() {
        assertEquals(4, RuleSearchMatchLocator.locate("x x x", "x", 2))
    }

    @Test
    fun missingOrInvalidOccurrenceDoesNotReturnStalePosition() {
        assertNull(RuleSearchMatchLocator.locate("edited text", "needle", 0))
        assertNull(RuleSearchMatchLocator.locate("needle", "needle", -1))
    }

    @Test
    fun greekSigmaVariantsKeepOriginalStringOffsets() {
        val text = "σς"
        assertEquals(listOf(0, 1), RuleSearchMatchLocator.locateAll(text, "ς"))
        assertEquals(1, RuleSearchMatchLocator.locate(text, "ς", 1))
    }
}
