package io.legado.app.data.entities

import com.google.gson.JsonParser
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.LocalDate

class BookReadConfigConvertersTest {
    private val converters = Book.Converters()

    @Test
    fun `real converter round trips leap date and reading audio settings`() {
        val config = Book.ReadConfig(
            reverseToc = true,
            pageAnim = 2,
            useReplaceRule = false,
            ttsEngine = "engine<&>",
            readSimulating = true,
            startDate = LocalDate.of(2024, 2, 29),
            startChapter = 12,
            dailyChapters = 5,
            openCredits = 15,
            closeCredits = 30,
            playMode = 2,
            playSpeed = 1.5f,
        )

        val json = converters.readConfigToString(config)
        val date = JsonParser.parseString(json).asJsonObject.getAsJsonObject("startDate")
        assertEquals(JsonParser.parseString("""{"year":2024,"month":2,"day":29}"""), date)
        assertEquals(config, converters.stringToReadConfig(json))
    }

    @Test
    fun `legacy date object survives reading and rewriting`() {
        val legacy = """
            {
                "startDate":{"day":29,"month":2,"year":2000,"extra":{"ignored":true}},
                "startChapter":7,"playSpeed":1.25,"openCredits":9
            }
        """.trimIndent()

        val config = requireNotNull(converters.stringToReadConfig(legacy))
        assertEquals(LocalDate.of(2000, 2, 29), config.startDate)
        assertEquals(7, config.startChapter)
        assertEquals(1.25f, config.playSpeed, 0f)
        assertEquals(9, config.openCredits)
        assertEquals(config, converters.stringToReadConfig(converters.readConfigToString(config)))
    }

    @Test
    fun `config without a date round trips and omits null date field`() {
        val config = Book.ReadConfig(playMode = 1, playSpeed = 1.75f)

        val json = converters.readConfigToString(config)
        assertFalse(JsonParser.parseString(json).asJsonObject.has("startDate"))
        assertEquals(config, converters.stringToReadConfig(json))
        assertEquals(Book.ReadConfig(), converters.stringToReadConfig("{}"))
        assertEquals(
            config,
            converters.stringToReadConfig("""{"startDate":null,"playMode":1,"playSpeed":1.75}"""),
        )
    }

    @Test
    fun `null config and null or empty input keep nullable converter contract`() {
        assertEquals("null", converters.readConfigToString(null))
        assertNull(converters.stringToReadConfig(null))
        assertNull(converters.stringToReadConfig("null"))
        assertNull(converters.stringToReadConfig(""))
    }

    @Test
    fun `invalid or incomplete dates fail through getOrNull`() {
        val invalidDates = listOf(
            """{"year":2023,"month":2,"day":29}""",
            """{"year":1900,"month":2,"day":29}""",
            """{"year":2024,"month":13,"day":1}""",
            """{"year":2024,"month":1,"day":0}""",
            """{"year":2024,"month":2}""",
            "{}",
            "[]",
            "\"2024-02-29\"",
        )

        invalidDates.forEach { date ->
            assertNull(date, converters.stringToReadConfig("""{"startDate":$date}"""))
        }
        assertNull(converters.stringToReadConfig("{broken"))
    }
}
