package io.legado.app.model

import com.google.gson.JsonParser
import org.junit.Assert.*
import org.junit.Test

class NativeReviewCardTypographyTest {
    @Test
    fun defaultsAreIndependentAndRoundTrip() {
        val config = NativeReviewCardTypography.Config()
        assertEquals(NativeReviewCardTypography.Item.values().toSet(), config.styles.keys)
        assertEquals(0f, config[NativeReviewCardTypography.Item.AUTHOR_SAY_BODY].paragraphSpacingDp, 0f)
        assertEquals(config, NativeReviewCardTypography.parse(config.toJson()))
        assertEquals(NativeReviewCardTypography.fromLegacy(16f, NativeReviewCardTemplate.Config()), config)
        val changed = config.withStyle(NativeReviewCardTypography.Item.AUTHOR_SAY_BODY,
            NativeReviewCardTypography.Style(23f, 1.25f, 12f))
        assertEquals(23f, changed[NativeReviewCardTypography.Item.AUTHOR_SAY_BODY].sizeSp, 0f)
        assertEquals(1.25f, changed[NativeReviewCardTypography.Item.AUTHOR_SAY_BODY].lineSpacingMultiplier, 0f)
        assertEquals(12f, changed[NativeReviewCardTypography.Item.AUTHOR_SAY_BODY].paragraphSpacingDp, 0f)
        assertEquals(0f, changed[NativeReviewCardTypography.Item.CHAPTER_SAY_BODY].paragraphSpacingDp, 0f)
        assertNotEquals(config, changed)
        val mutable = config.styles.toMutableMap()
        val snapshot = NativeReviewCardTypography.Config(mutable)
        mutable[NativeReviewCardTypography.Item.AUTHOR_SAY_BODY] = NativeReviewCardTypography.Style(40f)
        assertEquals(config, snapshot)
    }

    @Test
    fun strictVersionedParserRejectsUnknownDuplicateAndOutOfRange() {
        val invalid = listOf("{}", "{\"v\":2}", "{\"v\":1,\"oops\":0}",
            "{\"v\":1,\"v\":1}", "{\"v\":1} {}", "{\"v\":1,}",
            "{\"v\":1,\"items\":{\"unknown.body\":{}}}",
            "{\"v\":1,\"items\":{\"authorSay.body\":{},\"authorSay.body\":{}}}")
        for (json in invalid) assertNull(json, NativeReviewCardTypography.parse(json))
        // Keep every required item/field present so these cases specifically exercise numeric validation.
        val valid = NativeReviewCardTypography.Config().toJson()
        for (value in listOf("0", "160.00000001", "\"16\"", "null", "true", "[]", "1e100")) {
            val changed = valid.replaceFirst("\"sizeSp\":16.0", "\"sizeSp\":$value")
            assertNotEquals(valid, changed)
            assertNull(value, NativeReviewCardTypography.parse(changed))
        }
        for (value in listOf("0.79999999999", "2.00000000001", "\"1\"", "null")) {
            val changed = valid.replaceFirst("\"lineSpacingMultiplier\":1.0", "\"lineSpacingMultiplier\":$value")
            assertNotEquals(valid, changed)
            assertNull(value, NativeReviewCardTypography.parse(changed))
        }
        assertNull(NativeReviewCardTypography.parse("""{"v":1,"items":{"authorSay.body":{"sizeSp":16,"sizeSp":17}}}"""))
        assertNull(NativeReviewCardTypography.parse("""{"v":1,"items":{"authorSay.body":{"unknown":1}}}"""))
        assertThrows(IllegalArgumentException::class.java) { NativeReviewCardTypography.Style(Float.NaN) }
        assertThrows(IllegalArgumentException::class.java) { NativeReviewCardTypography.Style(16f, Float.POSITIVE_INFINITY) }
    }

    @Test
    fun strictV1MigratesToZeroParagraphSpacingAndV2RequiresTheField() {
        val config = NativeReviewCardTypography.Config().withStyle(
            NativeReviewCardTypography.Item.AUTHOR_SAY_BODY,
            NativeReviewCardTypography.Style(23f, 1.25f, 12f)
        )
        val v2 = config.toJson()
        assertTrue(v2.contains("\"v\":2"))
        assertTrue(v2.contains("\"paragraphSpacingDp\":12.0"))
        val oldRoot = JsonParser.parseString(v2).asJsonObject.apply {
            addProperty("v", 1)
            getAsJsonObject("items").entrySet().forEach { (_, value) ->
                value.asJsonObject.remove("paragraphSpacingDp")
            }
        }
        val v1 = oldRoot.toString()
        val migrated = requireNotNull(NativeReviewCardTypography.parse(v1))
        assertEquals(23f, migrated[NativeReviewCardTypography.Item.AUTHOR_SAY_BODY].sizeSp, 0f)
        assertEquals(1.25f, migrated[NativeReviewCardTypography.Item.AUTHOR_SAY_BODY].lineSpacingMultiplier, 0f)
        assertEquals(0f, migrated[NativeReviewCardTypography.Item.AUTHOR_SAY_BODY].paragraphSpacingDp, 0f)
        assertNull(NativeReviewCardTypography.parse(v2.replaceFirst(",\"paragraphSpacingDp\":0.0", "")))
        val v1WithV2Field = v1.replaceFirst(",\"lineSpacingMultiplier\":1.0", ",\"lineSpacingMultiplier\":1.0,\"paragraphSpacingDp\":1.0")
        assertNull(NativeReviewCardTypography.parse(v1WithV2Field))
    }

