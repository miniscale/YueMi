package io.legado.app.help.config

import android.util.AtomicFile
import com.google.gson.JsonArray
import com.google.gson.JsonElement
import com.google.gson.JsonNull
import com.google.gson.JsonObject
import com.google.gson.JsonPrimitive
import com.google.gson.Strictness
import com.google.gson.stream.JsonReader
import com.google.gson.stream.JsonToken
import io.legado.app.model.NativeReviewCardTemplate
import io.legado.app.model.NativeReviewCardTypography
import io.legado.app.utils.getPrefBoolean
import io.legado.app.utils.getPrefInt
import splitties.init.appCtx
import java.io.File
import java.io.StringReader
import java.math.BigDecimal
import java.util.Collections

/**
 * 正文卡片的唯一已应用配置。整个快照原子落盘后才发布，旧偏好只在首次迁移时读取。
 *
 * 所有写入通过同一个锁检查 revision，调用者应在 IO 线程首次加载和应用；主题仅用 [applyStyle]。
 * 损坏的新文件不会被当成“未迁移”，也不会被旧气泡包静默覆盖。失败时保留旧文件和原偏好，
 * 只提供 revision=0 的临时回退；重试迁移成功前不能应用草稿。成功和失败回退均缓存，避免正文逐图 IO。
 */
object NativeReviewCardSettings {
    val TYPES: Set<String> = Collections.unmodifiableSet(
        linkedSetOf("godReview", "authorReview", "authorSay", "chapterSay")
    )
    private const val MAX_JSON_LENGTH = 65_536
    private const val MAX_FILE_BYTES = MAX_JSON_LENGTH * 4
    private val store by lazy {
        Store(
            read = {
                val target = settingsFile()
                if (!target.baseFile.exists() && !File(target.baseFile.path + ".bak").exists()) {
                    null
                } else {
                    target.openRead().use { input ->
                        val bytes = input.readBytesBounded(MAX_FILE_BYTES)
                        bytes.toString(Charsets.UTF_8)
                    }
                }
            },
            write = { raw ->
                val target = settingsFile()
                val output = target.startWrite()
                try {
                    output.write(raw.toByteArray(Charsets.UTF_8))
                    target.finishWrite(output)
                } catch (error: Exception) {
                    target.failWrite(output)
                    throw error
                }
            },
            legacy = {
                val template = NativeReviewCardTemplate.parse(
                    BubblePackageManager.currentEntry().config.nativeReviewTemplate
                ) ?: error("旧卡片模板无效，原配置已保留")
                val size = appCtx.getPrefInt("nativeReviewCardTextSize", 16).coerceIn(10, 40)
                Snapshot(
                    convertLegacySvg = appCtx.getPrefBoolean("nativeReviewCardEnabled", true),
                    template = template,
                    typography = NativeReviewCardTypography.fromLegacy(size.toFloat(), template),
                    legacyTextSize = size,
                    styleSource = "legacy-bubble",
                )
            },
        )
    }

    data class Snapshot(
        val revision: Long = 0,
        val showTypes: Set<String> = TYPES,
        val convertLegacySvg: Boolean = true,
        val template: NativeReviewCardTemplate.Config = NativeReviewCardTemplate.Config(),
        val typography: NativeReviewCardTypography.Config = NativeReviewCardTypography.Config(),
        val styleSource: String = "custom",
        val legacyTextSize: Int = 16,
    ) {
        init {
            require(revision >= 0 && showTypes.all { it in TYPES })
            require(legacyTextSize in 10..40 && styleSource.length <= 256)
        }

        /** 主题组件不携带个人显示、排版和兼容偏好。 */
        fun withStyle(value: NativeReviewCardTemplate.Config, source: String) =
            copy(template = value, styleSource = source)

        /** 完整的有版本快照，同时用于私有草稿恢复。 */
        fun toJson(): String = JsonObject().apply {
            addProperty("v", 1)
            addProperty("revision", revision)
            add("showTypes", JsonArray().apply { TYPES.filter { it in showTypes }.forEach { add(it) } })
            addProperty("convertLegacySvg", convertLegacySvg)
            add("template", com.google.gson.JsonParser.parseString(template.toJson()))
            add("typography", com.google.gson.JsonParser.parseString(typography.toJson()))
            addProperty("styleSource", styleSource)
            addProperty("legacyTextSize", legacyTextSize)
        }.toString()
    }

