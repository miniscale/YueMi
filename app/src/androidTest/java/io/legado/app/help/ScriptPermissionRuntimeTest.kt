package io.legado.app.help

import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.script.rhino.RhinoClassShutter
import com.script.rhino.RhinoScriptEngine
import com.script.rhino.RhinoWrapFactory
import com.script.rhino.ScriptPermission
import com.script.rhino.ScriptPermissionPolicy
import io.legado.app.data.entities.BaseSource
import io.legado.app.data.entities.Book
import io.legado.app.help.config.ScriptPermissionConfig
import io.legado.app.help.http.CookieStore
import io.legado.app.help.http.ScriptCookieStore
import io.legado.app.utils.NetworkUtils
import io.legado.app.utils.defaultSharedPreferences
import org.htmlunit.corejs.javascript.Context
import org.htmlunit.corejs.javascript.ScriptableObject
import org.htmlunit.corejs.javascript.VarScope
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.util.UUID

/**
 * Runs against App's installed policy and real host objects, without launching an Activity.
 * Books stay in memory; the only stored fixture is a cookie on a unique reserved domain.
 * Run this class alone: permission preferences are process-global and restored after each case.
 */
@RunWith(AndroidJUnit4::class)
class ScriptPermissionRuntimeTest {
    @Test
    fun cookieCachedCallsRejectAndRecover() = permissionCase(
        "cookie", ScriptPermission.COOKIE_READ, ScriptPermission.COOKIE_WRITE,
        ScriptPermission.COOKIE_DELETE, ScriptPermission.JAVA_LANG
    ) {
        val domain = "permission-e2e-${UUID.randomUUID().toString().replace("-", "")}.invalid"
        val url = "https://$domain/"
        // Fail before any write if domain normalization would broaden fixture ownership.
        assertEquals(domain, NetworkUtils.getSubDomain(url))
        try {
            rhino {
                bind("cookie", ScriptCookieStore)
                bind("testUrl", url)
                eval("var read = cookie.getCookie; var write = cookie.setCookie; var remove = cookie.removeCookie; write(testUrl, 'e2e=before');")
                checkJs("String(read(testUrl)) === 'e2e=before'")
                denied(ScriptPermission.COOKIE_READ, "read(testUrl)")
                checkJs("String(read(testUrl)) === 'e2e=before'")
                denied(ScriptPermission.COOKIE_WRITE, "write(testUrl, 'e2e=blocked')")
                checkJs("String(read(testUrl)) === 'e2e=before'")
                eval("write(testUrl, 'e2e=after');")
                checkJs("String(read(testUrl)) === 'e2e=after'")
                denied(ScriptPermission.COOKIE_DELETE, "remove(testUrl)")
                denied(ScriptPermission.COOKIE_DELETE, "write(testUrl, '')")
                // Never call setWebCookie successfully: it removes unrelated session cookies.
                denied(ScriptPermission.COOKIE_DELETE, "cookie.setWebCookie(testUrl, 'e2e=blocked')")
                checkJs("String(read(testUrl)) === 'e2e=after'")
                eval("remove(testUrl);")
                checkJs("String(read(testUrl)) === ''")
            }
        } finally {
            // Cleanup bypasses only the script gate and targets this exact fixture domain.
            CookieStore.removeCookie(url)
        }
    }

