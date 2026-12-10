package com.script.rhino

import io.legado.app.data.entities.Book
import io.legado.app.help.http.CookieStore
import org.htmlunit.corejs.javascript.Context
import org.htmlunit.corejs.javascript.ScriptableObject
import org.junit.After
import org.junit.Assert.*
import org.junit.Test

/** 使用实际 Rhino 求值，在策略变更前后持续复用同一作用域。 */
class ScriptPermissionEvalTest {
    @After fun reset() { ScriptPermissionPolicy.isAllowed = { true } }

    private fun scenario(block: () -> Unit) {
        val cx = Context.enter()
        // 其他引擎测试可能已在全局安装生产环境的执行准入检查。
        val rhinoContext = cx as? RhinoContext
        val previousAllowScriptRun = rhinoContext?.allowScriptRun ?: false
        rhinoContext?.allowScriptRun = true
        try {
            cx.wrapFactory = RhinoWrapFactory
            val scope = cx.initStandardObjects()
            ScriptableObject.putProperty(scope, "book", Context.javaToJS(Book(), scope))
            ScriptableObject.putProperty(scope, "cookie", Context.javaToJS(CookieStore(), scope))
            ScriptableObject.putProperty(scope, "plain", Context.javaToJS(java.util.HashMap<String, String>(), scope))
            val run: (String) -> Unit = { cx.evaluateString(scope, it, "permissions", 1, null); Unit }
            blockRunner = run
            block()
        } finally {
            blockRunner = null
            if (rhinoContext != null) rhinoContext.allowScriptRun = previousAllowScriptRun
            Context.exit()
        }
    }
    private var blockRunner: ((String) -> Unit)? = null
    private fun eval(js: String) { blockRunner!!(js) }
    private fun deny(permission: ScriptPermission, js: String) {
        ScriptPermissionPolicy.isAllowed = { it != permission }
        try { eval(js); fail("Expected $permission denial: $js") }
        catch (e: Exception) { assertTrue(e.toString(), e.toString().contains(permission.name)) }
        finally { ScriptPermissionPolicy.isAllowed = { true } }
    }

