package io.legado.app.ui.main.homepage

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ModuleLoadGenerationsTest {
    @Test
    fun `late ranking result cannot borrow refreshed module identity`() {
        val generations = ModuleLoadGenerations()
        val module = generations.next("module")
        val tab = generations.next("module_tab_0")
        generations.next("module")
        assertFalse(generations.isCurrent("module_tab_0", tab, "module", module))
        val newModule = generations.current("module")
        assertTrue(generations.isCurrent("module_tab_0", tab, "module", newModule))
        generations.next("module_tab_0")
        assertFalse(generations.isCurrent("module_tab_0", tab, "module", newModule))
    }

    @Test
    fun `old refresh animation cannot finish a newer refresh`() {
        val generations = ModuleLoadGenerations()
        val old = generations.next("refresh")
        val current = generations.next("refresh")
        assertFalse(generations.isCurrent("refresh", old))
        assertTrue(generations.isCurrent("refresh", current))
    }

    @Test
    fun `refresh rejects old append success failure and cleanup token`() {
        val generations = ModuleLoadGenerations()
        val append = generations.next("module")
        generations.invalidateAll()
        val refresh = generations.next("module")
        assertFalse(generations.isCurrent("module", append))
        assertTrue(generations.isCurrent("module", refresh))
    }

    @Test
    fun `module refresh invalidates ranking tabs without affecting another module`() {
        val generations = ModuleLoadGenerations()
        val module = generations.next("module")
        val tab = generations.next("module_tab_0")
        val other = generations.next("other")
        generations.next("module")
        assertFalse(generations.isCurrent("module", module))
        assertTrue(generations.isCurrent("module_tab_0", tab))
        assertTrue(generations.isCurrent("other", other))
    }
}
