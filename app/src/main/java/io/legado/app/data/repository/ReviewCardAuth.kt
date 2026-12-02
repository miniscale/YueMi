package io.legado.app.data.repository

import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import java.security.MessageDigest

/** No credential text is carried by exceptions or cache/recovery identities. */
class ReviewCardContextChangedException : IllegalStateException("account_changed")

/** A request may use a changing native cookie jar, but its old result must never be published. */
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

/** Length framing avoids ambiguous concatenations; only the digest leaves the data layer. */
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