    @Test fun cachedMethodsAndClassesRecheckPolicy() = scenario {
        eval("var read = cookie.getCookie; var clear = cookie['clear()']; var URI = Packages.java.net.URI; read();")
        deny(ScriptPermission.COOKIE_READ, "read()")
        deny(ScriptPermission.COOKIE_DELETE, "clear()")
        deny(ScriptPermission.JAVA_NET, "new URI('https://example.com')")
        eval("read(); new URI('https://example.com');")
    }
    @Test fun bookMutatorsAndConfigAreGuardedBeforeAccess() = scenario {
        eval("var edit = book.upCustomIntro; var config = book.config;")
        deny(ScriptPermission.BOOK_MODIFY, "edit()")
        deny(ScriptPermission.BOOK_MODIFY, "book.addDelTag(1)")
        deny(ScriptPermission.BOOK_MODIFY, "book.migrateTo(book)")
        deny(ScriptPermission.BOOK_MODIFY, "config.reverseToc = true")
        deny(ScriptPermission.BOOK_READ, "config.reverseToc")
        deny(ScriptPermission.BOOK_DELETE, "book['delete()']()")
        deny(ScriptPermission.BOOK_READ, "book.config")
        eval("if (book.configReads != 1) throw 'getter ran while denied';")
    }
    @Test fun denyingReadsDoesNotBlockAllowedBookMutations() = scenario {
        ScriptPermissionPolicy.isAllowed = { it != ScriptPermission.BOOK_READ }
        eval("book.upCustomIntro(); book.addDelTag(1);")
        deny(ScriptPermission.BOOK_READ, "book.config")
        ScriptPermissionPolicy.isAllowed = { true }
        eval("if (book.configReads != 0) throw 'denied getter was invoked';")
    }
    @Test fun cachedVariableViewsRetainBookProvenance() = scenario {
        eval("var m = book.variableMap; m.put('a','b'); var entries=m.entrySet(); var keys=m.keySet(); var vals=m.values(); var iter=entries.iterator(); var entry=iter.next(); var put=m.put; var next=keys.iterator().next;")
        for (js in listOf("m.get('a')", "entries.size()", "keys.size()", "vals.size()", "entry.getValue()", "next()", "m['a']")) deny(ScriptPermission.BOOK_READ, js)
        for (js in listOf("put('a','c')", "entry.setValue('c')", "keys.remove('a')", "vals.clear()", "iter.remove()", "m['a']='c'", "delete m['a']")) deny(ScriptPermission.BOOK_MODIFY, js)
        eval("put('a','restored'); plain.put('x','y');")
        deny(ScriptPermission.BOOK_MODIFY, "plain.put.call(m, 'a', 'c')")
    }
    @Test fun cookieWebWriteAlwaysNeedsDelete() = scenario {
        deny(ScriptPermission.COOKIE_DELETE, "cookie.setWebCookie('url','a=b')")
        deny(ScriptPermission.COOKIE_DELETE, "cookie.setCookie('url','')")
        deny(ScriptPermission.COOKIE_WRITE, "cookie.setWebCookie('url','a=b')")
    }
    @Test fun listArrayAndEnumerationRecheckPermissions() = scenario {
        eval("var list=book.list; var arr=book.array; var m=book.variableMap; m.put('a','b');")
        for (js in listOf("list[0]", "arr[0]", "Object.keys(m)", "String(list)", "String(arr)")) deny(ScriptPermission.BOOK_READ, js)
        for (js in listOf("list[0]='c'", "arr[0]='c'", "delete list[0]", "delete arr[0]")) deny(ScriptPermission.BOOK_MODIFY, js)
        eval("list[0]='restored'; arr[0]='restored';")
    }
    @Test fun constructedMethodAndExplicitOverloadsAreGuarded() = scenario {
        eval("var clear = cookie['clear()']; var get = book['getVariableMap()']; var put = plain['put(java.lang.Object,java.lang.Object)'];")
        deny(ScriptPermission.COOKIE_DELETE, "new clear()")
        deny(ScriptPermission.BOOK_READ, "get()")
        eval("var m=book.variableMap;")
        deny(ScriptPermission.BOOK_MODIFY, "put.call(m,'a','c')")
        eval("var System = Packages.java.lang.System; if (typeof System['exit(int)'] != 'undefined') throw 'exit exposed';")
    }
    @Test fun callbackEntriesRetainProvenanceAndDoNotAffectPlainCollections() = scenario {
        eval("var m=book.variableMap; m.put('a','b'); var callbackEntry; m.entrySet().forEach(function(e) { callbackEntry=e; });")
        deny(ScriptPermission.BOOK_READ, "callbackEntry.getValue()")
        deny(ScriptPermission.BOOK_MODIFY, "callbackEntry.setValue('c')")
        ScriptPermissionPolicy.isAllowed = { it != ScriptPermission.BOOK_MODIFY && it != ScriptPermission.BOOK_READ }
        eval("plain.put('ordinary','ok'); plain.get('ordinary');")
    }
    @Test fun unrelatedCollectionCreatedInsideBookCallbackKeepsOrdinaryPermissions() = scenario {
        eval("var m=book.variableMap; m.put('a','b'); plain.put('ordinary','ok'); var unrelated; var unrelatedValues; m.entrySet().forEach(function(e) { unrelated = new Packages.java.util.ArrayList(); unrelatedValues = plain.values(); });")
        ScriptPermissionPolicy.isAllowed = { it != ScriptPermission.BOOK_MODIFY && it != ScriptPermission.BOOK_READ }
        eval("unrelated.add('ordinary'); if (unrelated.size() != 1) throw 'ordinary collection changed'; if (unrelatedValues.size() != 1) throw 'ordinary view changed'; unrelatedValues.clear();")
    }
    @Test fun sharedImmutableValuesDoNotAcquireBookOwnership() = scenario {
        eval("var cs=book.fileCharset(); var ordinary=Packages.java.nio.charset.Charset.forName('UTF-8');")
        ScriptPermissionPolicy.isAllowed = { it != ScriptPermission.BOOK_READ }
        eval("cs.name(); ordinary.name();")
    }
    @Test fun permissionConfigAndForcedBlacklistStayHidden() {
        assertFalse(RhinoClassShutter.visibleToScripts("io.legado.app.help.config.ScriptPermissionConfig"))
        assertFalse(RhinoClassShutter.visibleToScripts("io.legado.app.help.CacheManager"))
        assertFalse(RhinoClassShutter.visibleToScripts("io.legado.app.help.ScriptCacheManager"))
        assertFalse(RhinoClassShutter.visibleToScripts("io.legado.app.help.JsCacheManager"))
        assertFalse(RhinoClassShutter.visibleToScripts("java.lang.Runtime"))
    }
}
