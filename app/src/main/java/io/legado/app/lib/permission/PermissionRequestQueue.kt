package io.legado.app.lib.permission

/** 只按稳定身份终结队首；等待时长不会改变结果的所有者。由主线程调用。 */
internal class PermissionRequestQueue<T> {
    private val entries = linkedMapOf<String, T>()
    fun add(id: String, value: T) { entries.putIfAbsent(id, value) }
    fun current(id: String): T? = entries.entries.firstOrNull()?.takeIf { it.key == id }?.value
    fun first(): T? = entries.values.firstOrNull()
    fun finish(id: String): T? = current(id)?.also { entries.remove(id) }
}
