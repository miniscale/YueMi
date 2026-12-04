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

/** 仅管理书源内卡片规则的草稿；书源持久化仍完全由宿主书源编辑页负责。 */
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

    /** 只有显式传入的新导航上下文才能替换恢复出的手动测试数据；普通重建和重新打开不会覆盖它。 */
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

    /**
     * 将调用时的草稿快照写入私有 IO 存储，不放入 savedInstanceState 或 Intent extras。
     * 未就绪或正在退出时忽略调用；新调用取消上次延迟保存，互斥锁内再次核对版本后才写入。
     * 只有当前版本的完成回调能更新保存状态，避免旧请求覆盖新状态。
     *
     * @param delayMillis 自动保存的防抖等待时间；传 0 时不延迟，仍需等待存储互斥锁。
     */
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

    /** 书源或账号发生变化时，绝不静默复用恢复出的请求上下文。 */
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
                // 只检查固定的领域错误标识；原始脚本或传输错误不向界面暴露。
                if (ticket == revision) {
                    if (error.message == "account_changed") markContextChanged()
                    else mutableState.value = mutableState.value?.copy(loading = false, failed = true)
                }
            }
        testTask?.start()
    }

    /** 在保留的测试结果生成可见预览前立即于 IO 线程重新校验，且仅接受当前版本、当前结果。 */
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

    /** 打开全局展示设置前先保存私有草稿，不调用书源编辑页的“保存并调试”快捷流程。 */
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

    /**
     * 显式退出前等待私有草稿的保留或丢弃操作完成，完成后才发出退出状态。
     * 递增保存版本并取消自动保存；退出操作与自动保存共用互斥锁，防止迟到的快照复活已清除草稿。
     * 存储失败会解除退出标记并保留错误状态，允许用户重试；未就绪或已在退出时忽略调用。
     *
     * @param keepPrivate 是否保留私有草稿；为 `false` 时清除私有存储。
     * @param applyToSource 成功后通知宿主合并规则；此方法本身不持久化书源。
     */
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
