package io.legado.app.ui.book.import.remote

import io.legado.app.data.entities.Server
import io.legado.app.domain.model.ServerConfigSnapshot
import io.legado.app.domain.model.ServerConfigType

/** 旧对话框继续使用 Entity，在界面边界转换，不向 Gateway 泄漏。 */
internal var ServerConfigViewModel.mServer: Server?
    get() = server?.let {
        Server(it.id, it.name, when (it.type) { ServerConfigType.WEBDAV -> Server.TYPE.WEBDAV },
            it.config, it.sortNumber)
    }
    set(value) { server = value?.toSnapshot() }

internal fun ServerConfigViewModel.save(server: Server, onSuccess: () -> Unit) {
    save(server.toSnapshot(), onSuccess)
}

private fun Server.toSnapshot() = ServerConfigSnapshot(
    id, name, when (type) { Server.TYPE.WEBDAV -> ServerConfigType.WEBDAV }, config, sortNumber
)
