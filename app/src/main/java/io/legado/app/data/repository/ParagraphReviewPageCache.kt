package io.legado.app.data.repository

import io.legado.app.domain.model.ParagraphReviewItem
import io.legado.app.domain.model.ParagraphReviewPage
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import java.util.ArrayDeque

/**
 * Process-local first-page cache. Stores only domain values and digest keys, never sources or scopes.
 * Producers run in their caller's scope; a cancelled producer releases waiters to retry in their own
 * scope. Entries, retained text/object weight and concurrent flight keys all have independent bounds.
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
    // A null outcome means that the producer was cancelled, not that any waiter was cancelled.
    private val flights = HashMap<String, CompletableDeferred<Result<ParagraphReviewPage>?>>()
    private var totalWeight = 0

    init { require(maxEntries > 0 && ttlMillis > 0 && maxWeight > 0) }

    /** Only successful bounded values are retained; errors are shared with current waiters only. */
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
            // Saturated flight tracking must not grow an unbounded map or keep caller closures.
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
