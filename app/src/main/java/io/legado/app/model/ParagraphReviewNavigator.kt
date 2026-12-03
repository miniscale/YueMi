package io.legado.app.model

import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.launch
import io.legado.app.constant.AppLog
import io.legado.app.data.appDb
import io.legado.app.data.repository.ParagraphReviewReaderContext
import io.legado.app.data.repository.ParagraphReviewRepository
import io.legado.app.domain.gateway.ParagraphReviewGateway
import io.legado.app.domain.model.ParagraphReviewLocator
import io.legado.app.ui.book.read.paragraphReview.ParagraphReviewDialogFragment
import java.lang.ref.WeakReference
import java.util.UUID
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Only the reader owns legacy UI operations. The navigator retains this bridge weakly. */
interface ParagraphReviewLegacyHost {
    fun isParagraphReviewContextActive(locator: ParagraphReviewLocator): Boolean
    fun openLegacyParagraphReview(locator: ParagraphReviewLocator): Boolean
}

/** Opt-in navigation with a bounded process-local token cache and no script-bearing Intent extras. */
object ParagraphReviewNavigator {
    const val EXTRA_TOKEN = "paragraphReviewToken"
    private val cache = ParagraphReviewTokenCache<ParagraphReviewDestination>()
    private val clickPattern = Regex("""\s*showBrowser\s*\(\s*(-10|-1|[0-9]{1,24})\s*\)\s*;?\s*""")

    /** Accept only the original, fixed showBrowser(ID) action matching the opt-in metadata. */
    fun matchingClick(src: String, click: String? = null): String? {
        val paragraphId = ParagraphReviewProtocol.parseMarker(src) ?: return null
        val action = click?.takeIf { it.isNotBlank() }
            ?: ParagraphReviewProtocol.markerClick(src) ?: return null
        return action.takeIf { clickPattern.matchEntire(it)?.groupValues?.get(1) == paragraphId }
    }

    /** Preserve only protocol identity when dp/SVG is rendered as a software bubble. */
    fun preserveMarker(src: String, bubbleUrl: String): String {
        val paragraphId = ParagraphReviewProtocol.parseMarker(src) ?: return bubbleUrl
        val click = matchingClick(src) ?: return bubbleUrl
        // Preserve only a validated fixed action, never arbitrary option scripts.
        val options = com.google.gson.JsonObject().apply {
            addProperty("nativeReview", ParagraphReviewProtocol.MARKER)
            addProperty("paragraphId", paragraphId)
            addProperty("pclick", click)
            addProperty("click", click)
        }
        // The separator keeps the JSON suffix out of the renderer's final query value.
        return "$bubbleUrl&,$options"
    }

    /** Capture reader entities at the navigation boundary; UI and ViewModel only receive a gateway. */
    fun openFromReader(
        activity: AppCompatActivity,
        locator: ParagraphReviewLocator,
        host: ParagraphReviewLegacyHost,
    ): Boolean {
        val source = ReadBook.bookSource ?: return false
        val book = ReadBook.book ?: return false
        val chapter = ReadBook.curTextChapter?.chapter ?: return false
        if (matchingClick(locator.legacySrc, locator.legacyClick) == null ||
            ParagraphReviewProtocol.parseMarker(locator.legacySrc) != locator.paragraphId ||
            !host.isParagraphReviewContextActive(locator)
        ) return false
        val readerContext = ParagraphReviewReaderContext(source, book, chapter)
        activity.lifecycleScope.launch {
            ParagraphReviewCapability.route(
                paragraphId = locator.paragraphId,
                evaluate = { readerContext.evaluateNativeCapability(locator.paragraphId) },
                isActive = {
                    !activity.isFinishing && !activity.isDestroyed &&
                        host.isParagraphReviewContextActive(locator)
                },
                openNative = { context -> open(activity, locator.copy(context = context), host, readerContext) },
                openLegacy = { host.openLegacyParagraphReview(locator) },
            )
        }
        return true
    }

    /** Opens only after the shared capability gate; the Fragment owns first-page data loading. */
    private fun open(
        activity: AppCompatActivity,
        locator: ParagraphReviewLocator,
        host: ParagraphReviewLegacyHost,
        initialContext: ParagraphReviewReaderContext? = null,
    ): Boolean {
        if (locator.context?.paragraphId != locator.paragraphId ||
            matchingClick(locator.legacySrc, locator.legacyClick) == null ||
            ParagraphReviewProtocol.parseMarker(locator.legacySrc) != locator.paragraphId
        ) return false
        if (activity.isFinishing || activity.isDestroyed || !host.isParagraphReviewContextActive(locator)) return false
        val fragmentManager = activity.supportFragmentManager
        if (fragmentManager.isStateSaved) return false
        if (fragmentManager.findFragmentByTag(ParagraphReviewDialogFragment.TAG) != null) return true
        var token: String? = null
        return try {
            // Preflight approves this UI launch only. Resolve again under the repository's account
            // identity so a login/settings change between the gate and first request cannot reuse it.
            val createdToken = cache.put(ParagraphReviewDestination(locator.copy(context = null), host, initialContext))
            token = createdToken
            ParagraphReviewDialogFragment.newInstance(createdToken)
                .showNow(fragmentManager, ParagraphReviewDialogFragment.TAG)
            true
        } catch (error: Exception) {
            token?.let { cache.release(it) }
            AppLog.put("AppTag.ParagraphReview: ${locator.diagnosticContext("launch")}", error)
            false
        }
    }

