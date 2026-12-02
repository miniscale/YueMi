package io.legado.app.help.config

import org.junit.Assert.*
import org.junit.Test

class NavigationBarIdentityTest {
    @Test
    fun repeatedImportsAlwaysGetFreshIdentity() {
        val existing = mutableSetOf("custom_exported")
        repeat(100) {
            val id = newNavigationBarId()
            assertTrue(id.startsWith("custom_"))
            assertTrue(existing.add(id))
        }
    }

    @Test
    fun legacyDuplicatesKeepFirstIdentityAndAllEntries() {
        val ids = listOf("builtin_default_day", "builtin_default_night", "custom_saved", "custom_saved", "", "builtin_default_day", null)
        val repaired = uniqueNavigationBarIds(ids)
        assertEquals(ids.size, repaired.size)
        assertEquals(repaired.size, repaired.toSet().size)
        assertEquals(ids.take(3), repaired.take(3))
        assertTrue(repaired.drop(3).all { it.startsWith("custom_") })
        assertEquals(repaired, uniqueNavigationBarIds(repaired))
    }
}
