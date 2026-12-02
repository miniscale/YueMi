package io.legado.app.web

import org.junit.Assert.*
import org.junit.Test

class WebServiceAuthTest {
    @Test
    fun defaultsAndLegacyFalseRequireAuthenticationUntilExplicitOptOut() {
        assertTrue(WebServiceAuth.isEnabled(null, false))
        assertTrue(WebServiceAuth.isEnabled(false, false))
        assertTrue(WebServiceAuth.isEnabled(true, false))
        assertFalse(WebServiceAuth.isEnabled(false, true))
        assertTrue(WebServiceAuth.isEnabled(true, true))
        assertTrue(WebServiceAuth.isEnabled(null, true))
    }

    @Test
    fun generatedTokensAreIndependent256BitHexValues() {
        val tokens = List(100) { WebServiceAuth.newToken() }
        assertEquals(100, tokens.toSet().size)
        assertTrue(tokens.all { it.matches(Regex("[0-9a-f]{64}")) })
    }

    @Test
    fun supportsExistingQueryBearerAndTokenHeaderWithSamePrecedence() {
        val expected = "custom-token"
        assertTrue(WebServiceAuth.isAuthorized(true, expected, mapOf("token" to listOf(expected)), emptyMap()))
        assertTrue(WebServiceAuth.isAuthorized(true, expected, emptyMap(), mapOf("authorization" to "Bearer $expected")))
        assertTrue(WebServiceAuth.isAuthorized(true, expected, emptyMap(), mapOf("token" to expected)))
        assertFalse(WebServiceAuth.isAuthorized(true, expected, mapOf("token" to listOf("wrong")), mapOf("token" to expected)))
    }

    @Test
    fun missingWrongBlankAndMalformedCredentialsFailClosed() {
        listOf(emptyMap(), mapOf("token" to ""), mapOf("token" to "wrong"),
            mapOf("authorization" to "Basic custom-token"), mapOf("authorization" to "custom-token")
        ).forEach { headers ->
            assertFalse(WebServiceAuth.isAuthorized(true, "custom-token", emptyMap(), headers))
        }
        assertFalse(WebServiceAuth.isAuthorized(true, "", emptyMap(), mapOf("token" to "")))
        assertTrue(WebServiceAuth.isAuthorized(false, "custom-token", emptyMap(), emptyMap()))
    }
}