    fun repository(
        locator: ParagraphReviewLocator,
        initialContext: ParagraphReviewReaderContext? = null,
        isInitialContextActive: suspend () -> Boolean = { true },
    ): ParagraphReviewGateway = ParagraphReviewRepository(
        appDb.bookDao,
        appDb.bookChapterDao,
        appDb.bookSourceDao,
        locator,
        initialContext = initialContext,
        isInitialContextActive = isInitialContextActive,
    )

    fun retain(token: String): ParagraphReviewLocator? = cache.retain(token)?.locator

    /** The VM owns page loading after the reader's capability preflight has succeeded. */
    fun gateway(token: String): ParagraphReviewGateway? =
        cache.peek(token)?.let { destination ->
            repository(destination.locator, destination.takeInitialContext()) {
                withContext(Dispatchers.Main.immediate) {
                    destination.isActive()
                }
            }
        }

    /** Rebind after reader recreation, once its current book/chapter is restored; ownership is unchanged. */
    fun rebind(token: String, host: ParagraphReviewLegacyHost): Boolean =
        cache.peek(token)?.rebind(host) == true

    fun openLegacy(token: String): Boolean = cache.peek(token)?.openLegacy() == true

    fun release(token: String, keepForRecreation: Boolean = false) = cache.release(token, keepForRecreation)
}

/** A retained token follows its recreated reader without keeping either Activity alive. */
internal class ParagraphReviewDestination(
    val locator: ParagraphReviewLocator,
    host: ParagraphReviewLegacyHost,
    initialContext: ParagraphReviewReaderContext? = null,
) {
    private var host = WeakReference(host)
    private val initialContext = java.util.concurrent.atomic.AtomicReference(initialContext)

    fun takeInitialContext(): ParagraphReviewReaderContext? = initialContext.getAndSet(null)

    fun isActive(): Boolean = host.get()?.isParagraphReviewContextActive(locator) == true

    fun rebind(candidate: ParagraphReviewLegacyHost): Boolean {
        if (!candidate.isParagraphReviewContextActive(locator)) return false
        host = WeakReference(candidate)
        return true
    }

    fun openLegacy(): Boolean {
        val current = host.get() ?: return false
        if (!current.isParagraphReviewContextActive(locator)) return false
        return current.openLegacyParagraphReview(locator)
    }
}

/** Ref-counted opaque tokens: active screens survive TTL, pending/recreation entries expire. */
internal class ParagraphReviewTokenCache<T>(
    private val maxEntries: Int = 8,
    private val ttlMillis: Long = 10 * 60 * 1000L,
    private val now: () -> Long = { System.nanoTime() / 1_000_000 },
) {
    private data class Entry<T>(val value: T, var expires: Long, var owners: Int = 0)
    private val entries = linkedMapOf<String, Entry<T>>()

    init { require(maxEntries > 0 && ttlMillis > 0) }

    @Synchronized fun put(value: T): String {
        prune()
        if (entries.size >= maxEntries) {
            val victim = entries.entries.firstOrNull { it.value.owners == 0 }?.key
                ?: error("Paragraph review navigation capacity reached")
            entries.remove(victim)
        }
        return UUID.randomUUID().toString().also { entries[it] = Entry(value, now() + ttlMillis) }
    }

    @Synchronized fun retain(token: String): T? {
        prune()
        return entries[token]?.also { it.owners++ }?.value
    }

    @Synchronized fun peek(token: String): T? { prune(); return entries[token]?.value }

    @Synchronized fun release(token: String, keepForRecreation: Boolean = false) {
        val entry = entries[token] ?: return
        entry.owners = (entry.owners - 1).coerceAtLeast(0)
        if (entry.owners == 0) {
            if (keepForRecreation) entry.expires = now() + ttlMillis else entries.remove(token)
        }
        prune()
    }

    @Synchronized fun size(): Int { prune(); return entries.size }

    private fun prune() { entries.entries.removeAll { it.value.owners == 0 && it.value.expires <= now() } }
}
