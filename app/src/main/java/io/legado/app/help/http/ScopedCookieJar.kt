package io.legado.app.help.http

import okhttp3.Cookie
import okhttp3.HttpUrl
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream

/**
 * 自动 Cookie 的属性容器。身份按 name/domain/path 区分，会话项永不编码到磁盘。
 * 无版本的旧扁平记录无法证明作用域，读取时保守失效。
 * 调用方负责锁定容器及其持久化写入，避免响应并发覆盖。
 */
internal class ScopedCookieJar(encoded: String? = null, private val now: () -> Long = System::currentTimeMillis) {
    private val cookies = decode(encoded).toMutableList()

    fun save(incoming: List<Cookie>) {
        incoming.forEach { cookie ->
            cookies.removeAll { it.name == cookie.name && it.domain == cookie.domain && it.path == cookie.path }
            if (cookie.expiresAt > now()) cookies.add(cookie)
        }
        cookies.removeAll { it.expiresAt <= now() }
    }

    fun matching(url: HttpUrl): List<Cookie> = cookies.filter {
        it.expiresAt > now() && it.matches(url)
    }.sortedByDescending { it.path.length }

    fun header(url: HttpUrl): String = matching(url).joinToString("; ") { "${it.name}=${it.value}" }

    /** 只供认证摘要使用，覆盖未匹配当前路径的会话；不能作为请求头发送。 */
    fun authenticationState(): String = cookies.filter { it.expiresAt > now() }
        .sortedWith(compareBy({ it.domain }, { it.path }, { it.name }))
        .joinToString("\n") { "${it.hostOnly}|${it.expiresAt}|$it" }

    fun remove(url: HttpUrl, name: String? = null) {
        cookies.removeAll { it.matches(url) && (name == null || it.name == name) }
    }

    fun encodePersistent(): String {
        val output = ByteArrayOutputStream()
        DataOutputStream(output).use { data ->
            val persistent = cookies.filter { it.persistent && it.expiresAt > now() }
            data.writeInt(persistent.size)
            persistent.forEach {
                data.writeString(it.name)
                data.writeString(it.value)
                data.writeString(it.domain)
                data.writeString(it.path)
                data.writeLong(it.expiresAt)
                data.writeBoolean(it.hostOnly)
                data.writeBoolean(it.secure)
                data.writeBoolean(it.httpOnly)
                data.writeBoolean(it.sameSite != null)
                it.sameSite?.let { sameSite -> data.writeString(sameSite) }
            }
        }
        return PREFIX + output.toByteArray().joinToString("") { "%02x".format(it.toInt() and 255) }
    }

    private fun decode(encoded: String?): List<Cookie> {
        if (encoded == null || !encoded.startsWith(PREFIX)) return emptyList()
        return runCatching {
            val hex = encoded.removePrefix(PREFIX)
            require(hex.length % 2 == 0)
            val bytes = ByteArray(hex.length / 2) { hex.substring(it * 2, it * 2 + 2).toInt(16).toByte() }
            DataInputStream(ByteArrayInputStream(bytes)).use { data ->
                val count = data.readInt()
                require(count in 0..10000)
                List(count) {
                    val builder = Cookie.Builder().name(data.readString()).value(data.readString())
                    val domain = data.readString()
                    builder.path(data.readString()).expiresAt(data.readLong())
                    if (data.readBoolean()) builder.hostOnlyDomain(domain) else builder.domain(domain)
                    if (data.readBoolean()) builder.secure()
                    if (data.readBoolean()) builder.httpOnly()
                    if (data.readBoolean()) builder.sameSite(data.readString())
                    builder.build()
                }.also { require(data.available() == 0) }
            }
        }.getOrDefault(emptyList())
    }

    // 显式长度避免 writeUTF 的 65535 字节上限；读取先核对剩余长度再分配。
    private fun DataOutputStream.writeString(value: String) {
        val bytes = value.toByteArray(Charsets.UTF_8)
        writeInt(bytes.size)
        write(bytes)
    }

    private fun DataInputStream.readString(): String {
        val size = readInt()
        require(size in 0..available())
        val bytes = ByteArray(size)
        readFully(bytes)
        return bytes.toString(Charsets.UTF_8)
    }

    companion object {
        private const val PREFIX = "cookie-v2:"
    }
}