    sealed interface ApplyResult {
        data class Success(val snapshot: Snapshot) : ApplyResult
        data class Conflict(val current: Snapshot) : ApplyResult
        data class Failure(val message: String) : ApplyResult
    }

    /** 已缓存的完整快照；第一次调用须在 IO 线程进行。 */
    fun current(): Snapshot = store.current()

    /** 编辑页打开时重试此前失败的加载或迁移；不会覆盖损坏的新文件。 */
    fun retryLoad(): Snapshot = store.retryLoad()

    /** 最近一次加载错误；有错误时 UI 应提示回退状态。 */
    fun loadError(): String? = store.loadError

    /** 校验调用者的基础版本；失败时已应用快照和调用者草稿均不改变。 */
    fun apply(expectedRevision: Long, draft: Snapshot): ApplyResult = store.apply(expectedRevision, draft)

    /** 主题导入只替换样式，不读取私有草稿，也不覆盖显示、字号、行距和 SVG 转换偏好。 */
    fun applyStyle(
        expectedRevision: Long,
        template: NativeReviewCardTemplate.Config,
        source: String,
    ): ApplyResult = store.applyStyle(expectedRevision, template, source)

    /** 完整个人备份的专用载荷；不属于 AppConfig，也不包含私有草稿。 */
    const val BACKUP_KEY = "nativeReviewCardSettingsSnapshotV1"

    /** 恢复完整个人偏好，使用本地递增版本使旧编辑草稿保持冲突保护。 */
    fun restoreBackup(raw: String): ApplyResult = store.restoreBackup(raw)

    /** 旧调用口更新也走同一事务，不维护双份偏好。 */
    internal fun updateLegacy(transform: (Snapshot) -> Snapshot) = store.updateLegacy(transform)

    /** 可注入 IO 的事务核，便于验证迁移、并发版本和写盘失败，不依赖 Android 全局状态。 */
    internal class Store(
        private val read: () -> String?,
        private val write: (String) -> Unit,
        private val legacy: () -> Snapshot,
    ) {
        private val lock = Any()
        @Volatile private var cached: Snapshot? = null
        @Volatile var loadError: String? = null
            private set
        private var durable = false

        fun current(): Snapshot = cached ?: synchronized(lock) { cached ?: loadOrFallback() }

        fun retryLoad(): Snapshot = synchronized(lock) {
            if (durable) requireNotNull(cached) else loadOrFallback()
        }

        private fun loadOrFallback(): Snapshot = try {
            val raw = read()
            val value = if (raw != null) {
                requireNotNull(decode(raw)) { "卡片设置文件无效，原文件已保留" }
            } else {
                freeze(legacy().copy(revision = 1)).also { write(it.toJson()) }
            }
            freeze(value).also {
                cached = it
                durable = true
                loadError = null
            }
        } catch (error: Exception) {
            loadError = error.localizedMessage ?: error.javaClass.simpleName
            // 缓存只读回退，但不将它当成已迁移版本；写入会重新尝试加载而不是覆盖原文件。
            cached ?: freeze(runCatching { legacy() }.getOrDefault(Snapshot()).copy(revision = 0))
                .also { cached = it }
        }

        fun apply(expectedRevision: Long, draft: Snapshot): ApplyResult = synchronized(lock) {
            try {
                val before = if (durable) requireNotNull(cached) else loadOrFallback()
                check(durable) { loadError ?: "卡片设置尚未成功加载" }
                if (before.revision != expectedRevision) return@synchronized ApplyResult.Conflict(before)
                check(before.revision < Long.MAX_VALUE) { "卡片设置版本已达上限" }
                val next = freeze(draft.copy(revision = before.revision + 1))
                // 写盘成功后才发布新快照；写盘异常由下方转换为 Failure，缓存仍保留旧值。
                write(next.toJson())
                cached = next
                ApplyResult.Success(next)
            } catch (error: Exception) {
                ApplyResult.Failure(error.localizedMessage ?: error.javaClass.simpleName)
            }
        }

        fun applyStyle(
            expectedRevision: Long,
            template: NativeReviewCardTemplate.Config,
            source: String,
        ): ApplyResult = synchronized(lock) {
            apply(expectedRevision, current().withStyle(template, source))
        }

        fun restoreBackup(raw: String): ApplyResult = synchronized(lock) {
            // 先验证外来载荷；损坏的备份连旧值迁移和写盘也不应触发。
            val restored = decode(raw) ?: return@synchronized ApplyResult.Failure(
                "备份中的卡片设置无效，当前设置已保留"
            )
            apply(current().revision, restored)
        }

        fun updateLegacy(transform: (Snapshot) -> Snapshot) = synchronized(lock) {
            val before = current()
            check(apply(before.revision, transform(before)) is ApplyResult.Success) {
                "Unable to save review card settings"
            }
        }
    }

