package io.legado.app.help

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.script.rhino.RhinoClassShutter
import com.script.rhino.ScriptPermission
import com.script.rhino.ScriptPermissionPolicy
import io.legado.app.data.entities.BookSource
import io.legado.app.help.config.ScriptPermissionConfig
import io.legado.app.help.http.CookieStore
import io.legado.app.utils.defaultSharedPreferences
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.util.UUID

/** 使用真实源、Room缓存和Android加密；只写随机保留域名及独占缓存键，结束后恢复权限。 */
@RunWith(AndroidJUnit4::class)
class ScriptCacheIsolationAndroidTest {
    @Test
    fun twoSourcesKeepNativeCredentialsAndRejectPrivateCacheWithCookieReadDisabled() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        assertEquals("io.legado.app.yuedu.debug", context.packageName)
        val token = UUID.randomUUID().toString().replace("-", "")
        val a = BookSource(bookSourceUrl = "https://audit-a-$token.invalid/")
        val b = BookSource(bookSourceUrl = "https://audit-b-$token.invalid/")
        val shared = "audit-shared-$token"
        val pref = context.defaultSharedPreferences
        val permissionKey = "script_permission_COOKIE_READ"
        val existed = pref.contains(permissionKey)
        val previous = ScriptPermissionConfig.isAllowed(ScriptPermission.COOKIE_READ)
        val policy = ScriptPermissionPolicy.isAllowed
        val langKey = "script_permission_JAVA_LANG"
        val langExisted = pref.contains(langKey)
        val langAllowed = ScriptPermissionConfig.isAllowed(ScriptPermission.JAVA_LANG)
        val keys = listOf(a, b).flatMap { source ->
            listOf("loginHeader_", "userInfo_", "sourceVariable_").map { it + source.getKey() }
        } + shared
        try {
            ScriptPermissionConfig.setAllowed(ScriptPermission.JAVA_LANG, true)
            a.putLoginHeader("{\"Authorization\":\"synthetic-a\"}")
            b.putLoginHeader("{\"Authorization\":\"synthetic-b\"}")
            assertTrue(a.putLoginInfo("synthetic-login-a"))
            assertTrue(b.putLoginInfo("synthetic-login-b"))
            a.putVariable("variable-a")
            b.putVariable("variable-b")
            assertNotEquals("synthetic-login-b", CacheManager.get("userInfo_${b.getKey()}", true))
            for (allowed in listOf(true, false)) {
                ScriptPermissionConfig.setAllowed(ScriptPermission.COOKIE_READ, allowed)
                assertEquals(allowed, ScriptPermissionPolicy.check(ScriptPermission.COOKIE_READ))
                assertEquals("synthetic-login-a", a.evalJS("source.getLoginInfo()"))
                assertEquals("synthetic-login-b", b.evalJS("source.getLoginInfo()"))
                assertEquals("variable-a", a.evalJS("source.getVariable()"))
                assertEquals("{\"Authorization\":\"synthetic-b\"}", b.evalJS("source.getLoginHeader()"))
                a.evalJS("cache.put('$shared', 'shared-ok')")
                assertEquals("shared-ok", b.evalJS("cache.get('$shared')"))
                for (prefix in listOf("loginHeader_", "userInfo_", "sourceVariable_")) {
                    val key = prefix + b.getKey()
                    val before = CacheManager.get(key, true)
                    for (script in listOf("cache.get('$key')", "cache.get('$key',true)", "cache.delete('$key')", "cache.put('$key','tamper')")) {
                        denied { a.evalJS(script) }
                        assertEquals(before, CacheManager.get(key, true))
                    }
                }
                RhinoClassShutter.withBookSourceClassPolicy(true) {
                    // Android 的 NativeBaseSource 忽略非 variable 属性写入；验证真实身份不变。
                    val originalKey = a.getKey()
                    a.evalJS("source.bookSourceUrl='${b.getKey()}'")
                    assertEquals(originalKey, a.getKey())
                    assertEquals("{\"Authorization\":\"synthetic-a\"}", a.evalJS("source.getLoginHeader()"))
                    denied { a.evalJS("var forged = new Packages.io.legado.app.data.entities.BookSource(); forged.bookSourceUrl='${b.getKey()}'; forged.getLoginHeader()") }
                }
                assertEquals("synthetic-login-b", b.getLoginInfo())
                assertEquals("synthetic-login-a", a.getLoginInfo())
            }
        } finally {
            try {
                keys.forEach { CacheManager.delete(it) }
                CookieStore.removeCookie(a.getKey())
                CookieStore.removeCookie(b.getKey())
            } finally {
                ScriptPermissionConfig.setAllowed(ScriptPermission.COOKIE_READ, previous)
                ScriptPermissionConfig.setAllowed(ScriptPermission.JAVA_LANG, langAllowed)
                val editor = pref.edit()
                if (!existed) editor.remove(permissionKey)
                if (!langExisted) editor.remove(langKey)
                assertTrue(editor.commit())
                assertEquals(previous, ScriptPermissionConfig.isAllowed(ScriptPermission.COOKIE_READ))
                assertEquals(existed, pref.contains(permissionKey))
                assertSame(policy, ScriptPermissionPolicy.isAllowed)
            }
        }
    }

    private fun denied(block: () -> Any?) {
        val failure = runCatching(block).exceptionOrNull()
        assertNotNull("Expected a security rejection", failure)
        assertTrue("Unrelated script failure: $failure", generateSequence(failure) { it.cause }.take(12).any { it is SecurityException })
    }
}
