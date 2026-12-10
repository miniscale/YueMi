package com.script.rhino

import org.htmlunit.corejs.javascript.Context
import java.lang.ref.ReferenceQueue
import java.lang.ref.WeakReference

/** 宿主源的存储身份；脚本构造同类型对象并不构成宿主授权。 */
interface ScriptSourceIdentity {
    fun getKey(): String
}

/**
 * 在宿主注入 source 时固定对象身份和存储键，禁止脚本靠改 URL 或嵌套求值获得其他源的缓存。
 * 仅约束使用本边界的源存储 API，不是完整的 JVM 沙箱。
 */
object ScriptSourceAccess {
    private val registry = SourceIdentityRegistry()

    private fun running(): Boolean =
        (Context.getCurrentContext() as? RhinoContext)?.allowScriptRun == true

    /** 只接受宿主建立绑定；脚本执行中的再注入不能提升新对象的权限。 */
    fun bind(source: ScriptSourceIdentity) = registry.bind(source, running())

    /** 在宿主进入求值前建立绑定；脚本嵌套调用时不得把普通对象提升为宿主源。 */
    fun bindHost(source: ScriptSourceIdentity) {
        check(!running()) { "Host source binding cannot be established from script" }
        registry.bind(source, running = false)
    }

    /** 宿主绑定源的身份字段不可由脚本修改，避免影响随后的原生请求。 */
    fun checkIdentityWrite(receiver: Any, name: String) {
        if (receiver is ScriptSourceIdentity && running() && registry.isBound(receiver) &&
            name.substringBefore('(') in setOf("bookSourceUrl", "sourceUrl", "setBookSourceUrl", "setSourceUrl")) {
            throw SecurityException("Host-bound source identity is read-only in scripts")
        }
    }

    /** 原生登录和备份沿用历史键，脚本只允许访问宿主绑定时的同一个身份。 */
    fun key(source: ScriptSourceIdentity): String = registry.key(source, running())
}

/** 弱引用使用身份哈希，不能依赖数据类随 URL 改变的 equals/hashCode。 */
internal class SourceIdentityRegistry {
    private class Identity(value: ScriptSourceIdentity, queue: ReferenceQueue<ScriptSourceIdentity>? = null) :
        WeakReference<ScriptSourceIdentity>(value, queue) {
        private val hash = System.identityHashCode(value)
        override fun hashCode() = hash
        override fun equals(other: Any?) = this === other ||
            (other is Identity && get() != null && get() === other.get())
    }

    private val queue = ReferenceQueue<ScriptSourceIdentity>()
    private val keys = HashMap<Identity, String>()

    @Synchronized fun bind(source: ScriptSourceIdentity, running: Boolean) {
        if (running) return
        drain()
        keys[Identity(source, queue)] = source.getKey()
    }

    @Synchronized fun isBound(source: ScriptSourceIdentity): Boolean {
        drain()
        return keys.containsKey(Identity(source))
    }

    @Synchronized fun key(source: ScriptSourceIdentity, running: Boolean): String {
        val key = source.getKey()
        if (!running) return key
        drain()
        if (keys[Identity(source)] != key) {
            throw SecurityException("Source storage requires an unchanged host-bound identity")
        }
        return key
    }

    private fun drain() {
        while (true) keys.remove(queue.poll() ?: return)
    }
}
