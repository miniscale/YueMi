package io.legado.app.help.http

import okhttp3.Request
import org.junit.Assert.*
import org.junit.Test

class CookieRequestPolicyTest {
    @Test fun redirectsRecomputeAutomaticCookiesAndDropCrossOriginExplicitHeader() {
        val original = Request.Builder().url("https://login.example.com/account")
            .header("CookieJar", "1").header("Cookie", "explicit=yes").build()
        val first = CookieRequestPolicy.load(original) { "sid=account; sid=root" }
        assertEquals("sid=account; sid=root; explicit=yes", first.header("Cookie"))
        val redirected = first.newBuilder().url("https://media.example.com/").removeHeader("CookieJar").build()
        assertTrue(CookieRequestPolicy.isEnabled(redirected))
        val second = CookieRequestPolicy.load(redirected) { "public=ok" }
        assertEquals("public=ok", second.header("Cookie"))
        val downgrade = first.newBuilder().url("http://login.example.com/account").build()
        assertNull(CookieRequestPolicy.load(downgrade) { "" }.header("Cookie"))
    }

    @Test fun pathRedirectDoesNotReclassifyInjectedCookieAsManual() {
        val original = Request.Builder().url("https://login.example.com/account").build()
        val first = CookieRequestPolicy.load(original) { "sid=account" }
        val redirected = first.newBuilder().url("https://login.example.com/public").build()
        assertNull(CookieRequestPolicy.load(redirected) { "" }.header("Cookie"))
    }

    @Test fun explicitOverrideDoesNotCollapseOtherAutomaticDuplicates() {
        assertEquals("sid=account; sid=root; user=manual", CookieRequestPolicy.overlay(
            "sid=account; user=auto; sid=root", listOf("user=manual")))
    }

    @Test fun manualAuthenticationStateTracksReplacementAndRemovalAcrossScopes() {
        val manual = ManualCookieJar()
        val empty = manual.authenticationState()
        manual.set("https://login.example.com/a", "sid=one")
        val first = manual.authenticationState()
        assertNotEquals(empty, first)
        manual.replace("https://login.example.com/private", "sid=two")
        val replaced = manual.authenticationState()
        assertNotEquals(first, replaced)
        manual.set("http://media.example.com/", "session=other")
        assertNotEquals(replaced, manual.authenticationState())
        manual.remove("http://media.example.com/", "session")
        assertEquals("", manual.get("http://media.example.com/"))
        manual.clear()
        assertEquals(empty, manual.authenticationState())
    }

    @Test fun manualValuesAreExactHostAndSchemeSessions() {
        val manual = ManualCookieJar()
        manual.set("https://login.example.com/a", "sid=one")
        manual.replace("https://login.example.com/b", "sid=two; extra=yes")
        assertEquals("sid=two; extra=yes", manual.get("https://login.example.com/"))
        assertEquals("", manual.get("http://login.example.com/"))
        assertEquals("", manual.get("https://media.example.com/"))
        assertEquals("", manual.get("login.example.com"))
        assertEquals("", ManualCookieJar().get("https://login.example.com/"))
    }
}
