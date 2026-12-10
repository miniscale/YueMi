package io.legado.app.ui.main.homepage

import java.util.concurrent.ConcurrentHashMap

/** 保留失效代次，避免清表后旧请求与新请求复用同一身份。 */
internal class ModuleLoadGenerations {
    private val values = ConcurrentHashMap<String, Long>()

    fun next(key: String): Long = values.merge(key, 1L, Long::plus) ?: 1L
    fun current(key: String): Long = values[key] ?: 0L
    fun isCurrent(key: String, generation: Long): Boolean = current(key) == generation
    /** Tab 请求必须同时属于当前分类和当前模块，防止刷新后旧页借用新身份。 */
    fun isCurrent(key: String, generation: Long, moduleKey: String, moduleGeneration: Long): Boolean =
        isCurrent(key, generation) && isCurrent(moduleKey, moduleGeneration)

    fun invalidateAll() { values.keys.toList().forEach { next(it) } }
}
