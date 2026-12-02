package io.legado.app.data.repository.debug

import io.legado.app.model.debug.RssExecutionRecord
import io.legado.app.model.debug.RssExecutionStatus
import io.legado.app.model.debug.RssExecutionStep
import io.legado.app.model.debug.RssRuleExecutionRecord
import io.legado.app.model.debug.RuleExecutionTree
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import java.util.ArrayDeque
import java.util.UUID
import java.util.concurrent.atomic.AtomicBoolean

/**
 * 订阅源执行记录器
 *
 * 记录订阅源执行过程中每一步的状态（成功/失败/跳过），
 * 用于在调试日志面板的"执行情况"区域展示。
 *
 * 每次请求持有独立 Session，记录由本单例聚合，避免并发请求覆盖源信息。
 */
object RssExecutionRecorder {

    private const val MAX_RECORDS = 500
    private const val MAX_RULE_RECORDS = 200

    private val records = ArrayDeque<RssExecutionRecord>()
    private val ruleRecords = ArrayDeque<RssRuleExecutionRecord>()

    private val _recordsFlow = MutableSharedFlow<Unit>(
        replay = 1,
        extraBufferCapacity = 1,
        onBufferOverflow = BufferOverflow.DROP_OLDEST
    )
    val recordsFlow: SharedFlow<Unit> = _recordsFlow.asSharedFlow()

    private val _ruleRecordsFlow = MutableSharedFlow<Unit>(
        replay = 1,
        extraBufferCapacity = 1,
        onBufferOverflow = BufferOverflow.DROP_OLDEST
    )
    /**
     * 规则执行记录的响应式流
     * 用于 UI 层实时订阅最新记录
     */
    val ruleRecordsFlow: SharedFlow<Unit> = _ruleRecordsFlow.asSharedFlow()

    val isEnabled: Boolean get() = io.legado.app.help.config.AppConfig.debugLogFloatingBall

    private var generation: Long = 0L

    /**
     * 开始一个独立执行会话；调用方须将返回值传至解析链，并在 finally 中结束会话。
     */
    fun startSession(sourceUrl: String, sourceName: String): Session = Session(sourceUrl, sourceName)

    /**
     * 记录一个步骤的执行结果
     */
    fun record(record: RssExecutionRecord, expectedGeneration: Long? = null) {
        if (!isEnabled) return
        synchronized(records) {
            if (expectedGeneration != null && expectedGeneration != generation) return
            records.addFirst(record)
            while (records.size > MAX_RECORDS) {
                records.removeLast()
            }
            emitUpdateLocked()
        }
    }

    /**
     * 获取当前所有记录
     */
    fun getCurrentRecords(): List<RssExecutionRecord> {
        synchronized(records) {
            return records.toList()
        }
    }

    /**
     * 清空记录
     */
    fun clear() {
        synchronized(records) {
            synchronized(ruleRecords) {
                generation++
                records.clear()
                ruleRecords.clear()
                emitUpdateLocked()
                emitRuleRecordsUpdateLocked()
            }
        }
    }

    /**
     * 记录规则执行
     *
     * @param record 规则执行记录，包含执行树、输入输出等信息
     */
    fun recordRuleExecution(record: RssRuleExecutionRecord, expectedGeneration: Long? = null) {
        if (!isEnabled) return
        synchronized(records) {
            if (expectedGeneration != null && expectedGeneration != generation) return
            synchronized(ruleRecords) {
                ruleRecords.addFirst(record)
                while (ruleRecords.size > MAX_RULE_RECORDS) {
                    ruleRecords.removeLast()
                }
                emitRuleRecordsUpdateLocked()
            }
        }
    }

    /**
     * 获取当前所有规则执行记录
     */
    fun getCurrentRuleRecords(): List<RssRuleExecutionRecord> {
        synchronized(ruleRecords) {
            return ruleRecords.toList()
        }
    }

