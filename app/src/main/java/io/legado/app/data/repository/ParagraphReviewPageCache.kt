package io.legado.app.data.repository

import io.legado.app.domain.model.ParagraphReviewItem
import io.legado.app.domain.model.ParagraphReviewPage
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import java.util.ArrayDeque

/**
 * 进程内的段评首页缓存，只持有领域值和摘要键，不持有书源、调用方闭包或协程作用域。
 * 同键加载合并等待，生产者仍属于发起调用的作用域；生产者取消后，等待者在自己的作用域重试。
 * 缓存条数、估算权重与正在加载的键数分别限量；过期时间从写入起算，命中仅更新淘汰顺序。
 *
 * @param maxEntries 缓存条目与并发加载登记各自的数量上限，必须为正数。
 * @param ttlMillis 条目的存活毫秒数，必须为正数。
 * @param maxWeight 文本长度与对象固定开销组成的估算权重上限，不是精确堆内存字节数。
 * @param clock 用于过期判断的毫秒时钟，默认使用单调时间。
 */
class ParagraphReviewPageCache(
    private val maxEntries: Int = 32,
    private val ttlMillis: Long = 30_000,
    private val maxWeight: Int = 1_000_000,
    private val clock: () -> Long = { System.nanoTime() / 1_000_000 },
) {
    private data class Entry(val page: ParagraphReviewPage, val created: Long, val weight: Int)
    private val lock = Any()
    private val entries = LinkedHashMap<String, Entry>(16, 0.75f, true)
    // null 只表示生产者已取消；等待者自身是否取消仍由各自协程决定。
    private val flights = HashMap<String, CompletableDeferred<Result<ParagraphReviewPage>?>>()
    private var totalWeight = 0

    init { require(maxEntries > 0 && ttlMillis > 0 && maxWeight > 0) }

    /**
     * 命中缓存则直接返回，否则合并同键加载；只有成功且符合权重／节点数限制的值会留存。
     * 普通失败只共享给本轮等待者，生产者取消则唤醒等待者重新竞争加载。
     * [key] 必须由调用方包含账号、书源等隔离信息；缓存本身不验证身份。
     */
    internal suspend fun getOrLoad(key: String, load: suspend () -> ParagraphReviewPage): ParagraphReviewPage {
        while (true) {
            currentCoroutineContext().ensureActive()
            var producer = false
            val flight = synchronized(lock) {
                prune()
                entries[key]?.let { return it.page }
                flights[key] ?: if (flights.size < maxEntries) {
                    producer = true
                    CompletableDeferred<Result<ParagraphReviewPage>?>().also { flights[key] = it }
                } else null
            }
            // 登记已满时由调用方直接加载，不扩张共享表，也不排队保留调用方闭包。
            if (flight == null) return load()
            if (!producer) {
                val result = flight.await() ?: continue
                return result.getOrThrow()
            }
            try {
                val value = load()
                currentCoroutineContext().ensureActive()
                val weight = weightOf(value)
                synchronized(lock) {
                    prune()
                    if (weight != null) {
                        while (entries.size >= maxEntries || totalWeight + weight > maxWeight) {
                            val oldest = entries.entries.iterator()
                            totalWeight -= oldest.next().value.weight
                            oldest.remove()
                        }
                        entries[key] = Entry(value, clock(), weight)
                        totalWeight += weight
                    }
                    flights.remove(key)
                    flight.complete(Result.success(value))
                }
                return value
            } catch (cancelled: CancellationException) {
                synchronized(lock) {
                    flights.remove(key)
                    flight.complete(null)
                }
                throw cancelled
            } catch (error: Throwable) {
                synchronized(lock) {
                    flights.remove(key)
                    flight.complete(Result.failure(error))
                }
                throw error
            }
        }
    }

    // 仅在持锁时调用，同时扣减被移除条目的权重。
    private fun prune() {
        val now = clock()
        val iterator = entries.entries.iterator()
        while (iterator.hasNext()) {
            val entry = iterator.next().value
            if (now - entry.created >= ttlMillis) {
                totalWeight -= entry.weight
                iterator.remove()
            }
        }
    }

    /** 迭代遍历回复树估算权重；超过 1000 个节点或容量时不缓存，但仍允许本轮返回该结果。 */
    private fun weightOf(page: ParagraphReviewPage): Int? {
        var weight = 128L + page.pageKey.length + page.quote.length
        val pending = ArrayDeque<ParagraphReviewItem>()
        pending.addAll(page.items)
        var count = 0
        while (pending.isNotEmpty()) {
            if (++count > 1_000 || weight > maxWeight) return null
            val item = pending.removeFirst()
            weight += 256L + listOf(
                item.id, item.userId, item.userName, item.avatar, item.content, item.imageUrl,
                item.audioUrl, item.createdAt, item.location, item.avatarFrame, item.authorName,
                item.replyToName, item.replyToId,
            ).sumOf { it?.length?.toLong() ?: 0L }
            weight += item.badges.sumOf { 32L + it.length }
            weight += item.badgeDetails.sumOf {
                64L + it.name.length + (it.imageUrl?.length ?: 0) + it.description.length
            }
            pending.addAll(item.replies)
        }
        return weight.takeIf { it <= maxWeight }?.toInt()
    }

    internal companion object {
        val Shared = ParagraphReviewPageCache()
    }
}
