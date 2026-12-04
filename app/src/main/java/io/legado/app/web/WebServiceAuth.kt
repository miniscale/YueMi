package io.legado.app.web

import java.security.MessageDigest
import java.security.SecureRandom

/** 超文本传输协议（HTTP）与 WebSocket 协议共用的令牌校验策略；为兼容旧客户端，保留现有令牌传递方式。 */
object WebServiceAuth {
    const val EXPLICITLY_DISABLED_KEY = "webServiceAuthExplicitlyDisabled"

    /**
     * 旧版偏好设置初始化可能写入 false；仅凭该值不能认定用户明确关闭了验证。
     * 只有保存值为 false 且存在明确关闭标记时，才禁用验证。
     */
    fun isEnabled(storedEnabled: Boolean?, explicitlyDisabled: Boolean): Boolean =
        storedEnabled != false || !explicitlyDisabled

    /** 生成包含 256 位随机数据的十六进制令牌，不依赖设备标识符。 */
    fun newToken(): String {
        val bytes = ByteArray(32)
        SecureRandom().nextBytes(bytes)
        val hex = "0123456789abcdef"
        return buildString(64) {
            bytes.forEach { byte ->
                val value = byte.toInt() and 0xff
                append(hex[value ushr 4])
                append(hex[value and 0xf])
            }
        }
    }

    /**
     * 启用验证时，依次从查询参数 `token`、`Authorization` 请求头中的 Bearer 令牌、`token` 请求头取值。
     *
     * 仅当前一来源的取值为 null 时才尝试后一来源；空字符串或不匹配 Bearer 格式的请求头不会触发回退。
     * 保留查询参数传递方式以兼容 WebSocket 和图片客户端。关闭验证时直接放行；启用时双方令牌均不得为空白。
     */
    fun isAuthorized(
        enabled: Boolean,
        expectedToken: String,
        parameters: Map<String, List<String>>,
        headers: Map<String, String>
    ): Boolean {
        if (!enabled) return true
        val token = parameters["token"]?.firstOrNull()
            ?: headers["authorization"]?.let {
                if (it.startsWith("Bearer ", ignoreCase = true)) it.substring(7) else ""
            }
            ?: headers["token"]
        return !token.isNullOrBlank() && expectedToken.isNotBlank() &&
            MessageDigest.isEqual(token.toByteArray(Charsets.UTF_8), expectedToken.toByteArray(Charsets.UTF_8))
    }
}
