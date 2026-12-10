package io.legado.app.help

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class ScriptCachePolicyTest {
    @Test
    fun privateKeysAreDeniedForEverySourceIncludingTheirOwner() {
        for (source in listOf(null, "https://a.example", "https://b.example")) {
            val policy = ScriptCachePolicy(source)
            for (key in listOf("loginHeader_https://a.example", "userInfo_https://b.example",
                "v_https://a.example_token", "sourceVariable_https://a.example",
                "infoMap_https://b.example", "autoTaskCookie_task_example", "autoTaskCookieKeys_task")) {
                assertThrows(SecurityException::class.java) { policy.check(key) }
            }
        }
    }

    @Test
    fun normalSharedKeysAreUnchanged() {
        for (source in listOf(null, "a", "b")) {
            val policy = ScriptCachePolicy(source)
            for (key in listOf("shared_catalog", "search-result", "普通缓存", "webview_result")) {
                assertEquals(key, policy.check(key))
            }
        }
    }
}
