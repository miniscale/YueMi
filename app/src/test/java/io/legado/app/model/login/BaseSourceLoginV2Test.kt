package io.legado.app.model.login

import io.legado.app.data.entities.BookSource
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** 登录 UI 与动作都应取剥壳后的 loginUrl，并保留 mainJs 的后备入口。 */
class BaseSourceLoginV2Test {
    private val script = "function loginUi(state) { return '{}' }\n" +
        "function loginAction(action, state, form) { return '{}' }"

    private fun source(loginUrl: String?) = BookSource(
        bookSourceUrl = "https://example.com",
        bookSourceName = "测试源",
    ).apply {
        this.loginUrl = loginUrl
    }

    @Test
    fun hostJsUnwrapsBothSupportedWrappers() {
        assertEquals(script, source("@js:$script").loginUiV2HostJs())
        assertEquals("\n$script\n", source("<js>\n$script\n</js>").loginUiV2HostJs())
    }

    @Test
    fun hostJsPreservesPlainScriptAndPrefersLoginUrlOverMainJs() {
        val source = source(script).apply { mainJs = "function main() {}" }
        assertEquals(script, source.loginUiV2HostJs())
    }

    @Test
    fun hostJsIgnoresWebUrlsAndEmptyWrappedScripts() {
        for (loginUrl in listOf(null, "", "   ", "https://example.com/login", "@js:", "<js> </js>")) {
            assertNull(source(loginUrl).loginUiV2HostJs())
        }
    }

    @Test
    fun mainJsRemainsAvailableWhenLoginUrlIsWebUrl() {
        val source = source("https://example.com/login").apply { mainJs = script }
        assertNull(source.loginUiV2HostJs())
        assertEquals(true, source.canRenderLoginUiV2())
        assertEquals(true, source.isLoginUiV2())
    }
}
