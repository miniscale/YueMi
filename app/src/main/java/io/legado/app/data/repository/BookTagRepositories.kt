package io.legado.app.data.repository

import android.content.Context
import io.legado.app.data.appDb
import io.legado.app.domain.gateway.BookTagGateway

/** 组装共享标签入口；UI 与 MCP 的实例共享仓库内部串行锁。 */
object BookTagRepositories {
    @Volatile private var instance: BookTagGateway? = null

    fun get(context: Context): BookTagGateway = instance ?: synchronized(this) {
        instance ?: create(context).also { instance = it }
    }

    private fun create(context: Context): BookTagGateway = BookTagRepository(
        appDb.bookDao, appDb.bookGroupDao, AndroidBookTagConfig(context.applicationContext),
    )
}
