package io.legado.app.data.repository

import io.legado.app.data.appDb
import io.legado.app.data.dao.ServerDao
import io.legado.app.data.entities.Server
import io.legado.app.domain.gateway.ServerConfigGateway
import io.legado.app.domain.model.ServerConfigSnapshot
import io.legado.app.domain.model.ServerConfigType
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** 服务器编辑的数据边界；同表替换事务由 DAO 提供。 */
class ServerConfigRepository(private val serverDao: ServerDao) : ServerConfigGateway {
    companion object {
        fun createDefault(): ServerConfigGateway = ServerConfigRepository(appDb.serverDao)
    }

    override suspend fun load(id: Long): ServerConfigSnapshot? = withContext(Dispatchers.IO) {
        serverDao.get(id)?.toSnapshot()
    }

    override suspend fun save(
        previousId: Long?,
        replacement: ServerConfigSnapshot
    ): ServerConfigSnapshot = withContext(Dispatchers.IO) {
        serverDao.replace(previousId, replacement.toEntity())
        replacement.copy()
    }

    private fun Server.toSnapshot() = ServerConfigSnapshot(
        id, name,
        when (type) { Server.TYPE.WEBDAV -> ServerConfigType.WEBDAV },
        config, sortNumber
    )

    private fun ServerConfigSnapshot.toEntity() = Server(
        id, name,
        when (type) { ServerConfigType.WEBDAV -> Server.TYPE.WEBDAV },
        config, sortNumber
    )
}
