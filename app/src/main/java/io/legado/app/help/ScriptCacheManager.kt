package io.legado.app.help

import android.webkit.JavascriptInterface
import androidx.annotation.Keep

/**
 * 带固定源身份的脚本缓存门面。普通键保留共享语义，私有键只允许原生登录等专用接口访问。
 * 身份在创建时捕获，脚本后续修改 source URL 不会改变门面的边界。
 */
@Keep
@Suppress("unused")
class ScriptCacheManager(sourceKey: String?) {
    private val policy = ScriptCachePolicy(sourceKey)

    @JvmOverloads
    @JavascriptInterface
    fun put(key: String, value: Any, saveTime: Int = 0) =
        CacheManager.put(policy.check(key), value, saveTime)

    @JavascriptInterface
    fun putMemory(key: String, value: Any) = CacheManager.putMemory(policy.check(key), value)

    @JavascriptInterface
    fun getFromMemory(key: String): Any? = CacheManager.getFromMemory(policy.check(key))

    @JavascriptInterface
    fun deleteMemory(key: String) = CacheManager.deleteMemory(policy.check(key))

    @JavascriptInterface
    fun get(key: String): String? = CacheManager.get(policy.check(key))

    @JavascriptInterface
    fun get(key: String, onlyDisk: Boolean): String? = CacheManager.get(policy.check(key), onlyDisk)

    @JavascriptInterface
    fun getInt(key: String): Int? = CacheManager.getInt(policy.check(key))

    @JavascriptInterface
    fun getLong(key: String): Long? = CacheManager.getLong(policy.check(key))

    @JavascriptInterface
    fun getDouble(key: String): Double? = CacheManager.getDouble(policy.check(key))

    @JavascriptInterface
    fun getFloat(key: String): Float? = CacheManager.getFloat(policy.check(key))

    @JavascriptInterface
    fun getByteArray(key: String): ByteArray? = CacheManager.getByteArray(policy.check(key))

    @JvmOverloads
    @JavascriptInterface
    fun putFile(key: String, value: String, saveTime: Int = 0) =
        CacheManager.putFile(policy.check(key), value, saveTime)

    @JavascriptInterface
    fun getFile(key: String): String? = CacheManager.getFile(policy.check(key))

    @JavascriptInterface
    fun delete(key: String) = CacheManager.delete(policy.check(key))
}

/** WebView 接口只暴露字符串，避免将任意 Java 对象交给网页。 */
@Keep
@Suppress("unused")
class SourceWebCacheManager(sourceKey: String?) {
    private val cache = ScriptCacheManager(sourceKey)

    @JvmOverloads
    @JavascriptInterface
    fun put(key: String, value: String, saveTime: Int = 0) = cache.put(key, value, saveTime)

    @JavascriptInterface
    fun putMemory(key: String, value: String) = cache.putMemory(key, value)

    @JavascriptInterface
    fun getFromMemory(key: String): String? = cache.getFromMemory(key)?.toString()

    @JavascriptInterface
    fun deleteMemory(key: String) = cache.deleteMemory(key)

    @JavascriptInterface
    fun get(key: String): String? = cache.get(key)

    @JavascriptInterface
    fun get(key: String, onlyDisk: Boolean): String? = cache.get(key, onlyDisk)

    @JvmOverloads
    @JavascriptInterface
    fun putFile(key: String, value: String, saveTime: Int = 0) = cache.putFile(key, value, saveTime)

    @JavascriptInterface
    fun getFile(key: String): String? = cache.getFile(key)

    @JavascriptInterface
    fun delete(key: String) = cache.delete(key)
}
