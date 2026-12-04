package io.legado.app.data.repository

import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import java.security.MessageDigest

/** 异常及缓存/恢复标识均不携带凭据原文。 */
class ReviewCardContextChangedException : IllegalStateException("account_changed")

/** 请求可能使用不断变化的原生 Cookie 存储，但绝不能发布其旧结果。 */
class ReviewCardAuthGuard(private val expected: String, private val current: () -> String) {
    fun checkCurrent() {
        if (expected != current()) throw ReviewCardContextChangedException()
    }

    suspend fun <T> run(block: suspend () -> T): T {
        currentCoroutineContext().ensureActive()
        checkCurrent()
        val result = block()
        currentCoroutineContext().ensureActive()
        checkCurrent()
        return result
    }
}

/** 通过长度分帧避免拼接歧义；仅摘要可传出数据层。 */
object ReviewCardAuthFingerprint {
    fun hash(vararg values: String): String {
        val digest = MessageDigest.getInstance("SHA-256")
        values.forEach { value ->
            val bytes = value.toByteArray(Charsets.UTF_8)
            digest.update(byteArrayOf((bytes.size ushr 24).toByte(), (bytes.size ushr 16).toByte(),
                (bytes.size ushr 8).toByte(), bytes.size.toByte()))
            digest.update(bytes)
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }
}
