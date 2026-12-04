package io.legado.app.help

import android.webkit.JavascriptInterface
import androidx.annotation.Keep
import io.legado.app.data.entities.BaseSource
import io.legado.app.data.repository.debug.FlowLogRecorder
import io.legado.app.model.debug.VariableStorage

/**
 * 面向 JS 的缓存访问包装器，在持久缓存读写和删除时记录书源变量调试日志。
 *
 * 存储和过期策略委托给 [CacheManager]；内存缓存接口仅转发，不记录变量日志。
 * @param source 调试日志关联的书源，可为空
 */
@Keep
@Suppress("unused")
class JsCacheManager(
    private val source: BaseSource? = null
) {
    /** 写入不设过期时间的字符串缓存，记录旧值与新值，并返回写入值。 */
    @JavascriptInterface
    fun put(key: String, value: String): String {
        val oldValue = CacheManager.get(key)
        CacheManager.put(key, value)
        FlowLogRecorder.logVariableWrite(
            source = source,
            key = key,
            value = value,
            oldValue = oldValue,
            storage = VariableStorage.SOURCE
        )
        return value
    }

    /** 写入字符串并记录变量日志；[saveTime] 单位为秒，0 表示不设过期时间，返回写入值。 */
    @JavascriptInterface
    fun put(key: String, value: String, saveTime: Int): String {
        val oldValue = CacheManager.get(key)
        CacheManager.put(key, value, saveTime)
        FlowLogRecorder.logVariableWrite(
            source = source,
            key = key,
            value = value,
            oldValue = oldValue,
            storage = VariableStorage.SOURCE
        )
        return value
    }

    /** 读取字符串缓存，仅在命中时记录读取日志；未命中或已过期时返回 null。 */
    @JavascriptInterface
    fun get(key: String): String? {
        val value = CacheManager.get(key)
        if (value != null) {
            FlowLogRecorder.logVariableRead(
                source = source,
                key = key,
                value = value,
                storage = VariableStorage.SOURCE
            )
        }
        return value
    }

    /** 删除缓存；只有删除前读到有效字符串值时才记录删除日志。 */
    @JavascriptInterface
    fun delete(key: String) {
        val oldValue = CacheManager.get(key)
        CacheManager.delete(key)
        if (oldValue != null) {
            FlowLogRecorder.logVariable(
                source = source,
                operations = listOf(
                    io.legado.app.model.debug.VariableOperation(
                        operationType = io.legado.app.model.debug.VariableOperationType.DELETE,
                        key = key,
                        oldValue = oldValue,
                        storage = VariableStorage.SOURCE
                    )
                ),
                message = "删除缓存 $key"
            )
        }
    }

    @JavascriptInterface
    fun putMemory(key: String, value: Any) {
        CacheManager.putMemory(key, value)
    }

    @JavascriptInterface
    fun getFromMemory(key: String): Any? {
        return CacheManager.getFromMemory(key)
    }

    @JavascriptInterface
    fun deleteMemory(key: String) {
        CacheManager.deleteMemory(key)
    }

    /** 读取整数缓存并在成功时记录日志；未命中、过期或无法转换时返回 null。 */
    @JavascriptInterface
    fun getInt(key: String): Int? {
        val value = CacheManager.getInt(key)
        if (value != null) {
            FlowLogRecorder.logVariableRead(
                source = source,
                key = key,
                value = value.toString(),
                storage = VariableStorage.SOURCE
            )
        }
        return value
    }

    /** 读取长整数缓存并在成功时记录日志；未命中、过期或无法转换时返回 null。 */
    @JavascriptInterface
    fun getLong(key: String): Long? {
        val value = CacheManager.getLong(key)
        if (value != null) {
            FlowLogRecorder.logVariableRead(
                source = source,
                key = key,
                value = value.toString(),
                storage = VariableStorage.SOURCE
            )
        }
        return value
    }

    /** 读取双精度数值缓存并在成功时记录日志；未命中、过期或无法转换时返回 null。 */
    @JavascriptInterface
    fun getDouble(key: String): Double? {
        val value = CacheManager.getDouble(key)
        if (value != null) {
            FlowLogRecorder.logVariableRead(
                source = source,
                key = key,
                value = value.toString(),
                storage = VariableStorage.SOURCE
            )
        }
        return value
    }
}
