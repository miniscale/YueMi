package io.legado.app.help.config

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream

class ThemeImportBudgetTest {
    @Test
    fun boundedCopyRejectsExpandedEntryAndKeepsOutputBounded() {
        val output = ByteArrayOutputStream()
        assertThrows(IllegalArgumentException::class.java) {
            ThemeImportBudget.copy(ByteArrayInputStream(ByteArray(17)), output, 16)
        }
        assertEquals(16, output.size())
    }

    @Test
    fun overLimitRejectedBeforeCallerCanCommit() {
        var committed = false
        assertThrows(IllegalArgumentException::class.java) {
            ThemeImportBudget.read(ByteArrayInputStream(ByteArray(5)), 4)
            committed = true
        }
        assertEquals(false, committed)
    }

    @Test
    fun boundedReadAcceptsExactLimitAndRejectsOverLimit() {
        assertEquals("1234", ThemeImportBudget.read(ByteArrayInputStream("1234".toByteArray()), 4).decodeToString())
        assertThrows(IllegalArgumentException::class.java) {
            ThemeImportBudget.read(ByteArrayInputStream("12345".toByteArray()), 4)
        }
    }
}
