package io.legado.app.ui.code

/** 协调编辑器结果、字段初始化与延迟保存；结果必须在实体字段可用后才被消费。 */
internal class SourceEditorResultGate(
    private val fieldsReady: () -> Boolean,
    private val isPageAlive: () -> Boolean
) {
    private var awaitingEditor = false
    private var pendingResult: (() -> Unit)? = null
    private var deferredSave: (() -> Unit)? = null

    fun launch(start: () -> Unit) {
        // 已恢复的 ActivityResult 优先于本页发起的新编辑；等待实体字段就绪后先消费结果。
        if (awaitingEditor || !isPageAlive()) return
        awaitingEditor = true
        start()
    }

    /** 等待字段或编辑结果时只保留首次保存，避免提前读取空字段或旧值。 */
    fun requestSave(save: () -> Unit) {
        if (!isPageAlive()) return
        if (awaitingEditor || !fieldsReady()) {
            if (deferredSave == null) deferredSave = save
            return
        }
        save()
    }

    fun onResult(applyResult: () -> Unit) {
        // 页面重建后可能直接收到结果，本实例并没有执行过 launch。
        awaitingEditor = true
        pendingResult = applyResult
        consumeIfReady()
    }

    fun onFieldsLoaded(locateFromIntent: () -> Unit) {
        consumeIfReady(locateFromIntent)
    }

    private fun consumeIfReady(locateFromIntent: (() -> Unit)? = null) {
        if (!fieldsReady()) return
        // 编辑器还未返回时，字段加载完成不能提前放行保存；回写过程中也不能重入。
        val action = if (awaitingEditor) pendingResult else locateFromIntent
        if (action == null) return
        pendingResult = null
        var applied = false
        try {
            if (!isPageAlive()) return
            action()
            applied = true
        } finally {
            awaitingEditor = false
            val save = deferredSave
            deferredSave = null
            if (applied && save != null && isPageAlive()) save()
        }
    }
}
