package io.legado.app.help.http

import okhttp3.Cookie
import okhttp3.HttpUrl.Companion.toHttpUrl
import org.junit.Assert.*
import org.junit.Test

class ScopedCookieJarTest {
    @get:org.junit.Rule val publicSuffix = CookiePublicSuffixFixture()

    @Test fun publicSuffixDomainIsRejectedByRealParser() {
        assertNull(Cookie.parse(login, "sid=invalid; Domain=com; Path=/"))
    }

    private val login = "https://login.example.com/account/login".toHttpUrl()
    private fun cookie(value: String) = Cookie.parse(login, value)!!

    @Test fun hostSecureAndPathAreEnforced() {
        val jar = ScopedCookieJar()
        jar.save(listOf(cookie("sid=secret; Secure; Path=/account")))
        assertEquals("sid=secret", jar.header(login))
        for (url in listOf("https://media.example.com/account", "http://login.example.com/account", "https://login.example.com/", "https://login.example.com/accounting")) {
            assertEquals(url, "", jar.header(url.toHttpUrl()))
        }
    }

    @Test fun domainAndDuplicatePathsSurvive() {
        val jar = ScopedCookieJar()
        jar.save(listOf(cookie("sid=root; Domain=example.com; Path=/"), cookie("sid=account; Path=/account")))
        assertEquals("sid=account; sid=root", jar.header(login))
        assertEquals("sid=root", jar.header("https://media.example.com/".toHttpUrl()))
    }

    @Test fun persistentRoundTripAndSessionLoss() {
        val jar = ScopedCookieJar()
        jar.save(listOf(cookie("sid=x; Secure; HttpOnly; SameSite=Strict; Path=/account; Max-Age=3600"), cookie("session=y")))
        val loaded = ScopedCookieJar(jar.encodePersistent())
        assertEquals("sid=x", loaded.header(login))
        val before = jar.matching(login).first { it.name == "sid" }
        val after = loaded.matching(login).single()
        assertEquals(before, after)
        assertTrue(after.hostOnly)
        assertTrue(after.secure)
        assertTrue(after.httpOnly)
    }

    @Test fun expirationAndDeletionReplaceOnlySameIdentity() {
        var now = System.currentTimeMillis()
        val jar = ScopedCookieJar(now = { now })
        jar.save(listOf(cookie("sid=root; Path=/; Max-Age=3600"), cookie("sid=other; Path=/account; Max-Age=1")))
        now += 2000
        assertEquals("sid=root", jar.header(login))
        jar.save(listOf(cookie("sid=; Path=/; Max-Age=0")))
        assertEquals("", jar.header(login))
        assertEquals("", ScopedCookieJar(jar.encodePersistent()).header(login))
    }

    @Test fun authenticationStateIncludesSessionsPathsAndExpiresWithoutSendingThem() {
        var now = System.currentTimeMillis()
        val jar = ScopedCookieJar(now = { now })
        val empty = jar.authenticationState()
        jar.save(listOf(cookie("sid=one; Secure; Path=/private; Max-Age=1"), cookie("session=one")))
        val first = jar.authenticationState()
        assertNotEquals(empty, first)
        assertEquals("", jar.header("http://media.example.com/".toHttpUrl()))
        now += 2000
        assertNotEquals(first, jar.authenticationState())
        jar.save(listOf(cookie("session=two")))
        assertNotEquals(first, jar.authenticationState())
    }

    @Test fun persistentValuesLargerThanModifiedUtfLimitRoundTrip() {
        val large = cookie("large=" + "x".repeat(70000) + "; Path=/; Max-Age=3600")
        val jar = ScopedCookieJar()
        jar.save(listOf(large))
        assertEquals(large, ScopedCookieJar(jar.encodePersistent()).matching(login).single())
    }

    @Test fun legacyFlatValuesAreInvalidated() {
        assertEquals("", ScopedCookieJar("sid=legacy").header(login))
        assertEquals("", ScopedCookieJar("cookie-v2:broken").header(login))
    }
}
