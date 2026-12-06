package io.legado.app.help.http

import io.legado.app.data.AppDatabase
import io.legado.app.data.appDb
import io.legado.app.data.dao.CookieDao
import io.mockk.*
import okhttp3.Cookie
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.Request
import okhttp3.Response
import okhttp3.Protocol
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test

class CookieStoreScopeTest {
    @get:org.junit.Rule val publicSuffix = CookiePublicSuffixFixture()
    private val dao = mockk<CookieDao>(relaxed = true)
    private val login = "https://login.example.com/private/login".toHttpUrl()

    @Before fun setUp() {
        val database = mockk<AppDatabase>()
        every { database.cookieDao } returns dao
        mockkStatic("io.legado.app.data.AppDatabaseKt")
        every { appDb } returns database
        every { dao.get(any()) } returns null
        every { dao.getOkHttpCookies() } returns emptyList()
        CookieStore.clear()
        // clear 只清 Cookie，不重置单例加载标记；每个用例都从冷启动状态开始。
        CookieStore::class.java.getDeclaredField("authenticationLoaded").apply {
            isAccessible = true
            setBoolean(CookieStore, false)
        }
    }

    @After fun tearDown() {
        CookieStore.clear()
        unmockkStatic("io.legado.app.data.AppDatabaseKt")
    }

    @Test fun responseEntryAndRedirectUseScopedValues() {
        val request = Request.Builder().url(login).header("CookieJar", "1").build()
        val response = Response.Builder().request(request).protocol(Protocol.HTTP_1_1)
            .code(200).message("OK")
            .addHeader("Set-Cookie", "sid=host; Secure; Path=/private")
            .addHeader("Set-Cookie", "sid=shared; Domain=example.com; Path=/; Max-Age=3600")
            .build()
        CookieManager.saveResponse(response)
        val loaded = CookieManager.loadRequest(request)
        assertEquals("sid=host; sid=shared", loaded.header("Cookie"))
        val redirected = loaded.newBuilder().url("http://media.example.com/").build()
        assertEquals("sid=shared", CookieManager.loadRequest(redirected).header("Cookie"))
        assertEquals("sid=shared", CookieStore.getCookie("https://login.example.com/public"))
        CookieManager.saveResponse(response.newBuilder().removeHeader("Set-Cookie")
            .addHeader("Set-Cookie", "sid=; Domain=example.com; Path=/; Max-Age=0").build())
        assertEquals("", CookieStore.getCookie("https://media.example.com/"))
        assertEquals("sid=host", CookieStore.getCookie(login.toString()))
    }

    @Test fun manualWebViewExportRetainsExactHostSecureSessionAndOverridesAutomaticNames() {
        CookieStore.saveAutomatic(login, listOf(
            Cookie.parse(login, "sid=automatic; Domain=example.com; Path=/private; Secure; Max-Age=3600")!!,
            Cookie.parse(login, "other=keep; Path=/; Secure; HttpOnly; Max-Age=3600")!!
        ))
        CookieStore.setCookie(login.toString(), "sid=manual")
        val exported = CookieStore.webViewCookies(login)
        val live = exported.filter { it.expiresAt > System.currentTimeMillis() }
        val manual = live.single { it.name == "sid" }
        assertEquals("manual", manual.value)
        assertEquals(login.host, manual.domain)
        assertTrue(manual.hostOnly)
        assertTrue(manual.secure)
        assertFalse(manual.persistent)
        assertEquals("/", manual.path)
        assertTrue(live.single { it.name == "other" }.httpOnly)
        assertTrue(exported.any { it.name == "sid" && it.domain == "example.com" && it.path == "/private" && it.expiresAt <= System.currentTimeMillis() })
        assertTrue(CookieStore.webViewCookies("https://media.example.com/private".toHttpUrl()).none { it.value == "manual" })
        assertTrue(CookieStore.webViewCookies("http://login.example.com/private".toHttpUrl()).none { it.value == "manual" })
    }

    @Test fun firstReadOfEmptyCookieScopesDoesNotChangeAuthenticationDigest() {
        val before = CookieStore.authenticationFingerprint()
        assertEquals("", CookieStore.getCookie(login.toString()))
        assertEquals(before, CookieStore.authenticationFingerprint())

        val otherSource = "https://reviews.other.test/chapter".toHttpUrl()
        assertTrue(CookieStore.automatic(otherSource).isEmpty())
        assertEquals(before, CookieStore.authenticationFingerprint())
        assertTrue(CookieStore.webViewCookies("https://webview.third.test/".toHttpUrl()).isEmpty())
        assertEquals(before, CookieStore.authenticationFingerprint())

        CookieStore.saveAutomatic(login, listOf(Cookie.parse(login, "sid=one; Path=/private")!!))
        val signedIn = CookieStore.authenticationFingerprint()
        assertNotEquals(before, signedIn)
        assertEquals("", CookieStore.getCookie("https://unused.fourth.test/"))
        assertEquals(signedIn, CookieStore.authenticationFingerprint())
    }

    @Test fun removingLastAutomaticCookieRestoresEmptyAuthenticationDigest() {
        val empty = CookieStore.authenticationFingerprint()
        CookieStore.saveAutomatic(login, listOf(Cookie.parse(login, "sid=one; Path=/private")!!))
        assertNotEquals(empty, CookieStore.authenticationFingerprint())
        CookieStore.removeCookie(login.toString())
        assertEquals(empty, CookieStore.authenticationFingerprint())
    }

    @Test fun authenticationDigestTracksPathSessionAndManualWithoutRepeatedSql() {
        val empty = CookieStore.authenticationFingerprint()
        CookieStore.saveAutomatic(login, listOf(Cookie.parse(login, "sid=one; Path=/private")!!))
        val session = CookieStore.authenticationFingerprint()
        assertNotEquals(empty, session)
        assertEquals("", CookieStore.getCookie("https://login.example.com/"))
        CookieStore.saveAutomatic(login, listOf(Cookie.parse(login, "sid=two; Path=/private")!!))
        assertNotEquals(session, CookieStore.authenticationFingerprint())
        val automatic = CookieStore.authenticationFingerprint()
        CookieStore.setCookie("http://media.example.com/", "manual=secret")
        val manual = CookieStore.authenticationFingerprint()
        assertNotEquals(automatic, manual)
        assertEquals(64, manual.length)
        assertFalse(manual.contains("secret"))
        CookieStore.removeCookie("http://media.example.com/")
        assertNotEquals(manual, CookieStore.authenticationFingerprint())
        repeat(3) { CookieStore.authenticationFingerprint() }
        verify(atMost = 1) { dao.getOkHttpCookies() }
    }
}
