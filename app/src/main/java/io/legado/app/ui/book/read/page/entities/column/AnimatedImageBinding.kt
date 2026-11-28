package io.legado.app.ui.book.read.page.entities.column

import androidx.annotation.MainThread
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import java.lang.ref.WeakReference

/**
 * 管理图片列当前可见宿主的一次加载及资源所有权，所有入口和 scope 均在主线程执行。
 *
 * 只有当前绑定代次能接收加载结果；离屏先停止绘制再释放请求。取消后仍返回的资源也必须释放，
 * 不能重新绑定旧宿主。资源释放交给加载方，避免直接回收仍由图片缓存管理的对象。
 */
internal class AnimatedImageBinding<Host : Any, Resource : Any>(
    private val onAttach: (Host, Resource) -> Unit,
    private val onDetach: (Resource) -> Unit,
    private val onRelease: (Resource) -> Unit,
    private val onReady: (Host) -> Unit,
) {
    private var hostRef: WeakReference<Host>? = null
    private var generation = 0L
    private var loadingJob: Job? = null
    var resource: Resource? = null
        private set

    /** 重复绘制复用当前请求；更换宿主时转交已加载资源，不重复解码。 */
    @MainThread
    fun attach(host: Host, scope: CoroutineScope, load: suspend () -> Resource?) {
        if (hostRef?.get() !== host) {
            generation++
            loadingJob?.cancel()
            loadingJob = null
            hostRef = WeakReference(host)
            resource?.let {
                onDetach(it)
                onAttach(host, it)
                onReady(host)
                return
            }
        } else if (resource != null || loadingJob?.isActive == true) {
            return
        }
        val requestedGeneration = ++generation
        // 先保存再启动，兼容 Main.immediate 上不挂起就完成的缓存命中。
        val request = scope.launch(start = CoroutineStart.LAZY) {
            var pending: Resource? = null
            try {
                pending = load()
                ensureActive()
                val currentHost = hostRef?.get()
                if (generation != requestedGeneration || currentHost == null) return@launch
                val loaded = pending ?: return@launch
                resource = loaded
                pending = null
                try {
                    onAttach(currentHost, loaded)
                    onReady(currentHost)
                } catch (e: Exception) {
                    releaseResource()
                    throw e
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                // 解码失败沿用静态占位图，下一次可见绘制允许重试。
            } finally {
                pending?.let(onRelease)
                if (generation == requestedGeneration) {
                    loadingJob = null
                }
            }
        }
        loadingJob = request
        request.start()
    }

    /** 旧宿主的迟到 detach 不能停止已经转交给另一宿主的动画。 */
    @MainThread
    fun detach(host: Host) {
        if (hostRef?.get() !== host) return
        generation++
        hostRef?.clear()
        hostRef = null
        loadingJob?.cancel()
        loadingJob = null
        releaseResource()
    }

    private fun releaseResource() {
        val released = resource ?: return
        resource = null
        try {
            onDetach(released)
        } finally {
            onRelease(released)
        }
    }
}
