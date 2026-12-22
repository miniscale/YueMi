package io.legado.app.web.mcp

/** 已序列化文本超过 128 Ki 个 UTF-16 单位时，不再重复内嵌结构化结果。 */
internal fun mcpToolEnvelope(result: Map<String, Any?>, text: String): Map<String, Any?> {
    val envelope = linkedMapOf<String, Any?>(
        "content" to listOf(mapOf("type" to "text", "text" to text)),
        "isError" to (result["ok"] != true)
    )
    if (text.length <= 128 * 1024) {
        envelope["structuredContent"] = result
    }
    return envelope
}
