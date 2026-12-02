package io.legado.app.web

import java.security.MessageDigest
import java.security.SecureRandom

/** Shared HTTP/WebSocket token policy; legacy clients retain the existing token transports. */
object WebServiceAuth {
    const val EXPLICITLY_DISABLED_KEY = "webServiceAuthExplicitlyDisabled"

    /** Legacy false may have been written by preference inflation, so it is not an opt-out. */
    fun isEnabled(storedEnabled: Boolean?, explicitlyDisabled: Boolean): Boolean =
        storedEnabled != false || !explicitlyDisabled

    /** Generate 256 random bits without relying on a device identifier. */
    fun newToken(): String {
        val bytes = ByteArray(32)
        SecureRandom().nextBytes(bytes)
        val hex = "0123456789abcdef"
        return buildString(64) {
            bytes.forEach { byte ->
                val value = byte.toInt() and 0xff
                append(hex[value ushr 4])
                append(hex[value and 0xf])
            }
        }
    }

    /** Query tokens support WebSocket/image clients; header transports keep their existing priority. */
    fun isAuthorized(
        enabled: Boolean,
        expectedToken: String,
        parameters: Map<String, List<String>>,
        headers: Map<String, String>
    ): Boolean {
        if (!enabled) return true
        val token = parameters["token"]?.firstOrNull()
            ?: headers["authorization"]?.let {
                if (it.startsWith("Bearer ", ignoreCase = true)) it.substring(7) else ""
            }
            ?: headers["token"]
        return !token.isNullOrBlank() && expectedToken.isNotBlank() &&
            MessageDigest.isEqual(token.toByteArray(Charsets.UTF_8), expectedToken.toByteArray(Charsets.UTF_8))
    }
}
