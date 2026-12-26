package io.legado.app.ui.code

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SourceEditorResultGateTest {
    private var fieldsReady = false
    private var pageAlive = true
    private val gate = SourceEditorResultGate({ fieldsReady }, { pageAlive })
    private val events = mutableListOf<String>()

    @Test
    fun saveBeforeInitialLoadWaitsForFieldsEvenWithoutAnEditorResult() {
        gate.requestSave { events.add("first") }
        gate.requestSave { events.add("duplicate") }
        gate.onFieldsLoaded { events.add("premature") }
        assertTrue(events.isEmpty())

        fieldsReady = true
        gate.onFieldsLoaded { events.add("locate") }
        gate.onFieldsLoaded { events.add("again") }
        assertEquals(listOf("locate", "first", "again"), events)
    }

    @Test
    fun closingBeforeFieldsLoadDropsWritebackAndSave() {
        gate.onResult { events.add("writeback") }
        gate.requestSave { events.add("save") }
        pageAlive = false
        fieldsReady = true
        gate.onFieldsLoaded { events.add("locate") }
        gate.requestSave { events.add("closed") }
        assertTrue(events.isEmpty())

        pageAlive = true
        gate.onFieldsLoaded { events.add("next") }
        assertEquals(listOf("next"), events)
    }

    @Test
    fun fieldsLoadingWhileEditorIsOpenCannotReleaseTheSave() {
        gate.launch { events.add("launch") }
        gate.requestSave { events.add("save") }
        fieldsReady = true
        gate.onFieldsLoaded { events.add("locate") }
        assertEquals(listOf("launch"), events)
        gate.onResult { events.add("writeback") }
        assertEquals(listOf("launch", "writeback", "save"), events)
    }

    @Test
    fun restoredResultWaitsForFieldsAndTakesPriorityOverInitialLocation() {
        // 重建后新页面可以先收到结果，不一定在本实例发起过编辑。
        var text = "old"
        gate.onResult {
            events.add("apply")
            text = ""
        }
        gate.requestSave { events.add("save:$text") }
        gate.requestSave { events.add("duplicate") }
        gate.launch { events.add("reopen") }
        assertTrue(events.isEmpty())

        fieldsReady = true
        gate.onFieldsLoaded { events.add("locate") }
        assertEquals(listOf("apply", "save:"), events)
        gate.onFieldsLoaded { events.add("locate") }
        assertEquals(listOf("apply", "save:", "locate"), events)
    }

    @Test
    fun readyFieldsAllowOneLaunchAndDeferSavesThroughWriteback() {
        fieldsReady = true
        gate.onFieldsLoaded { events.add("locate") }
        gate.launch { events.add("launch") }
        gate.launch { events.add("duplicate") }
        gate.onResult {
            gate.requestSave { events.add("save") }
            events.add("apply")
        }
        gate.launch { events.add("reopen") }
        assertEquals(listOf("locate", "launch", "apply", "save", "reopen"), events)
    }

    @Test
    fun cancellationStillReleasesOnlyFirstSaveAndDoesNotBlockLaterSaves() {
        fieldsReady = true
        gate.launch { }
        gate.requestSave { events.add("first") }
        gate.requestSave { events.add("duplicate") }
        gate.onResult { /* 取消时页面不回写字段 */ }
        gate.requestSave { events.add("later") }
        assertEquals(listOf("first", "later"), events)
    }

    @Test
    fun closingDuringWritebackDiscardsSaveInsteadOfReplayingItNextTime() {
        fieldsReady = true
        gate.launch { }
        gate.requestSave { events.add("stale") }
        gate.onResult { pageAlive = false }
        pageAlive = true
        gate.launch { }
        gate.onResult { events.add("next") }
        assertEquals(listOf("next"), events)
    }

    @Test
    fun failedResultApplicationReleasesGateAndDiscardsDeferredSave() {
        fieldsReady = true
        gate.launch { }
        gate.requestSave { events.add("stale") }

        try {
            gate.onResult { error("writeback failed") }
        } catch (_: IllegalStateException) {
            // 异常由调用方处理；gate 必须自行恢复可用状态。
        }

        gate.requestSave { events.add("later") }
        gate.launch { events.add("launch") }
        gate.onResult { events.add("next") }
        assertEquals(listOf("later", "launch", "next"), events)
    }
}
