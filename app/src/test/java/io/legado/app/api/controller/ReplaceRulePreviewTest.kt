package io.legado.app.api.controller

import io.legado.app.data.entities.ReplaceRule
import io.legado.app.utils.GSON
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** 预览无需数据库，直接验证请求解析和响应契约。 */
class ReplaceRulePreviewTest {
    @Test
    fun emptyPatternRejectsLiteralAndRegexWithoutProducingPreview() {
        for (regex in listOf(false, true)) {
            val result = ReplaceRuleController.testRule(request("", regex))
            assertFalse(result.isSuccess)
            assertEquals("替换规则不能为空", result.errorMsg)
            assertNull(result.data)
        }
    }

    @Test
    fun validPatternPreservesLiteralAndRegexPreview() {
        for (regex in listOf(false, true)) {
            val result = ReplaceRuleController.testRule(request("a", regex))
            assertTrue(result.errorMsg, result.isSuccess)
            assertEquals("", result.errorMsg)
            assertEquals("Xb", result.data)
        }
    }

    @Test
    fun invalidRegexReturnsFailureWithoutPreviewData() {
        val result = ReplaceRuleController.testRule(request("[", true))
        assertFalse(result.isSuccess)
        assertTrue(result.errorMsg.isNotBlank())
        assertNull(result.data)
    }

    @Test
    fun invalidReplacementGroupReturnsFailureWithoutPreviewData() {
        val result = ReplaceRuleController.testRule(request("(a)", true, "\$2"))
        assertFalse(result.isSuccess)
        assertTrue(result.errorMsg.isNotBlank())
        assertNull(result.data)
    }

    private fun request(pattern: String, regex: Boolean, replacement: String = "X"): String = GSON.toJson(
        mapOf("rule" to ReplaceRule(pattern = pattern, replacement = replacement, isRegex = regex), "text" to "ab")
    )
}
