package io.legado.app.ui.mcp

/**
 * 复用 WebServiceAuth 的令牌，不在管理页生成第二套凭证。
 * 使用 Map 避免 R8 改写字段名，交给现有 GSON 转义地址与令牌中的特殊字符。
 */
internal fun mcpClientConfig(address: String, token: String): Map<String, Map<String, Map<String, Any>>> = mapOf(
    "mcpServers" to mapOf(
        "legado" to mapOf(
            "url" to address,
            "headers" to mapOf("Authorization" to "Bearer $token"),
        ),
    ),
)
