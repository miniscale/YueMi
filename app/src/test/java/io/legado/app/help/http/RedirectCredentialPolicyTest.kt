package io.legado.app.help.http

import io.legado.app.lib.cronet.AbsCallBack
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import org.junit.Assert.*
import org.junit.Test

class RedirectCredentialPolicyTest {
    private fun original() = Request.Builder().url("https://login.example/a/start")
        .header("Authorization", "Bearer secret").header("Cookie", "sid=secret")
        .header("Proxy-Authorization", "Basic secret").header("Cookie2", "legacy=secret")
        .header("Host", "login.example").header("X-Public", "keep")
        .post("payload".toRequestBody()).build()

    private fun redirect(request: Request, target: String, code: Int = 307): Request {
        val response = Response.Builder().request(request).protocol(Protocol.HTTP_1_1)
            .code(code).message("redirect").build()
        val method = AbsCallBack.Companion.javaClass.getDeclaredMethod(
            "buildRedirectRequest", Response::class.java, String::class.java, String::class.java
        ).apply { isAccessible = true }
        return method.invoke(AbsCallBack.Companion, response, request.method, target) as Request
    }

    @Test fun cronetDropsCredentialsOnEveryOriginBoundaryAndRedirectStatus() {
        for (code in listOf(301, 302, 307, 308)) {
            for (target in listOf("http://login.example/a", "https://other.example/a", "https://login.example:444/a")) {
                val result = redirect(original(), target, code)
                for (header in listOf("Authorization", "Cookie", "Cookie2", "Proxy-Authorization", "Host")) {
                    assertNull("$code $target leaked $header", result.header(header))
                }
                assertEquals("keep", result.header("X-Public"))
            }
        }
    }

    @Test fun cronetPreservesSameOriginAndResolvesRelativeLocations() {
        for (code in listOf(307, 308)) {
            val request = original()
            val result = redirect(request, "../next", code)
            assertEquals("https://login.example/next", result.url.toString())
            assertEquals("Bearer secret", result.header("Authorization"))
            assertEquals("sid=secret", result.header("Cookie"))
            assertEquals("POST", result.method)
            assertSame(request.body, result.body)
        }
    }

    @Test fun cronetRedirectKeepsCookiePolicyTagForTargetReload() {
        val first = CookieRequestPolicy.load(original()) { "automatic=first" }
        val target = redirect(first, "https://other.example/a")
        assertTrue(CookieRequestPolicy.isEnabled(target))
        assertEquals("automatic=target", CookieRequestPolicy.load(target) { "automatic=target" }.header("Cookie"))
        val sameOrigin = redirect(first, "/public")
        assertEquals("sid=secret", CookieRequestPolicy.load(sameOrigin) { "" }.header("Cookie"))
    }
}