    private fun settingsFile() = AtomicFile(File(appCtx.filesDir, "native_review_card_settings.json"))

    private fun freeze(value: Snapshot) = value.copy(
        showTypes = Collections.unmodifiableSet(LinkedHashSet(value.showTypes))
    )

    private fun java.io.InputStream.readBytesBounded(limit: Int): ByteArray {
        val buffer = java.io.ByteArrayOutputStream()
        val block = ByteArray(4096)
        while (true) {
            val count = read(block)
            if (count < 0) break
            require(buffer.size() + count <= limit) { "卡片设置文件过大，原文件已保留" }
            buffer.write(block, 0, count)
        }
        return buffer.toByteArray()
    }

    /** 严格拒绝未知、重复字段和错误类型，包含模板及排版的嵌套字段。 */
    fun decode(raw: String): Snapshot? = runCatching {
        require(raw.length <= MAX_JSON_LENGTH)
        val root = JsonReader(StringReader(raw)).use { reader ->
            reader.strictness = Strictness.STRICT
            readJson(reader, 0).also { require(reader.peek() == JsonToken.END_DOCUMENT) }.asJsonObject
        }
        require(root.keySet() == setOf(
            "v", "revision", "showTypes", "convertLegacySvg", "template", "typography",
            "styleSource", "legacyTextSize",
        ))
        require(root["v"].isJsonPrimitive && root["v"].asJsonPrimitive.isNumber && root["v"].asString == "1")
        val shown = root["showTypes"].asJsonArray.map {
            require(it.isJsonPrimitive && it.asJsonPrimitive.isString)
            it.asString
        }
        require(shown.size == shown.toSet().size)
        val convert = root["convertLegacySvg"]
        require(convert.isJsonPrimitive && convert.asJsonPrimitive.isBoolean)
        val source = root["styleSource"]
        require(source.isJsonPrimitive && source.asJsonPrimitive.isString)
        fun long(name: String): Long {
            val value = root[name]
            require(value.isJsonPrimitive && value.asJsonPrimitive.isNumber)
            require(value.asString.matches(Regex("0|[1-9][0-9]{0,18}")))
            return value.asString.toLong()
        }
        Snapshot(
            revision = long("revision"),
            showTypes = shown.toSet(),
            convertLegacySvg = convert.asBoolean,
            template = requireNotNull(NativeReviewCardTemplate.parse(root["template"].toString())),
            typography = requireNotNull(NativeReviewCardTypography.parse(root["typography"].toString())),
            styleSource = source.asString,
            legacyTextSize = long("legacyTextSize").also { require(it in 10L..40L) }.toInt(),
        )
    }.getOrNull()

    private fun readJson(reader: JsonReader, depth: Int): JsonElement {
        require(depth <= 12)
        return when (reader.peek()) {
            JsonToken.BEGIN_OBJECT -> JsonObject().apply {
                reader.beginObject()
                while (reader.hasNext()) {
                    val name = reader.nextName()
                    require(!has(name))
                    add(name, readJson(reader, depth + 1))
                }
                reader.endObject()
            }
            JsonToken.BEGIN_ARRAY -> JsonArray().apply {
                reader.beginArray()
                while (reader.hasNext()) {
                    require(size() < 128)
                    add(readJson(reader, depth + 1))
                }
                reader.endArray()
            }
            JsonToken.STRING -> JsonPrimitive(reader.nextString())
            JsonToken.NUMBER -> JsonPrimitive(BigDecimal(reader.nextString()))
            JsonToken.BOOLEAN -> JsonPrimitive(reader.nextBoolean())
            JsonToken.NULL -> { reader.nextNull(); JsonNull.INSTANCE }
            else -> error("Invalid settings JSON")
        }
    }
}