    @Test
    fun paragraphSpacingRejectsInvalidDuplicateAndUnknownValues() {
        val valid = NativeReviewCardTypography.Config().toJson()
        for (value in listOf("-0.000001", "96.000001", "\"1\"", "null", "true", "[]", "1e100")) {
            val changed = valid.replaceFirst("\"paragraphSpacingDp\":0.0", "\"paragraphSpacingDp\":$value")
            assertNotEquals(valid, changed)
            assertNull(value, NativeReviewCardTypography.parse(changed))
        }
        val duplicate = valid.replaceFirst(",\"paragraphSpacingDp\":0.0", ",\"paragraphSpacingDp\":0.0,\"paragraphSpacingDp\":1.0")
        assertNull(NativeReviewCardTypography.parse(duplicate))
        val unknown = valid.replaceFirst("\"paragraphSpacingDp\":0.0", "\"paragraphSpacingDp\":0.0,\"unknown\":1")
        assertNull(NativeReviewCardTypography.parse(unknown))
        assertThrows(IllegalArgumentException::class.java) {
            NativeReviewCardTypography.Style(16f, 1f, -0.01f)
        }
        assertThrows(IllegalArgumentException::class.java) {
            NativeReviewCardTypography.Style(16f, 1f, 96.01f)
        }
    }

    @Test
    fun legacyMaterializationLeavesParagraphSpacingAtZero() {
        val config = NativeReviewCardTypography.fromLegacy(20f, NativeReviewCardTemplate.Config())
        assertTrue(config.styles.values.all { it.paragraphSpacingDp == 0f })
    }

    @Test
    fun versionsAreStrictAndIndependentOfObjectFieldOrder() {
        val config = NativeReviewCardTypography.Config()
        val objectValue = JsonParser.parseString(config.toJson()).asJsonObject
        val items = objectValue.get("items")
        assertEquals(config, NativeReviewCardTypography.parse("""{"items":$items,"v":2}"""))
        for (version in listOf("0", "3", "2.0", "null", "\"2\"", "true")) {
            assertNull(version, NativeReviewCardTypography.parse("""{"items":$items,"v":$version}"""))
        }
        for (item in NativeReviewCardTypography.Item.values()) {
            val changed = config.withStyle(item, config[item].copy(paragraphSpacingDp = 96f))
            assertEquals(changed, NativeReviewCardTypography.parse(changed.toJson()))
            assertEquals(1, changed.styles.count { it.value.paragraphSpacingDp == 96f })
        }
    }

    @Test
    fun legacyTemplateScalesAreMaterializedPerItem() {
        val config = NativeReviewCardTypography.fromLegacy(20f,
            NativeReviewCardTemplate.Config(bodyTextScale = 1.2f, titleTextScale = 1.1f, detailTextScale = .8f))
        assertEquals(24f, config[NativeReviewCardTypography.Item.AUTHOR_SAY_BODY].sizeSp, .0001f)
        assertEquals(26.4f, config[NativeReviewCardTypography.Item.AUTHOR_SAY_TITLE].sizeSp, .0001f)
        assertEquals(24f, config[NativeReviewCardTypography.Item.AUTHOR_SAY_GROUP_NUMBER].sizeSp, .0001f)
        assertEquals(19.2f, config[NativeReviewCardTypography.Item.CHAPTER_SAY_TIME].sizeSp, .0001f)
        val maximum = NativeReviewCardTypography.fromLegacy(40f,
            NativeReviewCardTemplate.Config(bodyTextScale = 2f, titleTextScale = 2f, detailTextScale = 2f))
        assertEquals(160f, maximum[NativeReviewCardTypography.Item.AUTHOR_SAY_TITLE].sizeSp, 0f)
        val minimum = NativeReviewCardTypography.fromLegacy(10f,
            NativeReviewCardTemplate.Config(bodyTextScale = .5f, titleTextScale = .5f, detailTextScale = .5f))
        assertEquals(2.5f, minimum[NativeReviewCardTypography.Item.CHAPTER_SAY_TIME].sizeSp, 0f)
    }
}