    @Test
    fun bookGetterSetterAndCachedVariableMapRejectAndRecover() = permissionCase(
        "book", ScriptPermission.BOOK_READ, ScriptPermission.BOOK_MODIFY,
        ScriptPermission.JAVA_LANG
    ) {
        val runId = UUID.randomUUID().toString()
        val book = Book(bookUrl = "https://permission-$runId.invalid/book", name = "PermissionE2E-$runId")
        rhino {
            bind("book", book)
            eval("var getName = book.getName; var setName = book.setName;")
            denied(ScriptPermission.BOOK_READ, "getName()")
            denied(ScriptPermission.BOOK_READ, "book.config")
            assertNull("Denied config getter must not initialize readConfig", book.readConfig)
            checkJs("String(getName()).indexOf('PermissionE2E-') === 0")
            val originalName = book.name
            denied(ScriptPermission.BOOK_MODIFY, "book.name = 'blocked'")
            denied(ScriptPermission.BOOK_MODIFY, "setName('blocked')")
            assertEquals(originalName, book.name)
            eval("book.name = 'restored'; var config = book.config; var map = book.variableMap; map.put('e2e','before'); var get = map.get; var put = map.put; var entries = map.entrySet(); var entry = entries.iterator().next();")
            assertEquals("restored", book.name)
            assertNotNull(book.readConfig)
            denied(ScriptPermission.BOOK_READ, "get('e2e')")
            denied(ScriptPermission.BOOK_READ, "entries.size()")
            denied(ScriptPermission.BOOK_READ, "entry.getValue()")
            denied(ScriptPermission.BOOK_MODIFY, "put('e2e','blocked')")
            denied(ScriptPermission.BOOK_MODIFY, "entry.setValue('blocked')")
            denied(ScriptPermission.BOOK_READ, "config.reverseToc")
            // App registers ReadConfig as read-only: assignment stays a no-op even when allowed.
            setAllowed(ScriptPermission.BOOK_MODIFY, false)
            try {
                eval("config.reverseToc = true;")
                assertFalse(book.config.reverseToc)
            } finally {
                setAllowed(ScriptPermission.BOOK_MODIFY, true)
            }
            assertEquals("before", book.variableMap["e2e"])
            eval("put('e2e','after'); config.reverseToc = true;")
            checkJs("String(get('e2e')) === 'after' && config.reverseToc === false")
            assertEquals("after", book.variableMap["e2e"])
        }
        // No save/delete calls, including cleanup: this Book has never entered the database.
    }

    @Test
    fun cachedPackageClassesAndMethodsRejectAndRecover() = permissionCase(
        "packages", ScriptPermission.JAVA_LANG, ScriptPermission.JAVA_IO,
        ScriptPermission.JAVA_NET, ScriptPermission.ANDROID_NET
    ) {
        rhino {
            eval("""
                var Builder = Packages.java.lang.StringBuilder;
                var builder = new Builder('a'); var append = builder['append(java.lang.String)'];
                var Reader = Packages.java.io.StringReader;
                var reader = new Reader('x'); var read = reader['read()'];
                var Url = Packages.java.net.URL;
                var url = new Url('https://permission.invalid/'); var protocol = url.getProtocol;
                var Uri = Packages.android.net.Uri; var parse = Uri.parse;
            """.trimIndent())
            checkJs("String(append('b')) === 'ab' && read() === 120 && String(protocol()) === 'https' && String(parse('https://permission.invalid/').getScheme()) === 'https'")
            denied(ScriptPermission.JAVA_LANG, "new Builder('blocked')")
            denied(ScriptPermission.JAVA_LANG, "append('blocked')")
            denied(ScriptPermission.JAVA_IO, "new Reader('blocked')")
            denied(ScriptPermission.JAVA_IO, "read()")
            denied(ScriptPermission.JAVA_NET, "new Url('https://permission.invalid/')")
            denied(ScriptPermission.JAVA_NET, "protocol()")
            denied(ScriptPermission.ANDROID_NET, "parse('https://permission.invalid/')")
            eval("reader.reset();")
            checkJs("String(append('c')) === 'abc' && read() === 120 && String(protocol()) === 'https' && String(parse('https://permission.invalid/').getScheme()) === 'https'")
            // URL and Uri construction/parsing never opens a network connection.
        }
    }

    @Test
    fun enablingCapabilitiesDoesNotRelaxForcedBlacklist() = permissionCase(
        "blacklist", ScriptPermission.JAVA_LANG, ScriptPermission.JAVA_IO,
        ScriptPermission.ANDROID_CONTENT
    ) {
        for (name in listOf(
            "java.lang.Runtime", "java.lang.Class", "java.io.File",
            "android.content.Intent", "io.legado.app.help.config.ScriptPermissionConfig"
        )) {
            assertFalse("Forced blacklist must remain active", RhinoClassShutter.visibleToScripts(name))
        }
        rhino {
            // A blocked class resolves as a package; actually constructing it must fail.
            val failure = runCatching { eval("new Packages.java.lang.Runtime()") }.exceptionOrNull()
            assertNotNull("ClassShutter must reject Runtime in real evaluation", failure)
            checkJs("typeof Packages.java.lang.System['exit(int)'] === 'undefined'")
        }
    }

    @Test
    fun disabledToastNeverReadsSourceOrMessage() = permissionCase(
        "toast_disabled", ScriptPermission.TOAST, ScriptPermission.LONG_TOAST
    ) {
        setAllowed(ScriptPermission.TOAST, false)
        val extension = object : JsExtensions {
            override fun getSource(): BaseSource? = error("Disabled toast read source")
            override fun getTag(): String? = error("Disabled toast read tag")
        }
        val message = object {
            override fun toString(): String = error("Disabled toast evaluated message")
        }
        extension.toast(message)
        extension.longToast(message)
    }

