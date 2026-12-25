package io.legado.app.help

import com.script.ScriptBindings
import com.script.rhino.RhinoScriptEngine
import io.legado.app.data.entities.BaseSource
import org.jsoup.Connection
import org.junit.Assert.assertEquals
import org.junit.Test
import java.lang.reflect.Proxy

/** 通过真实 Rhino 检查重载选择；在 Map 入口截获请求，不访问网络。 */
class JsHttpExtensionsTest {
    class HeaderProbe : JsHttpExtensions {
        val calls = mutableListOf<Pair<String, Map<String, String>>>()
        private val response = Proxy.newProxyInstance(
            Connection.Response::class.java.classLoader,
            arrayOf(Connection.Response::class.java)
        ) { _, method, _ -> error("不应调用 ${method.name}") } as Connection.Response

        override fun getSource(): BaseSource? = null
        override fun getTag(): String? = null

        override fun get(urlStr: String, headers: Map<String, String>): Connection.Response {
            calls += "GET $urlStr" to headers
            return response
        }

        override fun head(urlStr: String, headers: Map<String, String>): Connection.Response {
            calls += "HEAD $urlStr" to headers
            return response
        }

        override fun post(
            urlStr: String, body: String, headers: Map<String, String>
        ): Connection.Response {
            calls += "POST $urlStr $body" to headers
            return response
        }
    }

    private val probe = HeaderProbe()
    private val bindings = ScriptBindings().apply { put("java", probe) }

    @Test
    fun jsonStringHeaderResolvesInRhino() {
        RhinoScriptEngine.eval(
            """
            var headers = JSON.stringify({"Content-Type":"application/json"});
            java.get("u", headers);
            java.head("v", headers);
            java.post("w", "{}", headers);
            true;
            """.trimIndent(), bindings
        )
        val headers = mapOf("Content-Type" to "application/json")
        assertEquals(listOf("GET u" to headers, "HEAD v" to headers, "POST w {}" to headers), probe.calls)
    }

    @Test
    fun objectHeaderStillResolvesInRhino() {
        RhinoScriptEngine.eval("""java.get("u", {"X-Test":"yes"}); true;""", bindings)
        assertEquals(listOf("GET u" to mapOf("X-Test" to "yes")), probe.calls)
    }

    @Test
    fun invalidHeadersFallBackToEmptyMap() {
        probe.get("u", null)
        probe.head("v", " ")
        probe.post("w", "{}", "{")
        val empty = emptyMap<String, String>()
        assertEquals(listOf("GET u" to empty, "HEAD v" to empty, "POST w {}" to empty), probe.calls)
    }
}
