package io.legado.app.ui.code

import org.junit.Assert.assertEquals
import org.junit.Test

class RuleSwitchActionTest {
    private fun decide(tab: String, field: String, text: String, writable: Boolean = true) =
        RuleSwitchAction.decide("search" to "name", tab to field, writable, "old", StringBuilder(text))

    @Test
    fun selectingCurrentFieldNeverReloadsSourceSnapshot() {
        assertEquals(RuleSwitchAction.LOCATE, decide("search", "name", "draft"))
        assertEquals(RuleSwitchAction.LOCATE, decide("search", "name", "old"))
    }

    @Test
    fun sameKeyInDifferentTabStillNeedsConfirmation() {
        assertEquals(RuleSwitchAction.CONFIRM, decide("explore", "name", "draft"))
    }

    @Test
    fun clearingFieldIsAnUnsavedChange() {
        assertEquals(RuleSwitchAction.CONFIRM, decide("search", "author", ""))
    }

    @Test
    fun unchangedOrReadOnlyTextCanSwitchDirectly() {
        assertEquals(RuleSwitchAction.LOAD, decide("search", "author", "old"))
        assertEquals(RuleSwitchAction.LOAD, decide("search", "author", "preview", false))
    }
}
