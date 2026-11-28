package io.legado.app.help.http

import com.script.rhino.ScriptPermission
import com.script.rhino.ScriptPermissionPolicy
import io.legado.app.utils.NetworkUtils
import io.mockk.every
import io.mockk.mockkObject
import io.mockk.unmockkAll
import io.mockk.verify
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Before
import org.junit.Test

class ScriptCookieStoreTest {
    private val previousPolicy = ScriptPermissionPolicy.isAllowed
    private val denied = mutableSetOf<ScriptPermission>()

    @Before
    fun setUp() {
        ScriptPermissionPolicy.isAllowed = { it !in denied }
        mockkObject(CookieStore, CookieManager, NetworkUtils)
    }

    @After
    fun tearDown() {
        ScriptPermissionPolicy.isAllowed = previousPolicy
        unmockkAll()
    }

    @Test
    fun deniedReadBlocksBothGetterFormsBeforeStorageAccess() {
        denied += ScriptPermission.COOKIE_READ
        assertThrows(SecurityException::class.java) { ScriptCookieStore.getCookie("https://example.org") }
        assertThrows(SecurityException::class.java) { ScriptCookieStore.getKey("https://example.org", "a") }
        verify(exactly = 0) { CookieStore.getCookie(any()) }
        verify(exactly = 0) { CookieManager.getCookieNoSession(any()) }
    }

    @Test
    fun webCookieAndEmptyWriteRequireDeletePermission() {
        denied += ScriptPermission.COOKIE_DELETE
        assertThrows(SecurityException::class.java) { ScriptCookieStore.setWebCookie("https://example.org", "a=b") }
        assertThrows(SecurityException::class.java) { ScriptCookieStore.setCookie("https://example.org", " ") }
        assertThrows(SecurityException::class.java) { ScriptCookieStore.removeCookie("https://example.org") }
        verify(exactly = 0) { CookieStore.setWebCookie(any(), any()) }
        verify(exactly = 0) { CookieStore.setCookie(any(), any()) }
    }

    @Test
    fun readWithoutDeleteDoesNotUseTheDestructiveOversizeGetter() {
        denied += ScriptPermission.COOKIE_DELETE
        val cookie = "a=" + "b".repeat(5000)
        val map = mutableMapOf("a" to "b".repeat(5000))
        every { NetworkUtils.getSubDomain(any()) } returns "example.org"
        every { CookieManager.getCookieNoSession(any()) } returns cookie
        every { CookieManager.getSessionCookie(any()) } returns null
        every { CookieManager.mergeCookiesToMap(cookie, null) } returns map
        every { CookieStore.mapToCookie(map) } returns cookie
        assertEquals(cookie, ScriptCookieStore.getCookie("https://example.org"))
        verify(exactly = 0) { CookieStore.getCookie(any()) }
        verify(exactly = 0) { CookieStore.removeCookie(any()) }
    }

    @Test
    fun defaultReadPreservesExistingCookieBehavior() {
        every { CookieStore.getCookie(any()) } returns "a=b"
        assertEquals("a=b", ScriptCookieStore.getCookie("https://example.org"))
        verify(exactly = 1) { CookieStore.getCookie("https://example.org") }
    }
}
