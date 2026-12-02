package io.legado.app.data.repository

import io.legado.app.domain.model.ReviewCardResponse
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.nio.ByteBuffer
import java.nio.charset.CodingErrorAction
import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import java.util.zip.CRC32

/** Private, bounded cache for the original chapter response used by review-card selectors. */
class ReviewCardResponseCache(
    private val directory: File,
    private val maxEntryBytes: Int = 2 * 1024 * 1024,
    private val maxTotalBytes: Long = 16 * 1024 * 1024,
    private val maxEntries: Int = 16,
    private val ttlMillis: Long = 24 * 60 * 60 * 1000L,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    init {
        require(maxEntryBytes >= 0 && maxTotalBytes >= 0 && maxEntries >= 0 && ttlMillis >= 0)
    }

    @Synchronized
    fun get(identity: String, extractedContent: String): ReviewCardResponse? = runCatching {
        val key = key(identity, extractedContent)
        val file = File(directory, "$key.rc")
        if (!file.isFile || file.length() > maxFileBytes()) return null
        DataInputStream(BufferedInputStream(FileInputStream(file))).use { input ->
            if (input.readInt() != MAGIC) return@use null
            val storedAt = input.readLong()
            val bodySize = input.readInt()
            val baseSize = input.readInt()
            val expectedCrc = input.readLong()
            if (bodySize < 0 || bodySize > maxEntryBytes || baseSize < 0 || baseSize > MAX_BASE_URL_BYTES) {
                file.delete()
                return@use null
            }
            val dataSize = bodySize.toLong() + baseSize
            if (dataSize > maxFileBytes() || file.length() != HEADER_BYTES + dataSize) {
                file.delete()
                return@use null
            }
            val bodyBytes = ByteArray(bodySize)
            val baseBytes = ByteArray(baseSize)
            input.readFully(bodyBytes)
            input.readFully(baseBytes)
            if (input.read() != -1) {
                file.delete()
                return@use null
            }
            val crc = CRC32().apply { update(bodyBytes); update(baseBytes) }.value
            if (crc != expectedCrc || expired(storedAt, clock())) {
                file.delete()
                return@use null
            }
            val decoder = StandardCharsets.UTF_8.newDecoder()
                .onMalformedInput(CodingErrorAction.REPORT)
                .onUnmappableCharacter(CodingErrorAction.REPORT)
            val body = decoder.decode(ByteBuffer.wrap(bodyBytes)).toString()
            val base = StandardCharsets.UTF_8.newDecoder()
                .onMalformedInput(CodingErrorAction.REPORT)
                .onUnmappableCharacter(CodingErrorAction.REPORT)
                .decode(ByteBuffer.wrap(baseBytes)).toString()
            file.setLastModified(clock())
            ReviewCardResponse(body, base)
        }
    }.getOrNull()

    @Synchronized
    fun put(identity: String, extractedContent: String, response: ReviewCardResponse): Boolean {
        val key = runCatching { key(identity, extractedContent) }.getOrNull() ?: return false
        val target = File(directory, "$key.rc")
        val bodySize = utf8Length(response.body, maxEntryBytes)
        val baseSize = utf8Length(response.baseUrl, MAX_BASE_URL_BYTES)
        if (bodySize == null || baseSize == null) {
            target.delete()
            return false
        }
        if (!directory.exists() && !directory.mkdirs()) return false
        if (!directory.isDirectory) return false
        val bodyBytes = encodeUtf8(response.body, bodySize) ?: run { target.delete(); return false }
        val baseBytes = encodeUtf8(response.baseUrl, baseSize) ?: run { target.delete(); return false }
        val crc = CRC32().apply { update(bodyBytes); update(baseBytes) }.value
        val temp = File(directory, "$key.${Thread.currentThread().id}.tmp")
        val writeOk = runCatching {
            DataOutputStream(BufferedOutputStream(FileOutputStream(temp))).use { output ->
                output.writeInt(MAGIC)
                output.writeLong(clock())
                output.writeInt(bodySize)
                output.writeInt(baseSize)
                output.writeLong(crc)
                output.write(bodyBytes)
                output.write(baseBytes)
                output.flush()
            }
            true
        }.getOrDefault(false)
        if (!writeOk) {
            temp.delete()
            return false
        }
        if (target.exists() && !target.delete()) {
            temp.delete()
            return false
        }
        if (!temp.renameTo(target)) {
            temp.delete()
            return false
        }
        evict()
        return target.isFile && target.length() <= maxFileBytes()
    }

    private fun evict() {
        val files = directory.listFiles { file -> file.isFile && file.name.endsWith(".rc") }
            ?.toMutableList() ?: return
        val now = clock()
        files.forEach { file ->
            val storedAt = runCatching {
                DataInputStream(BufferedInputStream(FileInputStream(file))).use { input ->
                    if (input.readInt() == MAGIC) input.readLong() else Long.MIN_VALUE
                }
            }.getOrDefault(Long.MIN_VALUE)
            if (storedAt == Long.MIN_VALUE || expired(storedAt, now) || file.length() > maxFileBytes()) file.delete()
        }
        val valid = directory.listFiles { file -> file.isFile && file.name.endsWith(".rc") }
            ?.sortedByDescending { it.lastModified() } ?: return
        var bytes = 0L
        var count = 0
        valid.forEach { file ->
            val next = bytes + file.length()
            if (count >= maxEntries || next > maxTotalBytes) file.delete()
            else { count++; bytes = next }
        }
    }

    private fun expired(storedAt: Long, now: Long): Boolean =
        storedAt <= 0L || now < storedAt || now - storedAt > ttlMillis

    private fun maxFileBytes(): Long = maxEntryBytes.toLong() + MAX_BASE_URL_BYTES + HEADER_BYTES

    private fun key(identity: String, extractedContent: String): String {
        val identityDigest = MessageDigest.getInstance("SHA-256")
        updateFramed(identityDigest, identity)
        val bodyDigest = MessageDigest.getInstance("SHA-256")
        updateUtf8(bodyDigest, extractedContent)
        identityDigest.update(bodyDigest.digest())
        return identityDigest.digest().joinToString("") { "%02x".format(it) }
    }

    private fun updateFramed(digest: MessageDigest, value: String) {
        digest.update(byteArrayOf(0x52, 0x43, 0x01))
        updateUtf8(digest, value)
        digest.update(0x00)
    }

    /** Incremental UTF-8 hashing avoids allocating a second copy of a large extracted chapter. */
    private fun updateUtf8(digest: MessageDigest, value: String) {
        var index = 0
        while (index < value.length) {
            val first = value[index].code
            val codePoint = when {
                first in 0xD800..0xDBFF && index + 1 < value.length && value[index + 1].code in 0xDC00..0xDFFF -> {
                    val second = value[index + 1].code
                    index++
                    0x10000 + ((first - 0xD800) shl 10) + (second - 0xDC00)
                }
                first in 0xD800..0xDFFF -> 0xFFFD
                else -> first
            }
            when {
                codePoint <= 0x7F -> digest.update(codePoint.toByte())
                codePoint <= 0x7FF -> {
                    digest.update((0xC0 or (codePoint shr 6)).toByte())
                    digest.update((0x80 or (codePoint and 0x3F)).toByte())
                }
                codePoint <= 0xFFFF -> {
                    digest.update((0xE0 or (codePoint shr 12)).toByte())
                    digest.update((0x80 or ((codePoint shr 6) and 0x3F)).toByte())
                    digest.update((0x80 or (codePoint and 0x3F)).toByte())
                }
                else -> {
                    digest.update((0xF0 or (codePoint shr 18)).toByte())
                    digest.update((0x80 or ((codePoint shr 12) and 0x3F)).toByte())
                    digest.update((0x80 or ((codePoint shr 6) and 0x3F)).toByte())
                    digest.update((0x80 or (codePoint and 0x3F)).toByte())
                }
            }
            index++
        }
    }

    /** Returns null once the bounded byte budget is exceeded, before allocating encoded bytes. */
    private fun utf8Length(value: String, limit: Int): Int? {
        var size = 0L
        var index = 0
        while (index < value.length) {
            val first = value[index].code
            size += when {
                first <= 0x7F -> 1
                first <= 0x7FF -> 2
                first in 0xD800..0xDBFF && index + 1 < value.length && value[index + 1].code in 0xDC00..0xDFFF -> 4
                first in 0xD800..0xDFFF -> 3
                else -> 3
            }
            if (size > limit) return null
            if (first in 0xD800..0xDBFF && index + 1 < value.length && value[index + 1].code in 0xDC00..0xDFFF) index++
            index++
        }
        return size.toInt()
    }

    private fun encodeUtf8(value: String, expectedSize: Int): ByteArray? = runCatching {
        val buffer = StandardCharsets.UTF_8.newEncoder()
            .onMalformedInput(CodingErrorAction.REPORT)
            .onUnmappableCharacter(CodingErrorAction.REPORT)
            .encode(java.nio.CharBuffer.wrap(value))
        if (buffer.remaining() != expectedSize) return null
        ByteArray(expectedSize).also { buffer.get(it) }
    }.getOrNull()

    private companion object {
        const val MAGIC = 0x52434331
        const val HEADER_BYTES = 4L + 8 + 4 + 4 + 8
        const val MAX_BASE_URL_BYTES = 8192
    }
}
