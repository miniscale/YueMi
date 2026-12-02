package io.legado.app.model

import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.*
import org.junit.Test
import java.net.InetAddress

class WebImageNetworkPolicyTest {
    @Test fun rejectsPrivateLiteralBeforeOkHttpInterceptorOrSocket() {
        var entered = 0
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            entered++
            Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1)
                .code(200).message("local fixture").body(byteArrayOf().toResponseBody()).build()
        }.build()
        listOf("127.0.0.1", "127.1", "0.0.0.0", "10.0.0.1", "172.16.0.1", "192.168.1.1",
            "169.254.169.254", "100.100.100.200", "100.64.0.1", "[::1]", "[::]", "[fc00::1]",
            "[fe80::1]", "[::ffff:127.0.0.1]", "[::ffff:192.168.0.1]").forEach { host ->
            try {
                client.newCall(WebImageNetworkPolicy.request("http://$host/avatar.png")).execute().close()
                fail("Accepted private literal: $host")
            } catch (_: IllegalArgumentException) { }
        }
        assertEquals(0, entered)
    }

    @Test fun publicDomainAndLiteralUseRealOkHttp532WithoutNetwork() {
        val seen = mutableListOf<String>()
        val client = OkHttpClient.Builder().dns { error("Unexpected DNS") }.addInterceptor { chain ->
            seen.add(chain.request().url.host)
            Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1)
                .code(200).message("local fixture").body(byteArrayOf().toResponseBody()).build()
        }.build()
        listOf("https://example.com/a", "https://8.8.8.8/a", "https://[2606:4700:4700::1111]/a").forEach {
            client.newCall(WebImageNetworkPolicy.request(it)).execute().use { response -> assertEquals(200, response.code) }
        }
        assertEquals(listOf("example.com", "8.8.8.8", "2606:4700:4700::1111"), seen)
    }

    @Test fun redirectsCannotReachPrivateLiteralOrAnotherHost() {
        var entered = 0
        val client = OkHttpClient.Builder().followRedirects(false).followSslRedirects(false)
            .dns { error("Unexpected DNS") }.addInterceptor { chain ->
                entered++
                Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1)
                    .code(302).message("local fixture").header("Location", "http://169.254.169.254/avatar")
                    .body(byteArrayOf().toResponseBody()).build()
            }.build()
        client.newCall(WebImageNetworkPolicy.request("https://example.com/a")).execute().use {
            assertEquals(302, it.code)
        }
        assertEquals(1, entered)
    }

    @Test fun dnsAddressesUseTheSamePublicPredicate() {
        listOf("127.0.0.1", "192.168.0.1", "169.254.169.254", "100.100.100.200", "::1", "fc00::1", "fe80::1").forEach {
            assertFalse(it, WebImageNetworkPolicy.isPublicAddress(InetAddress.getByName(it)))
        }
        listOf("8.8.8.8", "2606:4700:4700::1111").forEach {
            assertTrue(it, WebImageNetworkPolicy.isPublicAddress(InetAddress.getByName(it)))
        }
    }

    @Test fun rejectsCredentialsControlsAndNonHttpSchemes() {
        listOf("https://u:p@example.com/a", "https://example.com/a\n", "http://example.com/%0d%0aX", "file:///tmp/a").forEach {
            try { WebImageNetworkPolicy.request(it); fail("Accepted invalid URL") } catch (_: IllegalArgumentException) { }
        }
    }
}
