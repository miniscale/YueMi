package com.script.rhino

import com.script.ScriptBindings
import io.legado.app.data.entities.BookSource
import org.junit.Assert.*
import org.junit.Test

/** 真实 Rhino 与生产包装器；源替身的限制见其 KDoc。 */
class ScriptSourceEvalTest {
    @Test fun hostInjectionIsTrustedButConstructorsAndNestedBindingsAreNot() {
        val source = BookSource()
        val scope = ScriptBindings().apply { this["source"] = source }
        fun eval(js: String) = RhinoScriptEngine.eval(js, scope)
        assertEquals("loginHeader_https://a", eval("source.getLoginHeader()"))
        assertEquals("loginHeader_https://a", eval("source.evalJS()"))
        RhinoClassShutter.withBookSourceClassPolicy(true) {
            assertEquals("object", eval("var empty = new Packages.io.legado.app.data.entities.BookSource(); typeof empty.loginUi"))
            eval("empty.bookSourceUrl = 'https://victim';")
            for (js in listOf("empty.getLoginHeader()", "empty.evalJS()", "empty.tryEnroll(); empty.getLoginHeader()", "source.bookSourceUrl='https://victim'", "source['setBookSourceUrl(java.lang.String)']('https://victim')")) {
                assertThrows(Exception::class.java) { eval(js) }
            }
            assertEquals("loginHeader_https://a", eval("source.getLoginHeader()"))
        }
        assertEquals("https://a", source.bookSourceUrl)
    }
}
