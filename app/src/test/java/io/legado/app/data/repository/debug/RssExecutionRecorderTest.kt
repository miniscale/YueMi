package io.legado.app.data.repository.debug

import io.legado.app.model.debug.RssExecutionStep
import io.mockk.every
import io.mockk.mockkObject
import io.mockk.unmockkAll
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class RssExecutionRecorderTest {
    @Before
    fun setUp() {
        mockkObject(RssExecutionRecorder)
        every { RssExecutionRecorder.isEnabled } returns true
        RssExecutionRecorder.clear()
    }

    @After
    fun tearDown() {
        RssExecutionRecorder.clear()
        unmockkAll()
    }

    @Test
    fun `interleaved sessions keep source and execution identity`() {
        val first = RssExecutionRecorder.startSession("https://first", "first")
        first.check(RssExecutionStep.SOURCE_NAME, "first")
        val second = RssExecutionRecorder.startSession("https://second", "second")
        second.check(RssExecutionStep.SOURCE_NAME, "second")
        first.ruleSuccess(RssExecutionStep.PARSE_RULE_TITLE, output = "first title")
        second.ruleFailed(RssExecutionStep.PARSE_RULE_TITLE, error = IllegalStateException("second"))
        first.endSession()
        second.success(RssExecutionStep.PARSE_LIST, "second list")
        second.endSession()

        val records = RssExecutionRecorder.getCurrentRecords()
        val rules = RssExecutionRecorder.getCurrentRuleRecords()
        val firstId = records.single { it.detail == "first" }.executionId
        val secondId = records.single { it.detail == "second" }.executionId
        assertTrue(firstId.isNotEmpty())
        assertTrue(secondId.isNotEmpty())
        assertFalse(firstId == secondId)
        assertEquals(2, records.count { it.executionId == firstId })
        assertEquals(3, records.count { it.executionId == secondId })
        records.forEach {
            val name = if (it.executionId == firstId) "first" else "second"
            assertEquals(name, it.sourceName)
            assertEquals("https://$name", it.sourceUrl)
        }
        assertEquals(firstId, rules.single { it.output == "first title" }.executionId)
        assertEquals(secondId, rules.single { it.error != null }.executionId)
        rules.forEach {
            val name = if (it.executionId == firstId) "first" else "second"
            assertEquals(name, it.sourceName)
            assertEquals("https://$name", it.sourceUrl)
        }
    }

    @Test
    fun `overlapping requests for the same source have distinct execution ids`() {
        val first = RssExecutionRecorder.startSession("https://same", "same")
        val second = RssExecutionRecorder.startSession("https://same", "same")
        second.success(RssExecutionStep.PARSE_LIST, "second")
        first.success(RssExecutionStep.PARSE_LIST, "first")
        first.ruleSuccess(RssExecutionStep.PARSE_RULE_TITLE, output = "first")
        second.ruleSuccess(RssExecutionStep.PARSE_RULE_TITLE, output = "second")
        second.endSession()
        first.endSession()

        val records = RssExecutionRecorder.getCurrentRecords()
        val firstId = records.single { it.detail == "first" }.executionId
        val secondId = records.single { it.detail == "second" }.executionId
        assertFalse(firstId == secondId)
        assertEquals(
            setOf(firstId, secondId),
            records.filter { it.isSessionEnd }.map { it.executionId }.toSet()
        )
        RssExecutionRecorder.getCurrentRuleRecords().forEach {
            assertEquals(if (it.output == "first") firstId else secondId, it.executionId)
        }
    }

    @Test
    fun `disabled recorder skips every session record entry point`() {
        val session = RssExecutionRecorder.startSession("https://source", "source")
        every { RssExecutionRecorder.isEnabled } returns false
        session.check(RssExecutionStep.SOURCE_NAME, "source")
        session.check(RssExecutionStep.SHOULD_OVERRIDE_URL, true)
        session.checkWithValidation(RssExecutionStep.SOURCE_URL, "https://source", true to "")
        session.success(RssExecutionStep.PARSE_LIST)
        session.failed(RssExecutionStep.PARSE_LIST, "failed")
        session.ruleSuccess(RssExecutionStep.PARSE_RULE_TITLE, output = "title")
        session.ruleFailed(RssExecutionStep.PARSE_RULE_TITLE, error = IllegalStateException())
        session.endSession()
        every { RssExecutionRecorder.isEnabled } returns true
        session.endSession()
        assertTrue(RssExecutionRecorder.getCurrentRecords().isEmpty())
        assertTrue(RssExecutionRecorder.getCurrentRuleRecords().isEmpty())
    }

    @Test
    fun `ending a session repeatedly records completion only once`() {
        val session = RssExecutionRecorder.startSession("https://source", "source")
        session.endSession()
        session.endSession()
        val record = RssExecutionRecorder.getCurrentRecords().single()
        assertTrue(record.isSessionEnd)
        assertEquals("https://source", record.sourceUrl)
        assertEquals("source", record.sourceName)
        assertTrue(record.executionId.isNotEmpty())
    }

    @Test
    fun `clear releases normal and rule records including replayed snapshots`() {
        val session = RssExecutionRecorder.startSession("https://source", "source")
        session.success(RssExecutionStep.PARSE_LIST)
        session.ruleSuccess(RssExecutionStep.PARSE_RULE_TITLE, output = "title")
        RssExecutionRecorder.clear()
        assertTrue(RssExecutionRecorder.getCurrentRecords().isEmpty())
        assertTrue(RssExecutionRecorder.getCurrentRuleRecords().isEmpty())
        assertEquals(listOf(Unit), RssExecutionRecorder.recordsFlow.replayCache)
        assertEquals(listOf(Unit), RssExecutionRecorder.ruleRecordsFlow.replayCache)
        session.success(RssExecutionStep.PARSE_LIST, "late")
        session.ruleSuccess(RssExecutionStep.PARSE_RULE_TITLE, output = "late")
        assertTrue(RssExecutionRecorder.getCurrentRecords().isEmpty())
        assertTrue(RssExecutionRecorder.getCurrentRuleRecords().isEmpty())
    }
}
