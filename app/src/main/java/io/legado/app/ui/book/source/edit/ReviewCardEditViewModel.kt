package io.legado.app.ui.book.source.edit

import android.app.Application
import androidx.lifecycle.LiveData
import androidx.lifecycle.MutableLiveData
import io.legado.app.base.BaseViewModel
import io.legado.app.domain.gateway.ReviewCardDraftGateway
import io.legado.app.domain.gateway.ReviewCardDraftStorage
import io.legado.app.domain.gateway.ReviewCardTestChapter
import io.legado.app.domain.model.ReviewCardDraftSession
import io.legado.app.domain.model.ReviewCardResult
import io.legado.app.domain.model.ReviewCardRules
import io.legado.app.domain.model.ReviewCardSavedDraft
import io.legado.app.domain.model.ReviewCardTypeRule
import io.legado.app.help.coroutine.Coroutine
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.util.concurrent.atomic.AtomicLong

/** Source-card draft only; source persistence remains exclusively with the host source editor. */
class ReviewCardEditViewModel(
    application: Application,
    gateway: ReviewCardDraftGateway,
    private val storage: ReviewCardDraftStorage,
    initialRules: ReviewCardRules,
    initialChapter: ReviewCardTestChapter = ReviewCardTestChapter(),
) : BaseViewModel(application) {
    var draft = ReviewCardSavedDraft(rules = initialRules, chapter = initialChapter)
        private set
    val rules get() = draft.rules
    val chapter get() = draft.chapter
    val selectedKind get() = draft.selectedKind
    private val session = ReviewCardDraftSession(gateway)
    private var revision = 0L
    private var testTask: Coroutine<ReviewCardResult?>? = null
    private var saveTask: Coroutine<Unit>? = null
    private val saveVersion = AtomicLong()
    private val storageMutex = Mutex()
    private var closing = false
    private var pendingTestContext: ReviewCardTestChapter? = null
    private val mutableState = MutableLiveData(State())
    val state: LiveData<State> = mutableState

    data class State(
        val ready: Boolean = false,
        val loading: Boolean = false,
        val expired: Boolean = false,
        val result: ReviewCardResult? = null,
        val failed: Boolean = false,
        val restored: Boolean = false,
        val sourceConflict: Boolean = false,
        val storageFailed: Boolean = false,
        val saving: Boolean = false,
        val exit: String? = null,
    )

    init {
        execute(start = CoroutineStart.LAZY) { storageMutex.withLock { storage.restore() } }
            .onSuccess { restored ->
                val explicitContext = pendingTestContext
                pendingTestContext = null
                draft = ReviewCardSavedDraft.recover(draft, restored, explicitContext)
                mutableState.value = State(ready = true, restored = restored != null,
                    expired = restored != null, sourceConflict = draft.sourceChanged)
                if (explicitContext != null) checkpoint(0)
            }.onError {
                pendingTestContext?.let { draft = draft.copy(chapter = it) }
                pendingTestContext = null
                mutableState.value = State(ready = true, storageFailed = true)
            }.start()
    }

    fun update(kind: String, rule: ReviewCardTypeRule) {
        val next = rules.copy(types = rules.types + (kind to rule))
        if (next != rules) change(draft.copy(rules = next))
    }

    fun updateUrl(url: String) {
        if (url != rules.chapterUrl) change(draft.copy(rules = rules.copy(chapterUrl = url)))
    }

    /** Only an explicit new navigation context can replace a recovered manual test fixture. */
    fun replaceTestContext(value: ReviewCardTestChapter) {
        if (closing) return
        if (mutableState.value?.ready != true) pendingTestContext = value
        else change(ReviewCardSavedDraft.recover(draft, null, value))
    }

    fun updateChapter(value: ReviewCardTestChapter) {
        if (value != chapter) change(draft.copy(chapter = value))
    }

    fun selectKind(kind: String) {
        if (kind != selectedKind) change(draft.copy(selectedKind = kind))
    }

    private fun change(value: ReviewCardSavedDraft) {
        if (closing || mutableState.value?.ready != true) return
        draft = value
        invalidate()
        checkpoint()
    }

    fun recordPosition(scrollY: Int, field: String, start: Int, end: Int) {
        draft = draft.copy(scrollY = scrollY.coerceAtLeast(0), focusedField = field,
            selectionStart = start.coerceAtLeast(0), selectionEnd = end.coerceAtLeast(0))
    }

    /** Serialize only in private IO storage, never into savedInstanceState or Intent extras. */
    fun checkpoint(delayMillis: Long = 350) {
        if (closing || mutableState.value?.ready != true) return
        val ticket = saveVersion.incrementAndGet()
        val value = draft
        saveTask?.cancel()
        saveTask = execute(start = CoroutineStart.LAZY) {
            delay(delayMillis)
            storageMutex.withLock {
                if (ticket == saveVersion.get()) storage.save(value)
            }
        }.onSuccess {
            if (ticket == saveVersion.get()) mutableState.value = mutableState.value?.copy(storageFailed = false)
        }.onError {
            if (ticket == saveVersion.get()) mutableState.value = mutableState.value?.copy(storageFailed = true)
        }
        saveTask?.start()
    }

    fun stop() { invalidate() }

    private fun invalidate() {
        revision++
        testTask?.cancel()
        testTask = null
        session.invalidate()
        mutableState.value = mutableState.value?.copy(loading = false, expired = true, result = null, failed = false)
    }

    /** A changed source/account never silently reuses the recovered request context. */
    fun useCurrentSource() {
        if (closing) return
        invalidate()
        execute(start = CoroutineStart.LAZY) { storageMutex.withLock { storage.useCurrentSource() } }
            .onSuccess {
                draft = draft.copy(sourceChanged = false)
                mutableState.value = mutableState.value?.copy(sourceConflict = false)
                checkpoint(0)
            }.onError { mutableState.value = mutableState.value?.copy(storageFailed = true) }.start()
    }

    fun test() {
        if (closing || mutableState.value?.ready != true || draft.sourceChanged) return
        invalidate()
        val ticket = revision
        val ruleSnapshot = rules.copy(types = rules.types.toMap())
        val chapterSnapshot = chapter.copy()
        mutableState.value = mutableState.value?.copy(loading = true, expired = false)
        testTask = execute(start = CoroutineStart.LAZY) { session.test(ruleSnapshot, chapterSnapshot) }
            .onSuccess { result ->
                if (ticket != revision) return@onSuccess
                if (result == null) markContextChanged()
                else mutableState.value = mutableState.value?.copy(loading = false, result = result)
            }.onError { error ->
                // Only the fixed domain reason is inspected; raw script/transport errors stay private.
                if (ticket == revision) {
                    if (error.message == "account_changed") markContextChanged()
                    else mutableState.value = mutableState.value?.copy(loading = false, failed = true)
                }
            }
        testTask?.start()
    }

    /** Revalidate on IO immediately before a retained result can create visible preview content. */
    fun verifyForDisplay(result: ReviewCardResult, onValid: () -> Unit) {
        val ticket = revision
        execute(start = CoroutineStart.LAZY) { session.isCurrent(result) }
            .onSuccess { valid ->
                if (ticket == revision && mutableState.value?.result === result) {
                    if (valid) onValid() else markContextChanged()
                }
            }.onError {
                if (ticket == revision && mutableState.value?.result === result) markContextChanged()
            }.start()
    }

    private fun markContextChanged() {
        invalidate()
        draft = draft.copy(sourceChanged = true)
        mutableState.value = mutableState.value?.copy(sourceConflict = true)
        checkpoint(0)
    }

    /** Global presentation settings must never use the source editor's saving debug shortcut. */
    fun openSettingsAfterCheckpoint(onSuccess: () -> Unit) {
        if (closing || mutableState.value?.ready != true || mutableState.value?.saving == true) return
        invalidate()
        val ticket = revision
        saveVersion.incrementAndGet()
        saveTask?.cancel()
        val value = draft
        mutableState.value = mutableState.value?.copy(saving = true)
        execute(start = CoroutineStart.LAZY) { storageMutex.withLock { storage.save(value) } }
            .onSuccess {
                mutableState.value = mutableState.value?.copy(saving = false)
                if (ticket == revision && !closing) onSuccess()
            }.onError {
                mutableState.value = mutableState.value?.copy(saving = false, storageFailed = true)
            }.start()
    }

    /** Explicit exit waits for durable keep/discard; a late autosave cannot resurrect a cleared draft. */
    fun finish(keepPrivate: Boolean, applyToSource: Boolean = false) {
        if (closing || mutableState.value?.ready != true) return
        closing = true
        invalidate()
        saveVersion.incrementAndGet()
        saveTask?.cancel()
        val value = draft
        mutableState.value = mutableState.value?.copy(saving = true)
        execute(start = CoroutineStart.LAZY) {
            storageMutex.withLock { if (keepPrivate) storage.save(value) else storage.clear() }
        }.onSuccess {
            mutableState.value = mutableState.value?.copy(saving = false,
                exit = if (applyToSource) "apply" else "close")
        }.onError {
            closing = false
            mutableState.value = mutableState.value?.copy(saving = false, storageFailed = true)
        }.start()
    }

    fun consumeExit() {
        mutableState.value = mutableState.value?.copy(exit = null)
    }

    override fun onCleared() {
        testTask?.cancel()
        saveTask?.cancel()
        session.invalidate()
        super.onCleared()
    }
}