    /**
     * 一次请求的执行上下文，元数据不依赖线程，也不会被其他请求覆盖。
     *
     * 同一实例应贯穿配置检查、网络请求和规则解析；结束操作幂等。
     */
    class Session internal constructor(
        private val sourceUrl: String,
        private val sourceName: String
    ) {
        private val executionId = UUID.randomUUID().toString().take(8)
        private val startTime = System.currentTimeMillis()
        private val ended = AtomicBoolean(false)
        private val sessionGeneration = synchronized(records) { generation }

        /**
         * 记录配置检查步骤：字段为空则跳过，非空则执行正确
         */
        fun check(step: RssExecutionStep, value: String?) {
            if (!isEnabled || ended.get()) return
            if (value.isNullOrBlank()) {
                record(makeRecord(step, RssExecutionStatus.EMPTY_SKIP), sessionGeneration)
            } else {
                record(makeRecord(step, RssExecutionStatus.SUCCESS, detail = value.take(100)), sessionGeneration)
            }
        }

        /**
         * 记录配置检查：带合法性校验
         */
        fun checkWithValidation(step: RssExecutionStep, value: String?, validation: Pair<Boolean, String>) {
            if (!isEnabled || ended.get()) return
            val (isValid, reason) = validation
            if (value.isNullOrBlank()) {
                record(makeRecord(step, RssExecutionStatus.EMPTY_SKIP), sessionGeneration)
            } else if (!isValid) {
                record(makeRecord(step, RssExecutionStatus.FAILED, error = reason, detail = value.take(100)), sessionGeneration)
            } else {
                record(makeRecord(step, RssExecutionStatus.SUCCESS, detail = value.take(100)), sessionGeneration)
            }
        }

        /**
         * 记录布尔值配置检查
         */
        fun check(step: RssExecutionStep, value: Boolean) {
            if (!isEnabled || ended.get()) return
            record(makeRecord(step, RssExecutionStatus.SUCCESS, detail = value.toString()), sessionGeneration)
        }

        /**
         * 记录执行步骤：成功
         */
        fun success(step: RssExecutionStep, detail: String? = null, duration: Long? = null) {
            if (!isEnabled || ended.get()) return
            record(makeRecord(step, RssExecutionStatus.SUCCESS, detail = detail, duration = duration), sessionGeneration)
        }

        /**
         * 记录执行步骤：失败
         */
        fun failed(step: RssExecutionStep, error: String, duration: Long? = null) {
            if (!isEnabled || ended.get()) return
            record(makeRecord(step, RssExecutionStatus.FAILED, error = error, duration = duration), sessionGeneration)
        }

        /**
         * 标记当前会话结束，记录总耗时
         */
        fun endSession() {
            if (!ended.compareAndSet(false, true) || !isEnabled) return
            val totalDuration = System.currentTimeMillis() - startTime
            record(makeRecord(
                RssExecutionStep.SOURCE_NAME,
                RssExecutionStatus.SUCCESS,
                detail = "本次执行共耗时 ${formatDuration(totalDuration)}",
                duration = totalDuration,
                isSessionEnd = true
            ), sessionGeneration)
        }

        /**
         * 记录规则执行成功
         *
         * @param step 执行步骤类型
         * @param ruleContent 规则内容
         * @param executionTree 规则执行树（包含嵌套规则执行详情）
         * @param input 输入数据
         * @param output 输出数据
         * @param matchCount 匹配数量
         * @param duration 执行耗时
         */
        fun ruleSuccess(
            step: RssExecutionStep,
            ruleContent: String? = null,
            executionTree: RuleExecutionTree? = null,
            input: String? = null,
            output: String? = null,
            matchCount: Int? = null,
            duration: Long? = null
        ) {
            if (!isEnabled || ended.get()) return
            recordRuleExecution(RssRuleExecutionRecord(
                step = step,
                ruleContent = ruleContent,
                executionTree = executionTree,
                input = input?.take(200),
                output = output?.take(200),
                matchCount = matchCount,
                duration = duration,
                sourceUrl = sourceUrl,
                sourceName = sourceName,
                executionId = executionId
            ), sessionGeneration)
        }

        /**
         * 记录规则执行失败
         *
         * @param step 执行步骤类型
         * @param ruleContent 规则内容
         * @param error 错误信息
         * @param duration 执行耗时
         */
        fun ruleFailed(
            step: RssExecutionStep,
            ruleContent: String? = null,
            error: Throwable,
            duration: Long? = null
        ) {
            if (!isEnabled || ended.get()) return
            recordRuleExecution(RssRuleExecutionRecord(
                step = step,
                ruleContent = ruleContent,
                error = error,
                duration = duration,
                sourceUrl = sourceUrl,
                sourceName = sourceName,
                executionId = executionId
            ), sessionGeneration)
        }

        private fun makeRecord(
            step: RssExecutionStep,
            status: RssExecutionStatus,
            detail: String? = null,
            error: String? = null,
            duration: Long? = null,
            isSessionStart: Boolean = false,
            isSessionEnd: Boolean = false
        ): RssExecutionRecord {
            return RssExecutionRecord(
                step = step,
                status = status,
                detail = detail,
                error = error,
                duration = duration,
                sourceUrl = sourceUrl,
                sourceName = sourceName,
                executionId = executionId,
                isSessionStart = isSessionStart,
                isSessionEnd = isSessionEnd
            )
        }
    }

    /** 发布失效通知；调用方收到后从 recorder 读取当前快照。 */
    private fun emitRuleRecordsUpdateLocked() {
        _ruleRecordsFlow.tryEmit(Unit)
    }

    private fun emitUpdateLocked() {
        _recordsFlow.tryEmit(Unit)
    }

    private fun formatDuration(ms: Long): String = when {
        ms < 1000 -> "${ms}ms"
        ms < 60_000 -> String.format("%.1fs", ms / 1000.0)
        else -> "${ms / 60_000}m${(ms % 60_000) / 1000}s"
    }
}
