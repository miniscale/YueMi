package io.legado.app.data.entities

import com.script.ScriptBindings
import com.script.rhino.ScriptSourceAccess
import com.script.rhino.ScriptSourceIdentity

/** JVM 探针替身：只提供身份与调用边界，不模拟 Android 缓存和加密实现。 */
class BookSource : ScriptSourceIdentity {
    var bookSourceUrl = "https://a"
    var loginUi: String? = null
    override fun getKey() = bookSourceUrl
    fun getLoginHeader() = "loginHeader_${ScriptSourceAccess.key(this)}"
    fun evalJS(): String {
        ScriptSourceAccess.key(this)
        ScriptBindings()["source"] = this
        return getLoginHeader()
    }
    fun tryEnroll() { ScriptBindings()["source"] = this }
}
