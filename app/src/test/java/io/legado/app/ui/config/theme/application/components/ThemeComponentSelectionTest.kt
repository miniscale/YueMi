package io.legado.app.ui.config.theme.application.components

import io.legado.app.help.config.ApplicationThemeManager
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ThemeComponentSelectionTest {
    @Test
    fun cardOnlyDoesNotSelectAnyOrdinaryOrBubbleComponent() {
        val options = ThemeComponentSelection.onlyCardStyle().toImportOptions()
        assertEquals(ApplicationThemeManager.ImportOptions(
            importDayTheme = false, importNightTheme = false,
            importDayTopBar = false, importNightTopBar = false,
            importDayBottomBar = false, importNightBottomBar = false,
            importDayCover = false, importNightCover = false,
            importBubble = false, importCardStyle = true,
        ), options)
    }

    @Test
    fun importOptionsRoundTripKeepsBubbleAndCardIndependent() {
        val options = ApplicationThemeManager.ImportOptions(
            importDayTheme = false, importNightCover = false,
            importBubble = false, importCardStyle = true,
        )
        assertEquals(options, options.toSelection().toImportOptions())
    }

    @Test
    fun missingOrUnselectedCardIsKeepAndOnlyExplicitResetChangesIt() {
        assertFalse(ThemeComponentSelection().requestsCardStyle(hasComponent = false))
        assertTrue(ThemeComponentSelection().requestsCardStyle(hasComponent = true))
        assertFalse(ThemeComponentSelection(cardStyle = ThemeReaderAction.KEEP)
            .requestsCardStyle(hasComponent = true))
        assertTrue(ThemeComponentSelection(cardStyle = ThemeReaderAction.RESET)
            .requestsCardStyle(hasComponent = false))
    }

    @Test
    fun resetNeverAlsoSelectsPackagedReaderComponents() {
        val selection = ThemeComponentSelection(
            bubble = ThemeReaderAction.RESET, cardStyle = ThemeReaderAction.RESET,
        )
        assertFalse(selection.toImportOptions().importBubble)
        assertFalse(selection.toImportOptions().importCardStyle)
    }
}
