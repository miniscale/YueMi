package io.legado.app.help.http

import okhttp3.internal.publicsuffix.PublicSuffixDatabase
import org.junit.rules.ExternalResource
import java.security.MessageDigest

/**
 * Android 单测没有 AssetManager，改用同版真实 PSL 的 JVM 资源读取器。
 * 仅替换 I/O，仍由 OkHttp 原有 PSL 算法校验域名，测试结束恢复原实例。
 * 反射签名已由 okhttp-android 5.3.2 classes.jar 的 javap 输出核对。
 */
class CookiePublicSuffixFixture : ExternalResource() {
    private var original: Any? = null
    private val instanceField = PublicSuffixDatabase::class.java.getDeclaredField("instance").apply {
        isAccessible = true
    }

    override fun before() {
        val bytes = checkNotNull(javaClass.getResourceAsStream("/okhttp3/internal/publicsuffix/PublicSuffixDatabase.list")) {
            "Missing authentic OkHttp 5.3.2 PSL test resource"
        }.use { it.readBytes() }
        val hash = MessageDigest.getInstance("SHA-256").digest(bytes)
            .joinToString("") { "%02x".format(it.toInt() and 255) }
        check(hash == "c75ab827afd7ffff59a51b14729c25dbfc3b45237eb40ccf02bec7b7d44304a4")
        val listType = Class.forName("okhttp3.internal.publicsuffix.PublicSuffixList")
        val resource = Class.forName("okhttp3.internal.publicsuffix.ResourcePublicSuffixList")
            .getDeclaredConstructor().newInstance()
        val database = PublicSuffixDatabase::class.java.getDeclaredConstructor(listType)
            .newInstance(resource)
        // 先验证真实资源可读，避免夹具失败时污染全局实例。
        check(database.getEffectiveTldPlusOne("com") == null)
        check(database.getEffectiveTldPlusOne("login.example.com") == "example.com")
        original = instanceField.get(null)
        instanceField.set(null, database)
    }

    override fun after() {
        original?.let { instanceField.set(null, it) }
        original = null
    }
}
