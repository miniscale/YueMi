package io.legado.app.help.config

import android.content.SharedPreferences
import com.script.rhino.ScriptPermission
import io.mockk.every
import io.mockk.mockk
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ScriptPermissionSettingsTest {
    private fun preferences(): SharedPreferences {
        val values = mutableMapOf<String, Boolean>()
        val editor = mockk<SharedPreferences.Editor>(relaxed = true)
        val preferences = mockk<SharedPreferences>()
        every { preferences.getBoolean(any(), any()) } answers {
            values[firstArg()] ?: secondArg()
        }
        every { preferences.edit() } returns editor
        every { editor.putBoolean(any(), any()) } answers {
            values[firstArg()] = secondArg()
            editor
        }
        return preferences
    }

    @Test
    fun defaultsPreserveExistingScriptCapabilities() {
        val settings = ScriptPermissionSettings(preferences())
        assertEquals(ScriptPermission.entries.toSet(), settings.permissions.value.keys)
        assertTrue(settings.permissions.value.values.all { it })
    }

    @Test
    fun changesImmediatelyUpdatePolicyAndUiIndependently() {
        val settings = ScriptPermissionSettings(preferences())
        settings.setAllowed(ScriptPermission.COOKIE_WRITE, false)
        assertFalse(settings.isAllowed(ScriptPermission.COOKIE_WRITE))
        assertFalse(settings.permissions.value.getValue(ScriptPermission.COOKIE_WRITE))
        assertTrue(settings.isAllowed(ScriptPermission.COOKIE_READ))
        assertTrue(settings.isAllowed(ScriptPermission.COOKIE_DELETE))
        settings.setAllowed(ScriptPermission.COOKIE_WRITE, true)
        assertTrue(settings.permissions.value.getValue(ScriptPermission.COOKIE_WRITE))
    }

    @Test
    fun savedDecisionsAreRestoredByANewSettingsInstance() {
        val preferences = preferences()
        ScriptPermissionSettings(preferences).setAllowed(ScriptPermission.BOOK_DELETE, false)
        val restored = ScriptPermissionSettings(preferences)
        assertFalse(restored.isAllowed(ScriptPermission.BOOK_DELETE))
        assertFalse(restored.permissions.value.getValue(ScriptPermission.BOOK_DELETE))
    }
}
