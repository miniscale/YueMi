package io.legado.app.ui.widget.number

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class NumberInputStateTest {
    @Test
    fun `integer initial value is clamped without changing valid input`() {
        assertEquals("10", NumberInputState.integer(10, 100, 1, 0).initialText)
        assertEquals("100", NumberInputState.integer(10, 100, 1, 101).initialText)
        assertEquals("42", NumberInputState.integer(10, 100, 1, 42).initialText)
    }

    @Test
    fun `integer increase clamps before integer overflow`() {
        val state = NumberInputState.integer(0, Int.MAX_VALUE, 10, Int.MAX_VALUE - 1)
        assertEquals(Int.MAX_VALUE.toString(), state.increase(state.initialText))
        assertNull(state.increase(Int.MAX_VALUE.toString()))
        assertTrue(state.minimumOnly)
    }

    @Test
    fun `integer decrease clamps before integer underflow`() {
        val state = NumberInputState.integer(Int.MIN_VALUE, 0, 10, Int.MIN_VALUE + 1)
        assertEquals(Int.MIN_VALUE.toString(), state.decrease(state.initialText))
        assertNull(state.decrease(Int.MIN_VALUE.toString()))
        assertFalse(state.minimumOnly)
    }

    @Test
    fun `integer step can cross zero across entire integer domain`() {
        val state = NumberInputState.integer(Int.MIN_VALUE, Int.MAX_VALUE, Int.MAX_VALUE, 0)
        assertEquals("-1", state.increase(Int.MIN_VALUE.toString()))
        assertEquals("0", state.decrease(Int.MAX_VALUE.toString()))
    }

    @Test
    fun `invalid integer text never falls back to a previous value`() {
        val state = NumberInputState.integer(10, Int.MAX_VALUE, 1, 100)
        listOf("", "-", "+", ".", "abc", "12.5", "9", "2147483648", "1e2").forEach {
            assertNull(it, state.valueOrNull(it))
            assertNull(it, state.increase(it))
            assertNull(it, state.decrease(it))
        }
        assertEquals(100, state.valueOrNull("100")!!.intValueExact())
    }

    @Test
    fun `decimal input preserves fractional font size and leading decimal point`() {
        val state = NumberInputState.decimal(0.8f, 160f, 0.1f, 1, 13.6f)
        assertEquals("13.6", state.initialText)
        assertEquals(13.6f, state.valueOrNull(state.initialText)!!.toFloat(), 0f)
        assertEquals(0.8f, state.valueOrNull(".8")!!.toFloat(), 0f)
        assertEquals(0.8f, state.valueOrNull("0,8")!!.toFloat(), 0f)
        assertEquals("13.7", state.increase("13.6"))
    }

    @Test
    fun `decimal precision rejects new excess fractions without truncation`() {
        val state = NumberInputState.decimal(0f, 160f, 0.1f, 1, 13.6f)
        assertNull(state.valueOrNull("13.61"))
        assertNull(state.increase("13.61"))
        assertEquals(13.6f, state.valueOrNull("13.600")!!.toFloat(), 0f)
        assertEquals(13f, state.valueOrNull("13.")!!.toFloat(), 0f)
    }

    @Test
    fun `historical initial precision survives confirm and stepping`() {
        listOf(12.16f to "12.26", 14.592f to "14.692").forEach { (initial, increased) ->
            val state = NumberInputState.decimal(0f, 160f, 0.1f, 1, initial)
            assertEquals(initial, state.valueOrNull(state.initialText)!!.toFloat(), 0f)
            assertEquals(increased, state.increase(state.initialText))
        }
    }

    @Test
    fun `repeated decimal stepping has no binary arithmetic drift`() {
        val state = NumberInputState.decimal(0f, 3f, 0.1f, 1, 1f)
        var text = state.initialText
        repeat(10) { text = state.increase(text)!! }
        assertEquals("2", text)
        repeat(10) { text = state.decrease(text)!! }
        assertEquals("1", text)
    }

    @Test
    fun `decimal steps clamp exactly to configured non aligned bounds`() {
        val state = NumberInputState.decimal(0.8f, 2f, 0.1f, 2, 1.95f)
        assertEquals("2", state.increase("1.95"))
        assertEquals("0.8", state.decrease("0.85"))
        assertNull(state.increase("2"))
        assertNull(state.decrease(".8"))
        assertNull(state.valueOrNull("2.01"))
        assertNull(state.valueOrNull("0.79"))
    }

    @Test
    fun `configured step precision is retained rather than rounded away`() {
        val state = NumberInputState.decimal(0f, 1f, 0.005f, 1, 0.5f)
        assertEquals(3, state.decimalPlaces)
        assertEquals("0.505", state.increase("0.5"))
    }

    @Test
    fun `negative decimals and whitespace paste remain valid`() {
        val state = NumberInputState.decimal(-2f, 2f, 0.1f, 1, -0.8f)
        assertEquals("-0.7", state.increase(" -0.8 "))
        assertEquals("-0.9", state.decrease("-.8"))
        assertEquals(0.8f, state.valueOrNull("+.8")!!.toFloat(), 0f)
    }

    @Test
    fun `decimal empty incomplete non finite and exponent text cannot submit`() {
        val state = NumberInputState.decimal(-10f, 100f, 0.1f, 1, 13.6f)
        listOf("", ".", ",", "-", "-.", "NaN", "Infinity", "1e1", "1.2.3", "1,2.3").forEach {
            assertNull(it, state.valueOrNull(it))
            assertNull(it, state.increase(it))
            assertNull(it, state.decrease(it))
        }
    }

    @Test
    fun `float extremes stay finite and retain their round trip value`() {
        val state = NumberInputState.decimal(0f, Float.MAX_VALUE, Float.MAX_VALUE, 0, 0f)
        val maxText = state.increase("0")!!
        assertEquals(Float.MAX_VALUE, state.valueOrNull(maxText)!!.toFloat(), 0f)
        assertNull(state.increase(maxText))
        val tiny = NumberInputState.decimal(0f, 1f, Float.MIN_VALUE, 1, Float.MIN_VALUE)
        assertEquals(Float.MIN_VALUE, tiny.valueOrNull(tiny.initialText)!!.toFloat(), 0f)
        assertEquals("0", tiny.decrease(tiny.initialText))
    }

    @Test
    fun `invalid integer configuration fails before display`() {
        assertInvalid { NumberInputState.integer(10, 10, 1, 10) }
        assertInvalid { NumberInputState.integer(10, 9, 1, 10) }
        assertInvalid { NumberInputState.integer(0, 10, 0, 1) }
        assertInvalid { NumberInputState.integer(0, 10, -1, 1) }
    }

    @Test
    fun `invalid decimal configuration fails before display`() {
        assertInvalid { NumberInputState.decimal(1f, 1f, 0.1f, 1, 1f) }
        assertInvalid { NumberInputState.decimal(2f, 1f, 0.1f, 1, 1f) }
        assertInvalid { NumberInputState.decimal(0f, 1f, 0f, 1, 1f) }
        assertInvalid { NumberInputState.decimal(0f, 1f, -0.1f, 1, 1f) }
        assertInvalid { NumberInputState.decimal(0f, 1f, 0.1f, -1, 1f) }
        assertInvalid { NumberInputState.decimal(Float.NaN, 1f, 0.1f, 1, 1f) }
        assertInvalid { NumberInputState.decimal(0f, Float.POSITIVE_INFINITY, 0.1f, 1, 1f) }
        assertInvalid { NumberInputState.decimal(0f, 1f, Float.NaN, 1, 1f) }
        assertInvalid { NumberInputState.decimal(0f, 1f, 0.1f, 1, Float.NEGATIVE_INFINITY) }
    }

    private fun assertInvalid(createState: () -> NumberInputState) {
        try {
            createState()
            throw AssertionError("Expected IllegalArgumentException")
        } catch (_: IllegalArgumentException) {
            // Invalid bounds/steps must never create an unusable dialog.
        }
    }
}
