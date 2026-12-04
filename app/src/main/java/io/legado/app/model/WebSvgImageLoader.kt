package io.legado.app.model

import android.graphics.BitmapFactory
import okhttp3.Dns
import okhttp3.OkHttpClient
import okio.ByteString.Companion.toByteString
import okio.ByteString.Companion.decodeBase64
import java.net.Proxy
import java.util.concurrent.TimeUnit

/** 单次章节内容处理期间使用的受限图像加载器；不执行书源规则、不转发凭据，也不跟随重定向。 */
class WebSvgImageLoader {
    private val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(8)
    private val cache = HashMap<String, String?>()
    private var totalBytes = 0

    /** 读取内嵌或远程栅格图像并转为 data URL；校验失败、超限或加载失败时返回 null。 */
    fun fetch(url: String): String? {
        if (url.startsWith("data:image/", true)) return runCatching {
            require(url.length <= 1_400_000)
            val bytes = url.substringAfter(";base64,").decodeBase64()?.toByteArray() ?: return null
            checkedData(bytes)
        }.getOrNull()
        if (totalBytes >= 2_097_152) return null
        if (cache.containsKey(url)) return cache[url]
        if (!WebSvgImage.isRemoteImageUrl(url) || cache.size >= 16) return null
        val remaining = TimeUnit.NANOSECONDS.toMillis(deadline - System.nanoTime())
        if (remaining <= 0) return null
        val result = runCatching {
            client.newBuilder().callTimeout(minOf(remaining, 3000), TimeUnit.MILLISECONDS).build()
                .newCall(WebImageNetworkPolicy.request(url)).execute().use { response ->
                    require(response.isSuccessful)
                    val body = response.body ?: return@use null
                    require(body.contentLength() <= 1_048_576)
                    val bytes = body.byteStream().use { it.readBytesBounded() }
                    checkedData(bytes)
                }
        }.getOrNull()
        cache[url] = result
        return result
    }

    private fun checkedData(bytes: ByteArray): String {
        totalBytes += bytes.size
        require(bytes.size <= 1_048_576 && totalBytes <= 2_097_152)
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        require(bounds.outWidth in 1..4096 && bounds.outHeight in 1..4096 &&
            bounds.outWidth.toLong() * bounds.outHeight <= 4_194_304)
        val mime = bounds.outMimeType
        require(mime in setOf("image/png", "image/jpeg", "image/gif", "image/webp"))
        return "data:$mime;base64,${bytes.toByteString().base64()}"
    }

    private fun java.io.InputStream.readBytesBounded(): ByteArray {
        val out = java.io.ByteArrayOutputStream()
        val buffer = ByteArray(8192)
        while (true) {
            val n = read(buffer)
            if (n < 0) return out.toByteArray()
            require(out.size() + n <= 1_048_576)
            out.write(buffer, 0, n)
        }
    }

    companion object {
        // 系统 DNS 查询可能晚于 OkHttp 请求超时结束，因此同时限制等待时长和并发工作线程数。
        private val dnsExecutor = java.util.concurrent.ThreadPoolExecutor(
            0, 2, 30, TimeUnit.SECONDS, java.util.concurrent.SynchronousQueue(),
            java.util.concurrent.ThreadFactory { task -> Thread(task, "WebSvgDns").apply { isDaemon = true } },
        )

        private fun resolve(host: String): List<java.net.InetAddress> {
            val task = dnsExecutor.submit<List<java.net.InetAddress>> { Dns.SYSTEM.lookup(host) }
            return try {
                task.get(1500, TimeUnit.MILLISECONDS)
            } finally {
                task.cancel(true)
            }
        }

        private val client by lazy {
            OkHttpClient.Builder().proxy(Proxy.NO_PROXY).followRedirects(false)
                .followSslRedirects(false).retryOnConnectionFailure(false)
                .connectTimeout(2, TimeUnit.SECONDS).readTimeout(2, TimeUnit.SECONDS)
                .dns(object : Dns {
                    override fun lookup(hostname: String): List<java.net.InetAddress> = resolve(hostname).also { addresses ->
                        require(addresses.isNotEmpty() && addresses.all(WebImageNetworkPolicy::isPublicAddress)) {
                            "Non-public avatar address"
                        }
                    }
                }).build()
        }
    }
}
