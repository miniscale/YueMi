package io.legado.app.help.config

import org.junit.Assert.*
import org.junit.Test

class NativeReviewCardTemplateImportRequestsTest {
    @Test fun requestCarriesOnlyValidatedTemplateAndPackageMetadataAndIsConsumedOnce() {
        val store = NativeReviewCardTemplateImportRequests.Store()
        val token = store.stage("{\"v\":1,\"cornerRadiusEm\":2}", "old-package", "Old package")
        assertEquals(36, token.length)
        assertFalse(token.contains("cornerRadiusEm"))
        assertNotNull(store.peek(token))
        assertEquals(store.peek(token), store.peek(token))
        val request = requireNotNull(store.consume(token))
        assertNull(store.peek(token))
        assertEquals("old-package", request.packageId)
        assertEquals("Old package", request.packageName)
        assertEquals(2f, request.template.cornerRadiusEm)
        assertNull(store.consume(token))
        assertNull(store.consume(null))
        assertNull(store.consume("unknown"))
    }

    @Test fun rejectsAbsentMalformedFutureDuplicateAndPersonalSettingsFields() {
        val store = NativeReviewCardTemplateImportRequests.Store()
        listOf("", " ", "{}", "{\"v\":2}", "{\"v\":1,\"v\":1}",
            "{\"v\":1,\"typography\":{}}", "{\"v\":1,\"showTypes\":[]}",
            "{\"v\":1,\"convertLegacySvg\":true}", "{\"v\":1} trailing",
            "{\"v\":1,\"cornerRadiusEm\":9}", "{\"v\":1}" + " ".repeat(32_768)).forEach { raw ->
            assertThrows(IllegalArgumentException::class.java) { store.stage(raw, "id", "name") }
        }
    }

    @Test fun expiresAtTenMinutesAndEvictsOldestBeyondEightRequests() {
        var now = 0L
        val store = NativeReviewCardTemplateImportRequests.Store { now }
        val expired = store.stage("{\"v\":1}", "id", "name")
        now = 600_000_000_000L
        assertNull(store.consume(expired))
        val tokens = (0..8).map { store.stage("{\"v\":1}", "id$it", "name$it") }
        assertNull(store.consume(tokens.first()))
        tokens.drop(1).forEach { assertNotNull(store.consume(it)) }
    }
}
