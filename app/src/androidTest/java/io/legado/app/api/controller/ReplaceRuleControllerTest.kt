package io.legado.app.api.controller

import androidx.test.ext.junit.runners.AndroidJUnit4
import io.legado.app.data.appDb
import io.legado.app.data.entities.ReplaceRule
import io.legado.app.utils.GSON
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.util.UUID

/** 通过真实 DAO 检查数据变更响应，并回滚数据库副作用。 */
@RunWith(AndroidJUnit4::class)
class ReplaceRuleControllerTest {
    private val rule = ReplaceRule(
        id = UUID.randomUUID().mostSignificantBits,
        name = "replace-rule-controller-test",
        pattern = "before",
        replacement = "after"
    )

    @Before
    fun setUp() {
        appDb.beginTransaction()
        assertNull(appDb.replaceRuleDao.findById(rule.id))
    }

    @After
    fun tearDown() {
        // 回滚范围包括 delete() 执行的回收站写入和过期清理。
        appDb.endTransaction()
    }

    @Test
    fun testRejectsEmptyPatternInBothModes() {
        for (isRegex in listOf(false, true)) {
            val result = ReplaceRuleController.testRule(
                GSON.toJson(mapOf("rule" to rule.copy(pattern = "", isRegex = isRegex), "text" to "ab"))
            )
            assertFalse(result.isSuccess)
            assertEquals("替换规则不能为空", result.errorMsg)
            assertNull(result.data)
        }
    }

    @Test
    fun testReplacesValidPatternInBothModes() {
        for (isRegex in listOf(false, true)) {
            val result = ReplaceRuleController.testRule(
                GSON.toJson(mapOf("rule" to rule.copy(pattern = "a", replacement = "X", isRegex = isRegex), "text" to "ab"))
            )
            assertTrue(result.errorMsg, result.isSuccess)
            assertEquals("", result.errorMsg)
            assertEquals("Xb", result.data)
        }
    }

    @Test
    fun saveReportsSuccessAfterPersistingRule() {
        val expectedOrder = appDb.replaceRuleDao.maxOrder + 1
        val result = ReplaceRuleController.saveRule(GSON.toJson(rule))
        val saved = appDb.replaceRuleDao.findById(rule.id)
        assertNotNull(saved)
        assertEquals(rule.pattern, saved!!.pattern)
        assertEquals(expectedOrder, saved.order)
        assertTrue(result.errorMsg, result.isSuccess)
        assertEquals("", result.errorMsg)
        assertEquals("", result.data)
    }

    @Test
    fun deleteReportsSuccessAfterRemovingRule() {
        appDb.replaceRuleDao.insert(rule)
        val result = ReplaceRuleController.delete(GSON.toJson(rule))
        assertNull(appDb.replaceRuleDao.findById(rule.id))
        assertTrue(result.errorMsg, result.isSuccess)
        assertEquals("", result.errorMsg)
        assertEquals("", result.data)
    }

    @Test
    fun saveRejectsMissingOrMalformedData() {
        val missing = ReplaceRuleController.saveRule(null)
        assertFalse(missing.isSuccess)
        assertEquals("数据不能为空", missing.errorMsg)
        val malformed = ReplaceRuleController.saveRule("{broken")
        assertFalse(malformed.isSuccess)
        assertEquals("格式不对", malformed.errorMsg)
        assertNull(appDb.replaceRuleDao.findById(rule.id))
    }

    @Test
    fun deleteRejectsMissingOrMalformedDataWithoutRemovingRule() {
        appDb.replaceRuleDao.insert(rule)
        val missing = ReplaceRuleController.delete(null)
        assertFalse(missing.isSuccess)
        assertEquals("数据不能为空", missing.errorMsg)
        val malformed = ReplaceRuleController.delete("{broken")
        assertFalse(malformed.isSuccess)
        assertEquals("格式不对", malformed.errorMsg)
        assertNotNull(appDb.replaceRuleDao.findById(rule.id))
    }
}
