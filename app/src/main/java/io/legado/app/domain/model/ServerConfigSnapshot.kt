package io.legado.app.domain.model

/** 服务器编辑状态，与 Room Entity 及其枚举解耦。 */
data class ServerConfigSnapshot(
    val id: Long = System.currentTimeMillis(),
    val name: String = "",
    val type: ServerConfigType = ServerConfigType.WEBDAV,
    val config: String? = null,
    val sortNumber: Int = 0
)

enum class ServerConfigType {
    WEBDAV
}
