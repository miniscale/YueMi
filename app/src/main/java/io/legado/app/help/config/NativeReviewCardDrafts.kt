package io.legado.app.help.config

import android.util.AtomicFile
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import splitties.init.appCtx
import java.io.File

/**
 * 卡片编辑器的私有草稿。它不是已应用配置，也不属于主题包或书源。
 *
 * 每次丢弃递增会话代号，旧页面或排队中的自动保存不能把被丢弃的草稿写回来。
 * [hasDraft] / [discard] 可供主题应用的显式冲突决策使用；加载和保存应在 IO 线程调用。
 */
object NativeReviewCardDrafts {
    /** 保存编辑起点、当前配置及未解析模板文本；切换类型本身不计入脏状态。 */
    data class Draft(
        val base: NativeReviewCardSettings.Snapshot,
        val value: NativeReviewCardSettings.Snapshot = base,
        val templateText: String = value.template.toJson(),
        val selectedType: String = "godReview",
    ) {
        val isDirty: Boolean get() = value != base || templateText != base.template.toJson()
    }

    /** 草稿及其会话代号，保存时用于拒绝已失效页面的写入。 */
    data class Session(val generation: Long, val draft: Draft)

    private val lock = Any()
    private var generation = 0L
    private var loaded = false
    private var cached: Draft? = null
    private val file get() = AtomicFile(File(appCtx.filesDir, "native_review_card_draft.json"))

    /** 判断是否有待处理草稿：已加载时检查脏状态，否则仅检查文件或备份是否存在，不应用配置。 */
    fun hasDraft(): Boolean = synchronized(lock) {
        if (loaded) cached?.isDirty == true else {
            val target = file
            target.baseFile.exists() || File(target.baseFile.path + ".bak").exists()
        }
    }

    /** 仅在用户明确选择丢弃时调用；同步失效旧会话，避免后台保存复活旧草稿。 */
    fun discard() = synchronized(lock) {
        generation++
        cached = null
        loaded = true
        file.delete()
    }

    /** 恢复草稿中的原始模板文本（可为无效 JSON）；草稿容器损坏时抛错，不回退到默认模板。 */
    fun open(base: NativeReviewCardSettings.Snapshot): Session = synchronized(lock) {
        if (!loaded) {
            val target = file
            if (target.baseFile.exists() || File(target.baseFile.path + ".bak").exists()) {
                val raw = target.openRead().use { input ->
                    val bytes = java.io.ByteArrayOutputStream()
                    val buffer = ByteArray(4096)
                    while (true) {
                        val count = input.read(buffer)
                        if (count < 0) break
                        require(bytes.size() + count <= 1_048_576) { "卡片草稿过大，原文件已保留" }
                        bytes.write(buffer, 0, count)
                    }
                    bytes.toString(Charsets.UTF_8.name())
                }
                cached = decode(raw) ?: error("卡片草稿损坏，原文件已保留；可选择放弃草稿后重试")
            }
            loaded = true
        }
        Session(generation, cached ?: Draft(base))
    }

    /** 原子保存且仅接纳当前会话；返回 false 表示会话已因丢弃或成功替换草稿而失效。 */
    fun save(sessionGeneration: Long, draft: Draft): Boolean = synchronized(lock) {
        if (generation != sessionGeneration) return@synchronized false
        if (!draft.isDirty) {
            file.delete()
            cached = null
            loaded = true
            return@synchronized true
        }
        val raw = encode(draft)
        require(raw.length <= 262_144) { "卡片草稿过大" }
        val target = file
        val output = target.startWrite()
        try {
            output.write(raw.toByteArray(Charsets.UTF_8))
            target.finishWrite(output)
        } catch (error: Exception) {
            target.failWrite(output)
            throw error
        }
        cached = draft
        loaded = true
        true
    }

    /** 原子保存已确认的编辑草稿，仅在成功后递增会话代号使旧保存失效；旧会话返回 null。 */
    fun replace(sessionGeneration: Long, draft: Draft): Session? = synchronized(lock) {
        if (!save(sessionGeneration, draft)) return@synchronized null
        generation++
        Session(generation, draft)
    }

    /** 页面返回前台时检查会话是否仍有效；丢弃或成功替换草稿都会使旧会话失效。 */
    fun isActive(sessionGeneration: Long): Boolean = synchronized(lock) {
        generation == sessionGeneration
    }

    /** 序列化版本、配置快照与原始模板文本，保留尚未通过校验的编辑内容。 */
    internal fun encode(draft: Draft): String = JsonObject().apply {
        addProperty("v", 1)
        addProperty("base", draft.base.toJson())
        addProperty("value", draft.value.toJson())
        addProperty("templateText", draft.templateText)
        addProperty("selectedType", draft.selectedType)
    }.toString()

    /** 严格检查字段、版本、快照修订号与大小限制，格式或内容不合法时返回 null。 */
    internal fun decode(raw: String): Draft? = runCatching {
        require(raw.length <= 262_144)
        val json = JsonParser.parseString(raw).asJsonObject
        require(json.keySet() == setOf("v", "base", "value", "templateText", "selectedType"))
        require(json["v"].asString == "1")
        fun text(name: String): String = json[name].let {
            require(it.isJsonPrimitive && it.asJsonPrimitive.isString)
            it.asString
        }
        val base = requireNotNull(NativeReviewCardSettings.decode(text("base")))
        val value = requireNotNull(NativeReviewCardSettings.decode(text("value")))
        require(base.revision == value.revision)
        val template = text("templateText")
        require(template.length <= 65_536)
        val type = text("selectedType")
        require(type in NativeReviewCardSettings.TYPES)
        Draft(base, value, template, type)
    }.getOrNull()
}
