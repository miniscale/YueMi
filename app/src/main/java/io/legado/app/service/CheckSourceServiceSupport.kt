package io.legado.app.service

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import java.net.URI

/**
 * 校源服务的暂停门：暂停只阻止新任务取得书源，在途任务继续完成。
 */
internal class CheckSourcePauseGate {
    private val paused = MutableStateFlow(false)

    fun pause() {
        paused.value = true
    }

    fun resume() {
        paused.value = false
    }

    suspend fun awaitIfPaused() {
        if (paused.value) paused.first { !it }
    }
}

/**
 * 解析书源 URL 的连接端口。显式端口优先，否则按协议使用标准端口。
 */
internal fun resolveCheckSourcePort(uri: URI): Int {
    val scheme = uri.scheme?.lowercase()?.takeIf { it.isNotBlank() }
        ?: throw IllegalArgumentException("书源地址缺少协议")
    return when (scheme) {
        "https" -> uri.port.takeIf { it > 0 } ?: 443
        "http" -> uri.port.takeIf { it > 0 } ?: 80
        else -> throw IllegalArgumentException("不支持的书源协议: $scheme")
    }
}
