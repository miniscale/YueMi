package io.legado.app.model

import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.Request
import java.net.InetAddress

/** Public-only avatar requests. Check literals before OkHttp bypasses its DNS hook. */
internal object WebImageNetworkPolicy {
    /** Parses through OkHttp first, so the policy and the eventual socket use the same host. */
    fun request(raw: String): Request {
        require(WebSvgImage.isRemoteImageUrl(raw)) { "Invalid avatar URL" }
        val url = requireNotNull(raw.toHttpUrlOrNull()) { "Invalid avatar URL" }
        val host = url.host
        if (host.contains(':') || host.all { it in '0'..'9' || it == '.' }) {
            // This branch is numeric only: InetAddress cannot initiate a hostname DNS lookup here.
            require(isPublicAddress(InetAddress.getByName(host))) { "Non-public avatar address" }
        }
        return Request.Builder().url(url).build()
    }

    /** Shared by literal preflight and DNS answers, including metadata and reserved networks. */
    fun isPublicAddress(address: InetAddress): Boolean {
        if (address.isAnyLocalAddress || address.isLoopbackAddress || address.isLinkLocalAddress ||
            address.isSiteLocalAddress || address.isMulticastAddress) return false
        val bytes = address.address.map { it.toInt() and 0xff }
        if (bytes.size == 4) {
            val a = bytes[0]
            val b = bytes[1]
            val c = bytes[2]
            return !(a == 0 || a == 10 || a == 127 || a >= 224 ||
                a == 100 && b in 64..127 || a == 169 && b == 254 ||
                a == 172 && b in 16..31 || a == 192 && (b == 168 || b == 0 && c in listOf(0, 2)) ||
                a == 198 && (b in 18..19 || b == 51 && c == 100) || a == 203 && b == 0 && c == 113)
        }
        // Only globally routed unicast IPv6; excludes ULA, NAT64 and IPv4 transition tunnels.
        return bytes.size == 16 && bytes[0] and 0xe0 == 0x20 &&
            !(bytes[0] == 0x20 && bytes[1] == 0x02) &&
            !(bytes[0] == 0x20 && bytes[1] == 0x01 && bytes[2] <= 1) &&
            !(bytes[0] == 0x20 && bytes[1] == 0x01 && bytes[2] == 0x0d && bytes[3] == 0xb8)
    }
}
