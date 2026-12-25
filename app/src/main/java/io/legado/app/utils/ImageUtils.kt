package io.legado.app.utils

import com.script.rhino.RhinoInterruptError
import io.legado.app.constant.AppLog
import io.legado.app.data.entities.BaseSource
import io.legado.app.data.entities.Book
import io.legado.app.data.entities.BookSource
import io.legado.app.data.entities.RssSource
import kotlinx.coroutines.CancellationException
import java.io.BufferedInputStream
import java.io.ByteArrayInputStream
import java.io.InputStream

/** 统一处理封面、正文和漫画的图片解密，并保留已解密图片的降级路径。 */
object ImageUtils {

    /**
     * @param isCover 是否使用封面解密规则
     * @return 解密结果；规则失败时仅对原始图片降级，无规则时原样返回
     */
    fun decode(
        src: String, bytes: ByteArray, isCover: Boolean,
        source: BaseSource?, book: Book? = null
    ): ByteArray? {
        val ruleJs = getRuleJs(source, isCover)
        if (ruleJs.isNullOrBlank()) return bytes
        val originalIsImage = isImageBytes(bytes)
        // 内联图片可能已由书源 JS 解密；密文形式的 data URL 仍须执行规则。
        if (originalIsImage && src.startsWith("data:", ignoreCase = true)) {
            return bytes
        }
        val decoded = kotlin.runCatching {
            source?.evalJS(ruleJs) {
                put("book", book)
                // 原始图片需用于失败回退，不能把唯一副本交给可能原地修改数组的脚本。
                put("result", if (originalIsImage) bytes.copyOf() else bytes)
                put("src", src)
            } as ByteArray
        }.onFailure {
            AppLog.putDebug("${src}解密错误", it)
        }.getOrNull()
        return if (originalIsImage && (decoded == null || !isImageBytes(decoded))) bytes else decoded
    }

    /** 流入口保留 result 为 InputStream 的脚本契约；流的关闭仍由调用者负责。 */
    fun decode(
        src: String, inputStream: InputStream, isCover: Boolean,
        source: BaseSource?, book: Book? = null
    ): InputStream? {
        val ruleJs = getRuleJs(source, isCover)
        if (ruleJs.isNullOrBlank()) return inputStream
        // 有界预读后重置，并保留脚本继续 mark/reset 的能力；回推流不支持此契约。
        val stream = BufferedInputStream(inputStream, 512)
        stream.mark(512)
        val prefix = ByteArray(512)
        var count = 0
        while (count < prefix.size) {
            val read = stream.read(prefix, count, prefix.size - count)
            if (read < 0) break
            if (read == 0) {
                val byte = stream.read()
                if (byte < 0) break
                prefix[count++] = byte.toByte()
            } else {
                count += read
            }
        }
        stream.reset()
        val originalIsImage = isImageBytes(prefix.copyOf(count))
        if (src.startsWith("data:", ignoreCase = true) && originalIsImage) return stream
        // 只有原始图片才可能回退，读取失败仍沿调用方现有错误路径传播。
        val original = if (originalIsImage) stream.readBytes() else null
        val decoded = kotlin.runCatching {
            source?.evalJS(ruleJs) {
                put("book", book)
                put("result", original?.inputStream() ?: stream)
                put("src", src)
            } as ByteArray
        }.onFailure {
            AppLog.putDebug("${src}解密错误", it)
        }.getOrNull()
        val result = if (originalIsImage && (decoded == null || !isImageBytes(decoded))) original else decoded
        return result?.let { ByteArrayInputStream(it) }
    }

    fun skipDecode(source: BaseSource?, isCover: Boolean): Boolean = getRuleJs(source, isCover).isNullOrBlank()

    /**
     * 对成品或已缓存的 data: 图片补跑 imageDecode 规则，不把真实图片交给脚本。
     *
     * 部分书源把 imageDecode 当作图片加载回调，用它清理正文处理阶段写入的点击守卫。
     * 密文首次下载已执行解密规则，不应额外调用。
     */
    fun runDecodeRuleForSideEffect(src: String, source: BaseSource?, book: Book?) {
        if (source == null || !src.startsWith("data:", ignoreCase = true)) return
        val ruleJs = getRuleJs(source, isCover = false)
        if (ruleJs.isNullOrBlank()) return
        try {
            source.evalJS(ruleJs) {
                put("book", book)
                put("result", ByteArray(0))
                put("src", src)
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: RhinoInterruptError) {
            (e.cause as? CancellationException)?.let { throw it }
            AppLog.putDebug("内联图片加载回调执行失败", e)
        } catch (e: Exception) {
            AppLog.putDebug("内联图片加载回调执行失败", e)
        }
    }

    /**
     * 以有界文件头识别成品图片，避免重复解密；这不是像素有效性校验。
     * ISO 容器必须带图片品牌，XML 必须包含 SVG 根标签，不能把视频或错误响应误作图片。
     */
    internal fun isImageBytes(bytes: ByteArray): Boolean {
        fun matches(offset: Int, signature: ByteArray): Boolean =
            bytes.size >= offset + signature.size && signature.indices.all { bytes[offset + it] == signature[it] }
        fun ascii(offset: Int, signature: String) = matches(offset, signature.toByteArray(Charsets.US_ASCII))
        if (matches(0, byteArrayOf(0x89.toByte(), 0x50, 0x4e, 0x47, 13, 10, 26, 10))) return true
        if (matches(0, byteArrayOf(0xff.toByte(), 0xd8.toByte(), 0xff.toByte()))) return true
        if (ascii(0, "GIF87a") || ascii(0, "GIF89a")) return true
        if (bytes.size >= 14 && ascii(0, "BM")) return true
        if (bytes.size >= 12 && ascii(0, "RIFF") && ascii(8, "WEBP")) return true
        if (bytes.size >= 12 && ascii(4, "ftyp")) {
            val brand = String(bytes, 8, 4, Charsets.US_ASCII)
            return brand in imageBrands
        }
        val head = String(bytes, 0, minOf(bytes.size, 512), Charsets.UTF_8).trimStart('\uFEFF', ' ', '\n', '\r', '\t')
        return svgPrefix.matches(head)
    }

    private val imageBrands = setOf("avif", "avis", "heic", "heix", "hevc", "hevx", "mif1", "msf1")
    private val svgPrefix = Regex("(?:<\\?xml[^?]*\\?>\\s*)?(?:<!--.*?-->\\s*)*<svg(?:\\s|/?>).*", RegexOption.DOT_MATCHES_ALL)

    private fun getRuleJs(source: BaseSource?, isCover: Boolean): String? = when (source) {
        is BookSource -> if (isCover) source.coverDecodeJs else source.getContentRule().imageDecode
        is RssSource -> source.coverDecodeJs
        else -> null
    }
}
