package io.legado.app.data.repository

import com.google.gson.Gson
import io.legado.app.domain.model.ReviewCardRules
import io.legado.app.domain.model.ReviewCardSavedDraft

/**
 * 按书源键隔离并限制大小的草稿恢复封装；注入的 IO 适配器必须使用应用私有免备份存储。
 * 保存的是书源 JSON 快照与编辑状态，不会更新书源数据库；恢复时不执行规则或发起请求。
 * 同一实例的读、写、清理由同步锁串行化，实际文件原子性由 IO 适配器负责。
 */
class ReviewCardDraftStore(
    private val sourceKey: String,
    private val read: () -> String?,
    private val write: (String) -> Unit,
    private val delete: () -> Unit,
) {
    /** 恢复所需的原始书源快照、草稿状态及鉴权摘要；旧格式缺少摘要时按空值处理。 */
    data class Saved(val source: String, val draft: ReviewCardSavedDraft, val authFingerprint: String = "")
    private data class Envelope(val v: Int, val key: String, val saved: Saved)
    private val gson = Gson()

    /** 文件缺失、读取失败、格式／版本／归属不符或字段校验失败时返回 null，不暴露可能含敏感信息的原文。 */
    @Synchronized
    fun restore(): Saved? = runCatching {
        val raw = read() ?: return null
        require(raw.length <= MAX_BYTES && raw.toByteArray(Charsets.UTF_8).size <= MAX_BYTES)
        val value = gson.fromJson(raw, Envelope::class.java)
        require(value.v == 1 && value.key == sourceKey && value.saved.source.isNotBlank())
        val draft = value.saved.draft
        require(draft.selectedKind in ReviewCardRules.kinds)
        require(draft.scrollY >= 0 && draft.selectionStart >= 0 && draft.selectionEnd >= 0)
        value.saved.copy(authFingerprint = value.saved.authFingerprint.orEmpty())
    }.getOrNull()

    /**
     * 写入版本化恢复封装；鉴权摘要只能为空或 64 位小写十六进制，最终 JSON 的 UTF-8 大小不得超过 8 MiB。
     * 校验失败或底层写入失败向调用方抛出异常，不在此静默吞掉保存失败。
     */
    @Synchronized
    fun save(source: String, draft: ReviewCardSavedDraft, authFingerprint: String = "") {
        require(source.length <= MAX_BYTES && draft.chapter.body.length <= RuleReviewCardRepository.MAX_RESPONSE_BYTES)
        require(authFingerprint.isEmpty() || authFingerprint.matches(Regex("[0-9a-f]{64}")))
        val raw = gson.toJson(Envelope(1, sourceKey, Saved(source, draft, authFingerprint)))
        require(raw.toByteArray(Charsets.UTF_8).size <= MAX_BYTES) { "draft_limit" }
        write(raw)
    }

    /** 调用存储适配器删除恢复数据，不在此处理适配器抛出的异常。 */
    @Synchronized
    fun clear() = delete()

    companion object { const val MAX_BYTES = 8 * 1024 * 1024 }
}
