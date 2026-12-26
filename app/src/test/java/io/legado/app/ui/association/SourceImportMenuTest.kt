package io.legado.app.ui.association

import android.content.res.Resources
import android.view.MenuItem
import io.legado.app.R
import io.legado.app.constant.PreferKey
import io.mockk.every
import io.mockk.mockk
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SourceImportMenuTest {
    @Test
    fun selectionTextUsesCandidateStateNotJustTheTwoCounts() {
        val resources = mockk<Resources>()
        every { resources.getString(R.string.select_cancel_count, 0, 2) } returns "pending"
        every { resources.getString(R.string.select_all_count, 1, 2) } returns "partial"
        every { resources.getString(R.string.select_cancel_count, 2, 2) } returns "all"
        val candidates = ImportCandidates<Int, Int>()
        candidates.addAll(listOf(1, 2))
        assertEquals("pending", candidates.selectionText(resources))
        candidates.compare({ if (it == 1) null else it })
        assertEquals("partial", candidates.selectionText(resources))
        candidates.toggleSelection()
        assertEquals("all", candidates.selectionText(resources))
    }

    @Test
    fun bindPreferencesReflectsStoredValuesAndLocalLocateState() {
        val menu = SourceImportMenu { _, _ -> error("unexpected preference") }
        val items = listOf(
            R.id.menu_keep_original_name, R.id.menu_keep_group, R.id.menu_keep_enable,
            R.id.menu_show_comment, R.id.menu_enable_locate
        ).associateWith {
            item(it, checked = it != R.id.menu_keep_original_name && it != R.id.menu_keep_enable)
        }
        menu.bindPreferences(items::get, true, false, true, false, canShowLocate = false)
        assertTrue(items.getValue(R.id.menu_keep_original_name).isChecked)
        assertFalse(items.getValue(R.id.menu_keep_group).isChecked)
        assertTrue(items.getValue(R.id.menu_keep_enable).isChecked)
        assertFalse(items.getValue(R.id.menu_show_comment).isChecked)
        val locate = items.getValue(R.id.menu_enable_locate)
        assertFalse(locate.isVisible)
        assertFalse(locate.isChecked)

        menu.bindPreferences(items::get, true, false, true, false, canShowLocate = true)
        assertTrue(locate.isVisible)
        menu.toggle(locate) { }
        val rebound = item(R.id.menu_enable_locate)
        menu.bindPreferences(
            { if (it == R.id.menu_enable_locate) rebound else null },
            false, true, false, true, canShowLocate = true
        )
        assertTrue(rebound.isVisible)
        assertTrue(rebound.isChecked)
    }

    @Test
    fun keepPreferencesUseOriginalKeysAndOnlyCommentAndLocateRefreshRows() {
        val writes = mutableMapOf<String, Boolean>()
        val menu = SourceImportMenu { key, value -> writes[key] = value }
        var refreshes = 0
        menu.toggle(item(R.id.menu_keep_original_name)) { refreshes++ }
        menu.toggle(item(R.id.menu_keep_group, checked = true)) { refreshes++ }
        menu.toggle(item(R.id.menu_keep_enable)) { refreshes++ }
        assertEquals(
            mapOf(
                PreferKey.importKeepName to true,
                PreferKey.importKeepGroup to false,
                PreferKey.importKeepEnable to true
            ),
            writes
        )
        assertEquals(0, refreshes)

        menu.toggle(item(R.id.menu_show_comment)) { refreshes++ }
        assertEquals(true, writes[PreferKey.importShowComment])
        assertEquals(1, refreshes)
        menu.toggle(item(R.id.menu_enable_locate)) { refreshes++ }
        assertTrue(menu.enableLocate)
        assertFalse(SourceImportMenu { _, _ -> }.enableLocate)
        assertEquals(2, refreshes)
        assertEquals(4, writes.size)
    }

    @Test
    fun sourceSpecificActionsAreNotPreferenceToggles() {
        val menu = SourceImportMenu { _, _ -> error("unexpected preference") }
        listOf(R.id.menu_select_new_source, R.id.menu_select_update_source, R.id.menu_new_group).forEach {
            val item = item(it)
            menu.toggle(item) { error("unexpected refresh") }
            assertFalse(item.isChecked)
        }
    }

    private fun item(id: Int, checked: Boolean = false): MenuItem {
        val item = mockk<MenuItem>()
        var current = checked
        var visible = true
        every { item.itemId } returns id
        every { item.isVisible } answers { visible }
        every { item.setVisible(any()) } answers {
            visible = firstArg<Boolean>()
            item
        }
        every { item.isChecked } answers { current }
        every { item.setChecked(any()) } answers {
            current = firstArg<Boolean>()
            item
        }
        return item
    }
}
