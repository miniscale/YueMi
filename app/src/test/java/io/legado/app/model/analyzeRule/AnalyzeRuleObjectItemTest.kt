package io.legado.app.model.analyzeRule

import android.text.TextUtils
import com.google.gson.Gson
import io.legado.app.data.repository.debug.FlowLogRecorder
import io.legado.app.utils.GSON
import io.legado.app.utils.fromJsonObject
import io.mockk.Runs
import io.mockk.every
import io.mockk.just
import io.mockk.mockk
import io.mockk.mockkObject
import io.mockk.mockkStatic
import io.mockk.unmockkObject
import io.mockk.unmockkStatic
import org.htmlunit.corejs.javascript.NativeObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test

/** 对象条目应与普通规则共用逐段管线，避免 JS 产出的对象跳过字段解析和后续脚本。 */
class AnalyzeRuleObjectItemTest {
    @Before
    fun setUp() {
        mockkStatic(TextUtils::class)
        every { TextUtils.isEmpty(any()) } answers { firstArg<CharSequence?>().isNullOrEmpty() }
        every { TextUtils.join(any<CharSequence>(), any<Iterable<*>>()) } answers {
            secondArg<Iterable<*>>().joinToString(firstArg<CharSequence>().toString())
        }
        mockkObject(FlowLogRecorder)
        every { FlowLogRecorder.isEnabled } returns false
        every { FlowLogRecorder.captureRuleGeneration() } returns null
    }

    @After
    fun tearDown() {
        unmockkObject(FlowLogRecorder)
        unmockkStatic(TextUtils::class)
    }

    private fun inputs(): List<Any> {
        val json = """{"title":"旧书名","author":"作者","items":["旧甲","旧乙"]}"""
        return listOf(
            NativeObject().apply {
                put("title", this, "旧书名")
                put("author", this, "作者")
                put("items", this, listOf("旧甲", "旧乙"))
            },
            Gson().fromJson(json, Any::class.java),
            GSON.fromJsonObject<Map<String, Any?>>(json).getOrThrow(),
        )
    }

    @Test
    fun objectFieldsDispatchJsonAndBareKeysForAllMapImplementations() {
        for (input in inputs()) {
            val analyzer = AnalyzeRule()
            assertEquals("旧书名", analyzer.getString("title", input))
            assertEquals("旧书名", analyzer.getString("$.title", input))
            assertEquals("旧书名", analyzer.getString("@Json:$.title", input))
            assertEquals("旧书名\n作者", analyzer.getString("$.title&&$.author", input))
            assertEquals(listOf("旧甲", "旧乙"), analyzer.getStringList("$.items[*]", input))
            assertEquals(listOf("旧书名", "作者"), analyzer.getStringList("$.title&&$.author", input))
            assertEquals("", analyzer.getString("missing", input))
            assertNull(analyzer.getStringList("missing", input))
        }
    }

    @Test
    fun nativeObjectExecutesEveryStageIncludingJsAndReplacement() {
        val input = inputs().first()
        val analyzer = AnalyzeRule()
        assertEquals("旧书名", analyzer.getString("@js:result.title", input))
        assertEquals("新书名!", analyzer.getString("title##旧##新<js>result + '!'</js>", input))
        assertEquals("新书名!", analyzer.getString("$.title##旧##新<js>result + '!'</js>", input))
        assertEquals(listOf("新甲", "新乙"), analyzer.getStringList("items##旧##新", input))
        assertEquals(
            listOf("新甲!", "新乙!"),
            analyzer.getStringList("$.items[*]##旧##新<js>[result[0] + '!', result[1] + '!']</js>", input),
        )
    }

    @Test
    fun jsCanProduceObjectForLaterJsonStageAndCachedRulesCanBeReused() {
        val analyzer = AnalyzeRule()
        val rules = analyzer.splitSourceRule("<js>({title: result.title})</js>$.title##旧##新")
        for (input in inputs()) {
            assertEquals("新书名", analyzer.getString(rules, input))
            assertEquals(listOf("新书名"), analyzer.getStringList(rules, input))
        }
    }

    @Test
    fun nativeObjectKeepsLiteralKeysContainingPathPunctuation() {
        val input = NativeObject().apply {
            put("literal.key", this, "字面量")
            put("literal.list", this, listOf("甲", "乙"))
        }
        val analyzer = AnalyzeRule()
        assertEquals("字面量!", analyzer.getString("literal.key<js>result + '!'</js>", input))
        assertEquals(listOf("甲", "乙"), analyzer.getStringList("literal.list", input))
    }

    @Test
    fun getVariableOnObjectRemainsLiteralAndContinuesToLaterJs() {
        val data = mockk<RuleDataInterface>()
        every { data.getVariable("label") } returns "固定值"
        every { FlowLogRecorder.logVariableRead(any(), any(), any(), any()) } just Runs
        val analyzer = AnalyzeRule(ruleData = data)
        for (input in inputs()) {
            assertEquals("固定值", analyzer.getString("@get:{label}", input))
            assertEquals("前固定值!", analyzer.getString("前@get:{label}<js>result + '!'</js>", input))
            assertEquals(listOf("前固定值"), analyzer.getStringList("前@get:{label}", input))
        }
    }

    @Test
    fun interpolatedObjectRulesRemainLiteralsAndContinueToLaterJs() {
        val analyzer = AnalyzeRule()
        for (input in inputs()) {
            assertEquals("固定值", analyzer.getString("{{'固定值'}}", input))
            assertEquals("前固定值后!", analyzer.getString("前{{'固定值'}}后<js>result + '!'</js>", input))
            assertEquals(listOf("前固定值后"), analyzer.getStringList("前{{'固定值'}}后", input))
        }
    }
}