    @Test
    fun disabledLongToastRoutesToShortToast() = permissionCase(
        "toast_fallback", ScriptPermission.TOAST, ScriptPermission.LONG_TOAST
    ) {
        setAllowed(ScriptPermission.LONG_TOAST, false)
        var shortCalls = 0
        val message = Any()
        val extension = object : JsExtensions {
            override fun getSource(): BaseSource? = error("Fallback read source before routing")
            override fun getTag(): String? = error("Fallback read tag before routing")
            override fun toast(msg: Any?) {
                assertSame(message, msg)
                shortCalls++
            }
        }
        extension.longToast(message)
        assertEquals(1, shortCalls)
    }

    private fun permissionCase(
        name: String,
        vararg permissions: ScriptPermission,
        block: () -> Unit
    ) {
        synchronized(lock) {
            val context = InstrumentationRegistry.getInstrumentation().targetContext
            assertEquals("Run only against the debug target", "io.legado.app.yuedu.debug", context.packageName)
            val preferences = context.defaultSharedPreferences
            val snapshot = permissions.associateWith { permission ->
                val key = "script_permission_${permission.name}"
                PermissionSnapshot(ScriptPermissionConfig.isAllowed(permission), preferences.contains(key))
            }
            val installedPolicy = ScriptPermissionPolicy.isAllowed
            Log.i(TAG, "PermissionE2E $name BEGIN")
            try {
                try {
                    permissions.forEach { setAllowed(it, true) }
                    block()
                } finally {
                    // Restore absent keys too, so default-valued preferences stay absent.
                    snapshot.forEach { (permission, state) ->
                        ScriptPermissionConfig.setAllowed(permission, state.allowed)
                    }
                    val editor = preferences.edit()
                    snapshot.filterValues { !it.existed }.keys.forEach {
                        editor.remove("script_permission_${it.name}")
                    }
                    assertTrue("Permission snapshot must be persisted", editor.commit())
                    snapshot.forEach { (permission, state) ->
                        assertEquals(state.allowed, ScriptPermissionConfig.isAllowed(permission))
                        assertEquals(state.existed, preferences.contains("script_permission_${permission.name}"))
                    }
                    assertSame("Tests must not replace App's installed callback", installedPolicy, ScriptPermissionPolicy.isAllowed)
                }
                Log.i(TAG, "PermissionE2E $name PASS")
            } catch (failure: Throwable) {
                Log.i(TAG, "PermissionE2E $name FAIL")
                throw failure
            }
        }
    }

    private fun setAllowed(permission: ScriptPermission, allowed: Boolean) {
        ScriptPermissionConfig.setAllowed(permission, allowed)
        assertEquals("App callback must observe $permission immediately", allowed, ScriptPermissionPolicy.check(permission))
    }

    private fun rhino(block: RhinoSession.() -> Unit) {
        // Initialize production ContextFactory; do not install a test policy or factory.
        RhinoScriptEngine.eval("0")
        val context = Context.enter()
        try {
            assertSame(RhinoWrapFactory, context.wrapFactory)
            RhinoSession(context.initStandardObjects()).block()
        } finally {
            Context.exit()
        }
    }

    private inner class RhinoSession(
        private val scope: VarScope
    ) {
        fun bind(name: String, value: Any) {
            ScriptableObject.putProperty(scope, name, Context.javaToJS(value, scope))
        }

        fun eval(script: String): Any? =
            RhinoScriptEngine.eval(script, scope)

        fun checkJs(script: String) {
            assertEquals("PermissionE2E expression must succeed", true, eval(script))
        }

        fun denied(permission: ScriptPermission, script: String) {
            setAllowed(permission, false)
            try {
                val failure = runCatching { eval(script) }.exceptionOrNull()
                assertNotNull("Expected $permission denial", failure)
                val causes = generateSequence(failure) { it.cause }.take(12)
                assertTrue("Must fail for $permission, not an unrelated script error",
                    causes.any { it.message.orEmpty().contains("Script permission denied: ${permission.name}") })
            } finally {
                setAllowed(permission, true)
            }
        }
    }

    private data class PermissionSnapshot(val allowed: Boolean, val existed: Boolean)

    companion object {
        private const val TAG = "AppTag.ScriptPermissionRuntimeTest"
        private val lock = Any()
    }
}
