package com.script.rhino

import org.htmlunit.corejs.javascript.Wrapper
import java.lang.ref.ReferenceQueue
import java.lang.ref.WeakReference

/** Dynamic checks at the Java boundary, including aliases of Book-owned mutable objects. */
object ScriptPermissionAccess {
    private val packages = mapOf(
        "java.lang" to ScriptPermission.JAVA_LANG,
        "java.io" to ScriptPermission.JAVA_IO,
        "java.net" to ScriptPermission.JAVA_NET,
        "android.content" to ScriptPermission.ANDROID_CONTENT,
        "android.net" to ScriptPermission.ANDROID_NET,
        "android.os" to ScriptPermission.ANDROID_OS,
    )
    private val cookieTypes = setOf(
        "io.legado.app.help.http.CookieStore",
        "io.legado.app.help.http.ScriptCookieStore",
        "io.legado.app.help.http.TaskCookieStore",
    )
    private val queue = ReferenceQueue<Any>()
    private val bookObjects = HashSet<IdentityReference>()
    private val callOwner = ThreadLocal<Any?>()

    /** Callback arguments are wrapped before the outer Java call returns. Restore nested context. */
    fun <T> withCallOwner(owner: Any, actual: Any?, block: () -> T): T {
        val previous = callOwner.get()
        val source = actual?.takeIf(::isBookOwned) ?: owner.takeIf(::isBookOwned)
        if (source == null) callOwner.remove() else callOwner.set(source)
        return try { block() } finally {
            if (previous == null) callOwner.remove() else callOwner.set(previous)
        }
    }

    fun inheritCallOwner(value: Any) { callOwner.get()?.let { inherit(it, value) } }

    /** Equality must never call a mutable map/entry's equals or hashCode. */
    private class IdentityReference(value: Any, queue: ReferenceQueue<Any>? = null) :
        WeakReference<Any>(value, queue) {
        private val hash = System.identityHashCode(value)
        override fun hashCode(): Int = hash
        override fun equals(other: Any?): Boolean = this === other ||
            (other is IdentityReference && get() != null && get() === other.get())
    }

    fun classPermission(name: String): ScriptPermission? =
        packages.entries.firstOrNull { name.startsWith("${it.key}.") }?.value

    fun checkClass(name: String) { classPermission(name)?.let(::requireAllowed) }

    /** Run before getters: Book.config can initialize state even on a read. */
    fun checkGet(receiver: Any, name: String) {
        checkClass(receiver.javaClass.name)
        if (!isBookOwned(receiver) || ScriptPermissionPolicy.check(ScriptPermission.BOOK_READ)) return
        val method = name.substringBefore('(')
        if (receiver.javaClass.methods.none { it.name == method }) checkProperty(receiver, name, false)
    }

    fun checkProperty(receiver: Any, name: String, write: Boolean) {
        checkClass(receiver.javaClass.name)
        if (isBookOwned(receiver)) {
            requireAllowed(if (write) ScriptPermission.BOOK_MODIFY else ScriptPermission.BOOK_READ)
        }
    }

    fun checkCall(receiver: Any, name: String, arguments: Array<out Any?>) {
        checkMember(receiver.javaClass.name, name, arguments)
        if (isBookOwned(receiver)) checkBookMember(name.substringBefore('('))
    }

    fun checkMember(type: String, name: String, arguments: Array<out Any?> = emptyArray()) {
        checkClass(type)
        val member = name.substringBefore('(')
        when {
            type in cookieTypes -> when (member) {
                "getCookie", "getKey" -> {
                    requireAllowed(ScriptPermission.COOKIE_READ)
                    if (type == "io.legado.app.help.http.CookieStore") requireAllowed(ScriptPermission.COOKIE_DELETE)
                }
                "setCookie", "setWebCookie", "replaceCookie" -> {
                    requireAllowed(ScriptPermission.COOKIE_WRITE)
                    val cookie = arguments.getOrNull(1).let { if (it is Wrapper) it.unwrap() else it }
                    if (member == "setWebCookie" || cookie == null || cookie.toString().isBlank()) {
                        requireAllowed(ScriptPermission.COOKIE_DELETE)
                    }
                }
                "removeCookie", "clear" -> requireAllowed(ScriptPermission.COOKIE_DELETE)
            }
            isBookName(type) -> checkBookMember(member)
            type == "io.legado.app.model.analyzeRule.AnalyzeRule" -> when (member) {
                "put" -> requireAllowed(ScriptPermission.BOOK_MODIFY)
                "get" -> requireAllowed(ScriptPermission.BOOK_READ)
            }
        }
    }

    /** Propagate ownership after every property/method result, preserving the live Java value. */
    fun inherit(owner: Any, result: Any?): Any? {
        if (isBookOwned(owner)) {
            val value = if (result is Wrapper) result.unwrap() else result
            if (value != null && value !is String && value !is Number && value !is Boolean &&
                value !is Char && value !is Enum<*> && value !is java.nio.charset.Charset &&
                value !is Class<*> && value !is java.net.URI &&
                !value.javaClass.name.startsWith("java.time.") &&
                value !is org.htmlunit.corejs.javascript.Function) {
                synchronized(bookObjects) {
                    drainQueue()
                    bookObjects.add(IdentityReference(value, queue))
                }
            }
        }
        return result
    }

    private fun isBookOwned(value: Any): Boolean = isBook(value.javaClass) || synchronized(bookObjects) {
        drainQueue()
        bookObjects.contains(IdentityReference(value))
    }

    private fun drainQueue() {
        while (true) bookObjects.remove(queue.poll() ?: break)
    }

    private fun checkBookMember(name: String) {
        requireAllowed(when {
            name == "delete" -> ScriptPermission.BOOK_DELETE
            name in setOf("save", "upCustomIntro", "addDelTag", "migrateTo", "next", "previous") ->
                if (name == "next" || name == "previous") ScriptPermission.BOOK_READ else ScriptPermission.BOOK_MODIFY
            name.startsWith("set") || name.startsWith("put") || name.startsWith("remove") ||
                name.startsWith("clear") || name.startsWith("add") || name.startsWith("replace") ||
                name.startsWith("compute") || name.startsWith("merge") || name.startsWith("retain") ||
                name.startsWith("sort") -> ScriptPermission.BOOK_MODIFY
            else -> ScriptPermission.BOOK_READ
        })
    }

    private fun isBookName(name: String): Boolean = name == "io.legado.app.data.entities.Book" ||
        name == "io.legado.app.data.entities.BaseBook" || name == "io.legado.app.data.entities.Book\$ReadConfig"

    private fun isBook(type: Class<*>): Boolean = isBookName(type.name) ||
        type.interfaces.any(::isBook) || type.superclass?.let(::isBook) == true

    private fun requireAllowed(permission: ScriptPermission) {
        if (!ScriptPermissionPolicy.check(permission)) throw SecurityException("Script permission denied: ${permission.name}")
    }
}
