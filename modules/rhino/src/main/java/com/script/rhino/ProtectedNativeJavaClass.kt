package com.script.rhino

import org.htmlunit.corejs.javascript.Context
import org.htmlunit.corejs.javascript.NativeJavaClass
import org.htmlunit.corejs.javascript.Scriptable
import org.htmlunit.corejs.javascript.VarScope

class ProtectedNativeJavaClass(
    scope: VarScope,
    javaClass: Class<*>,
    private val protectedName: Set<String> = emptySet()
) : NativeJavaClass(scope, javaClass) {

    private val targetClass = javaClass
    private val methodCache = CatchableJavaMethodCache(this, javaClass)

    override fun has(
        name: String,
        start: Scriptable?
    ): Boolean {
        if (protectedName.contains(name.substringBefore('('))) {
            return false
        }
        return super.has(name, start)
    }

    override fun get(name: String, start: Scriptable?): Any? {
        ScriptPermissionAccess.checkClass(targetClass.name)
        if (protectedName.contains(name.substringBefore('('))) {
            return NOT_FOUND
        }
        return catchJavaInvocation {
            methodCache.wrap(name, super.get(name, start))
        }
    }

    override fun put(
        name: String,
        start: Scriptable?,
        value: Any?
    ) {
        ScriptPermissionAccess.checkClass(targetClass.name)
        if (protectedName.contains(name.substringBefore('('))) {
            return
        }
        catchJavaInvocation {
            super.put(name, start, value)
        }
    }

    override fun call(context: Context, scope: VarScope, thisObject: Scriptable, arguments: Array<Any>): Any? {
        ScriptPermissionAccess.checkClass(targetClass.name)
        return ScriptPermissionAccess.withCallOwner(targetClass, null) {
            super.call(context, scope, thisObject, arguments)
        }
    }

    override fun construct(context: Context, scope: VarScope, arguments: Array<Any>): Scriptable {
        ScriptPermissionAccess.checkClass(targetClass.name)
        return ScriptPermissionAccess.withCallOwner(targetClass, null) {
            super.construct(context, scope, arguments)
        }
    }

    override fun unwrap(): Any? {
        return javaObject.toString()
    }

}
