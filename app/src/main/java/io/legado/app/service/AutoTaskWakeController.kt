package io.legado.app.service

/** 持久化的唤醒计划，不保证 Android 一定会投递闹钟。 */
internal data class AutoTaskWakeState(
    val generation: Long = 0,
    val primaryAt: Long = 0,
    val recoveryAt: Long = 0,
    val lastReceivedAt: Long = 0,
    val needsRecovery: Boolean = false,
    val installing: Boolean = false,
)

/**
 * 不依赖平台的唤醒调度。所有入口共用一把锁，防止延迟到达的闹钟、开关切换
 * 与前台恢复并发覆盖调度代次，并配合代次校验和前台节流抑制重复派发。
 * 此锁内不得执行数据库操作、脚本求值或批次任务。
 */
internal class AutoTaskWakeController(
    private val enabled: () -> Boolean,
    private val now: () -> Long,
    private val load: () -> AutoTaskWakeState,
    private val save: (AutoTaskWakeState) -> Boolean,
    private val alarms: Alarms,
    private val log: (String, String) -> Unit,
) {
    interface Alarms {
        fun install(at: Long, generation: Long, recovery: Boolean)
        fun cancel()
    }

    private var lastDispatchAt: Long? = null

    /**
     * 仅记录修复尝试时间，刻意与 [lastDispatchAt] 分开，
     * 避免修复退避与前台派发的节流相互影响。
     */
    private var lastRepairAt: Long? = null

    @Synchronized
    fun snapshot(): AutoTaskWakeState = load()

    @Synchronized
    fun publishPlan(expectedGeneration: Long, at: Long?, reason: String, stillActive: () -> Boolean = { true }): Boolean {
        if (!stillActive() || load().generation != expectedGeneration) {
            log("alarm.plan_stale", "expected=$expectedGeneration current=${load().generation} reason=$reason")
            return false
        }
        if (at == null) {
            cancel(reason)
            return true
        }
        return schedule(at, reason)
    }

    @Synchronized
    fun schedule(at: Long, reason: String): Boolean {
        if (!enabled()) {
            cancel("disabled")
            return false
        }
        val old = load()
        val primaryAt = at.coerceAtLeast(now() + MIN_DELAY_MS)
        val generation = old.generation + 1
        val state = AutoTaskWakeState(generation, primaryAt, primaryAt + RECOVERY_DELAY_MS,
            old.lastReceivedAt, needsRecovery = true, installing = true)
        // 若进程在安装闹钟前退出，旧闹钟的投递可触发修复此准备状态。
        if (!save(state)) {
            save(old) // SharedPreferences 的 commit 返回 false 时，内存中的映射仍可能已改变。
            log("alarm.state_persist_failed", "generation=$generation phase=prepare")
            return false
        }
        var primaryOk = false
        var recoveryOk = false
        try {
            alarms.install(state.primaryAt, generation, recovery = false)
            primaryOk = true
        } catch (error: Exception) {
            log("alarm.schedule_failed", "kind=primary reason=$reason error=${error.javaClass.simpleName}")
        }
        try {
            alarms.install(state.recoveryAt, generation, recovery = true)
            recoveryOk = true
        } catch (error: Exception) {
            log("alarm.schedule_failed", "kind=recovery reason=$reason error=${error.javaClass.simpleName}")
        }
        val durable = save(state.copy(
            primaryAt = if (primaryOk) state.primaryAt else 0,
            recoveryAt = if (recoveryOk) state.recoveryAt else 0,
            needsRecovery = !primaryOk,
            installing = false,
        ))
        if (!durable) log("alarm.state_persist_failed", "generation=$generation phase=confirm")
        log("alarm.plan", "reason=$reason generation=$generation durable=$durable primaryAt=${if (primaryOk) state.primaryAt else 0} " +
            "recoveryAt=${if (recoveryOk) state.recoveryAt else 0}")
        return primaryOk || recoveryOk
    }

    @Synchronized
    fun cancel(reason: String) {
        val old = load()
        // 递增代次使已排队的投递也失效；仅取消 PendingIntent 并不足够。
        save(AutoTaskWakeState(generation = old.generation + 1, lastReceivedAt = old.lastReceivedAt))
        lastDispatchAt = null
        try {
            alarms.cancel()
            log("alarm.cancelled", "reason=$reason")
        } catch (error: Exception) {
            log("alarm.cancel_failed", "reason=$reason error=${error.javaClass.simpleName}")
        }
    }

    @Synchronized
    fun cancelWhenDisabled(reason: String) {
        if (!enabled()) cancel(reason)
    }

    @Synchronized
    fun receive(generation: Long, scheduledAt: Long, recovery: Boolean, start: () -> Unit): Boolean {
        if (!enabled()) {
            cancel("disabled_delivery")
            return false
        }
        val state = load()
        val expectedAt = if (recovery) state.recoveryAt else state.primaryAt
        if (generation != state.generation || scheduledAt <= 0 || scheduledAt != expectedAt) {
            log("alarm.stale", "generation=$generation current=${state.generation} scheduledAt=$scheduledAt recovery=$recovery")
            if (state.installing || state.needsRecovery ||
                (state.primaryAt > 0L && now() > state.recoveryAt + MISSED_GRACE_MS)) {
                schedule(now() + RESTORE_DELAY_MS, "stale_delivery_repair")
            }
            return false
        }
        val receivedAt = now()
        if (receivedAt < scheduledAt - MIN_DELAY_MS) {
            log("alarm.early", "generation=$generation scheduledAt=$scheduledAt receivedAt=$receivedAt")
            return false
        }
        save(state.copy(lastReceivedAt = receivedAt))
        log("alarm.received", "generation=$generation scheduledAt=$scheduledAt lagMs=${receivedAt - scheduledAt} recovery=$recovery")
        // 先重新安排兜底闹钟，无需等待服务启动、数据库读取、前台服务提升或耗时任务。
        return dispatchWithFallback(if (recovery) "recovery_alarm" else "primary_alarm", start)
    }

    @Synchronized
    fun requestStart(reason: String, start: () -> Unit): Boolean {
        if (!enabled()) return false
        return dispatchWithFallback(reason, start)
    }

    @Synchronized
    fun recoverForeground(force: Boolean, serviceAlive: () -> Boolean, start: () -> Unit): Boolean {
        if (!enabled() || serviceAlive()) return false
        val time = now()
        // 请求启动的服务尚未收到 onCreate 时，onResume 可能已重复触发。
        if (lastDispatchAt?.let { time - it in 0 until FOREGROUND_THROTTLE_MS } == true) return false
        val state = load()
        if (!force && !state.needsRecovery && state.primaryAt > 0 && time < state.primaryAt + MISSED_GRACE_MS) {
            return false
        }
        log("recovery.foreground", "force=$force previousPrimaryAt=${state.primaryAt} needsRecovery=${state.needsRecovery}")
        return dispatchWithFallback("foreground", start)
    }

    @Synchronized
    fun noteStartFailure() {
        save(load().copy(needsRecovery = true))
    }

    /**
     * 后台恢复路径：仅重新安装闹钟，不启动服务、工作任务或脚本。
     *
     * 不推迟平台仍可能投递的计划，让多个入口（开机、应用更新、时间变化）
     * 的重复调用收敛，避免不断延后唤醒时间。
     * 修复尝试仅根据 [lastRepairAt] 限流，
     * 不影响前台派发的节流状态（[lastDispatchAt]）。
     *
     * @return 仅当此次调用成功安装了新计划中的至少一个闹钟时返回 true。
     */
    @Synchronized
    fun reconcileBackground(reason: String, serviceAlive: () -> Boolean): Boolean {
        if (!enabled()) {
            log("alarm.repair_skipped", "reason=$reason why=disabled")
            return false
        }
        if (serviceAlive()) {
            log("alarm.repair_skipped", "reason=$reason why=service_alive")
            return false
        }
        val time = now()
        val state = load()
        // 将待投递闹钟替换为更晚的闹钟会错失原定唤醒，因此无论调用原因是什么，
        // 只要计划中仍有未来时间，就保留现有计划，不推迟唤醒。
        // 这涵盖正常计划、主闹钟延迟但备用闹钟仍有效，以及部分安装成功后
        // 留存的备用闹钟（不能因 needsRecovery 而改动该计划）。
        // 唯一例外是 `installing`：这些时间可能仅已保存为计划，尚未提交给平台，
        // 因此需要重新安装，不能直接信任。
        val pendingFuture = listOf(state.primaryAt, state.recoveryAt).any { it > time }
        if (pendingFuture && !state.installing) {
            log("alarm.repair_skipped", "reason=$reason why=plan_pending primaryAt=${state.primaryAt} " +
                "recoveryAt=${state.recoveryAt} needsRecovery=${state.needsRecovery}")
            return false
        }
        val latest = maxOf(state.primaryAt, state.recoveryAt)
        val absent = latest <= 0L
        val expired = !absent && time > latest + MISSED_GRACE_MS
        // 仅在没有可依赖的闹钟时修复：计划未知、安装失败，或计划已完全超出宽限期。
        // 仍处于宽限期内的闹钟可能尚会投递。
        if (!absent && !expired && !state.needsRecovery && !state.installing) {
            log("alarm.repair_skipped", "reason=$reason why=within_grace latest=$latest")
            return false
        }
        if (lastRepairAt?.let { time - it in 0 until REPAIR_THROTTLE_MS } == true) {
            log("alarm.repair_skipped", "reason=$reason why=throttled")
            return false
        }
        lastRepairAt = time
        val repaired = schedule(time + RESTORE_DELAY_MS, "background_repair:$reason")
        if (!repaired) log("alarm.repair_failed", "reason=$reason latest=$latest")
        return repaired
    }

    /**
     * 为执行预算耗尽的服务安排续跑：候选唤醒时间取当前时间加 [RESTORE_DELAY_MS]
     * 与 notBefore 的较晚者；保留已有的更早闹钟，不直接启动服务。
     * 新计划仍通过递增代次使旧计划发布者失效。
     */
    @Synchronized
    fun requestContinuation(reason: String, notBefore: Long = 0): Boolean {
        if (!enabled()) {
            log("alarm.continuation_skipped", "reason=$reason why=disabled")
            return false
        }
        val time = now()
        val state = load()
        val candidate = maxOf(time + RESTORE_DELAY_MS, notBefore)
        val plannedNext = listOf(state.primaryAt, state.recoveryAt).filter { it > time }.minOrNull()
        if (plannedNext != null && plannedNext <= candidate) {
            log("alarm.continuation_skipped", "reason=$reason why=plan_earlier plannedNext=$plannedNext")
            return false
        }
        val resumed = schedule(candidate, "continuation:$reason")
        if (!resumed) log("alarm.continuation_failed", "reason=$reason candidate=$candidate")
        return resumed
    }

    private fun dispatchWithFallback(reason: String, start: () -> Unit): Boolean {
        // 预先安排五分钟内的兜底闹钟，覆盖服务收到 onStartCommand 前的失败。
        val time = now()
        val pending = load().primaryAt.takeIf { it > time }
        schedule(minOf(pending ?: Long.MAX_VALUE, time + RETRY_DELAY_MS), "${reason}_fallback")
        if (!enabled()) return false
        lastDispatchAt = now()
        return try {
            start()
            log("wake.dispatched", "reason=$reason")
            true
        } catch (error: Exception) {
            noteStartFailure()
            log("wake.dispatch_failed", "reason=$reason error=${error.javaClass.simpleName}")
            false
        }
    }

    companion object {
        const val MIN_DELAY_MS = 1_000L
        const val RESTORE_DELAY_MS = 60_000L
        const val RETRY_DELAY_MS = 5 * 60_000L
        const val RECOVERY_DELAY_MS = 5 * 60_000L
        const val MISSED_GRACE_MS = 30_000L
        const val FOREGROUND_THROTTLE_MS = 30_000L
        const val REPAIR_THROTTLE_MS = 30_000L
    }
}
