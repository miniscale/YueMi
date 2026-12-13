package io.legado.app.ui.book.manga

import io.legado.app.utils.printOnDebug
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers.IO
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlin.coroutines.CoroutineContext

/**
 * 阅读页生命周期内的有界图片预取队列。
 * 滚动只补充队列，不取消在途请求；固定两个工作协程并行下载，去重覆盖排队、在途和近期成功资源。
 * 调用方在主线程提交和清理，下载函数负责使用本书快照及共享书籍缓存。
 */
internal class MangaImagePrefetcher(
    private val scope: CoroutineScope,
    private val context: CoroutineContext = IO,
    private val download: suspend (String) -> Unit,
) {
    private val pending = HashSet<String>()
    private val completed = LinkedHashMap<String, Unit>(MAX_COMPLETED, 0.75f, true)
    private val lock = Any()
    private var queue = Channel<String>(MAX_PENDING)
    private val workers = ArrayList<Job>()

    fun prefetch(urls: List<String>) {
        if (urls.isEmpty() || !scope.isActive) return
        if (workers.isEmpty()) {
            val activeQueue = queue
            repeat(2) {
                workers += scope.launch(context) {
                    for (url in activeQueue) {
                        var success = false
                        try {
                            download(url)
                            success = true
                        } catch (e: CancellationException) {
                            throw e
                        } catch (e: Exception) {
                            e.printOnDebug()
                        } finally {
                            synchronized(lock) {
                                if (queue === activeQueue) {
                                    pending.remove(url)
                                    if (success) {
                                        completed[url] = Unit
                                        if (completed.size > MAX_COMPLETED) {
                                            completed.remove(completed.keys.first())
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
        synchronized(lock) {
            // 候选数也有上限，重复 URL 或已完成项不能触发整章扫描。
            for (index in 0 until minOf(urls.size, MAX_PENDING)) {
                if (pending.size >= MAX_PENDING) break
                val url = urls[index]
                if (url.isBlank() || completed[url] != null) continue
                if (pending.add(url) && queue.trySend(url).isFailure) pending.remove(url)
            }
        }
    }

    fun clear() {
        workers.forEach { it.cancel() }
        workers.clear()
        synchronized(lock) {
            queue.cancel()
            queue = Channel(MAX_PENDING)
            pending.clear()
            completed.clear()
        }
    }

    private companion object {
        const val MAX_PENDING = 24
        const val MAX_COMPLETED = 256
    }
}
