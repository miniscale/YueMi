package io.legado.app.utils

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.junit.runners.Parameterized

/**
 * 正则缓存的编译模式隔离测试。
 *
 * 普通正则允许包含 LITERAL:、IGNORE_CASE: 等文本，不能占用其他重载的缓存键。
 * 每种碰撞都交换编译顺序，验证先进入缓存的模式不会改变另一种模式的匹配结果。
 */
@RunWith(Parameterized::class)
class RegexCacheTest(private val reverseOrder: Boolean) {

    @Before
    fun setUp() {
        RegexCache.clear()
    }

    @After
    fun tearDown() {
        RegexCache.clear()
    }

    @Test
    fun `default pattern cannot collide with option cache key`() {
        val (plain, ignoreCase) = compileInOrder(
            first = { RegexCache.getOrCompile("IGNORE_CASE:abc") },
            second = { RegexCache.getOrCompile("abc", RegexOption.IGNORE_CASE) },
        )

        assertTrue(plain.matches("IGNORE_CASE:abc"))
        assertFalse(plain.matches("ABC"))
        assertTrue(ignoreCase.matches("ABC"))
        assertFalse(ignoreCase.matches("IGNORE_CASE:abc"))
    }

    @Test
    fun `default pattern cannot collide with literal custom cache key`() {
        // 与 HighlightRule.toRegex 的字面量模式使用相同的键和编译方式。
        val (plain, literal) = compileInOrder(
            first = { RegexCache.getOrCompile("LITERAL:a.b") },
            second = {
                RegexCache.getOrCompile("LITERAL:a.b") { Regex(Regex.escape("a.b")) }
            },
        )

        assertTrue(plain.matches("LITERAL:axb"))
        assertFalse(plain.matches("a.b"))
        assertTrue(literal.matches("a.b"))
        assertFalse(literal.matches("axb"))
        assertFalse(literal.matches("LITERAL:a.b"))
    }

    @Test
    fun `option cache key cannot collide with custom cache key`() {
        val (ignoreCase, custom) = compileInOrder(
            first = { RegexCache.getOrCompile("abc", RegexOption.IGNORE_CASE) },
            second = {
                RegexCache.getOrCompile("IGNORE_CASE:abc") { Regex(Regex.escape("a.b")) }
            },
        )

        assertTrue(ignoreCase.matches("ABC"))
        assertFalse(ignoreCase.matches("a.b"))
        assertTrue(custom.matches("a.b"))
        assertFalse(custom.matches("axb"))
        assertFalse(custom.matches("ABC"))
    }

    @Test
    fun `same requests reuse cached regex within each overload`() {
        val plain = RegexCache.getOrCompile("abc")
        val ignoreCase = RegexCache.getOrCompile("abc", RegexOption.IGNORE_CASE)
        var customCompileCount = 0
        val compiler = {
            customCompileCount++
            Regex(Regex.escape("a.b"))
        }
        val custom = RegexCache.getOrCompile("literal", compiler)

        assertSame(plain, RegexCache.getOrCompile("abc"))
        assertSame(ignoreCase, RegexCache.getOrCompile("abc", RegexOption.IGNORE_CASE))
        assertSame(custom, RegexCache.getOrCompile("literal", compiler))
        assertEquals(1, customCompileCount)
        assertFalse(plain.matches("ABC"))
        assertTrue(ignoreCase.matches("ABC"))
    }

    @Test
    fun `different options preserve their matching behavior`() {
        val (ignoreCase, multiline) = compileInOrder(
            first = { RegexCache.getOrCompile("^abc$", RegexOption.IGNORE_CASE) },
            second = { RegexCache.getOrCompile("^abc$", RegexOption.MULTILINE) },
        )

        assertTrue(ignoreCase.matches("ABC"))
        assertFalse(ignoreCase.containsMatchIn("before\nabc\nafter"))
        assertFalse(multiline.matches("ABC"))
        assertTrue(multiline.containsMatchIn("before\nabc\nafter"))
    }

    @Test
    fun `clear invalidates all compilation modes`() {
        val plain = RegexCache.getOrCompile("abc")
        val ignoreCase = RegexCache.getOrCompile("abc", RegexOption.IGNORE_CASE)
        val compiler = { Regex(Regex.escape("a.b")) }
        val custom = RegexCache.getOrCompile("literal", compiler)

        RegexCache.clear()

        assertNotSame(plain, RegexCache.getOrCompile("abc"))
        assertNotSame(ignoreCase, RegexCache.getOrCompile("abc", RegexOption.IGNORE_CASE))
        assertNotSame(custom, RegexCache.getOrCompile("literal", compiler))
    }

    private fun compileInOrder(first: () -> Regex, second: () -> Regex): Pair<Regex, Regex> {
        return if (reverseOrder) {
            val secondRegex = second()
            first() to secondRegex
        } else {
            val firstRegex = first()
            firstRegex to second()
        }
    }

    companion object {
        @JvmStatic
        @Parameterized.Parameters(name = "reverseOrder={0}")
        fun compilationOrders(): List<Array<Boolean>> = listOf(arrayOf(false), arrayOf(true))
    }
}
