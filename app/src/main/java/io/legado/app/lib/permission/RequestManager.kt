package io.legado.app.lib.permission

import android.os.Handler
import android.os.Looper

/** 权限交互可以无限等待用户，不以墙钟超时替换活跃请求。所有状态在主线程串行变更。 */
internal object RequestManager {
    private val queue = PermissionRequestQueue<Request>()
    private val handler = Handler(Looper.getMainLooper())

    fun pushRequest(request: Request?) {
        request ?: return
        handler.post {
            if (request.isCompleted) return@post
            val idle = queue.first() == null
            queue.add(request.id, request)
            if (idle) startNext()
        }
    }

    fun current(id: String): Request? = queue.current(id)

    fun complete(id: String, callback: () -> Unit) {
        val completed = queue.finish(id) ?: return
        try {
            callback()
        } catch (error: Exception) {
            io.legado.app.constant.AppLog.put("权限请求回调失败", error)
        } finally {
            completed.clear()
            handler.post { startNext() }
        }
    }

    private fun startNext() {
        queue.first()?.let { request ->
            try {
                request.start()
            } catch (e: Exception) {
                request.onError(e)
            }
        }
    }
}
