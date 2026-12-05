package io.legado.app.domain.gateway

import io.legado.app.domain.model.ServerConfigSnapshot

/** 服务器编辑契约；替换失败必须保留旧配置。 */
interface ServerConfigGateway {
    suspend fun load(id: Long): ServerConfigSnapshot?
    suspend fun save(previousId: Long?, replacement: ServerConfigSnapshot): ServerConfigSnapshot
}
