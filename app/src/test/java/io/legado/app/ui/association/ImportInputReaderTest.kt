package io.legado.app.ui.association

import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

class ImportInputReaderTest {
    @Test
    fun `URL后缀与URI递归读取后保留数组顺序`() = runTest {
        val calls = mutableListOf<Pair<String, Boolean>>()
        val reader = ImportInputReader(
            readUrl = { url, withoutUa ->
                calls.add(url to withoutUa)
                "content://rules"
            },
            readUri = { "[one,two]" },
            wrongFormat = { IllegalArgumentException("format") },
        )
        val result = reader.read("https://example.org/rules#requestWithoutUA",
            parseObject = { listOf(it) }, parseArray = { listOf("one", "two") })
        assertEquals(listOf("one", "two"), result)
        assertEquals(listOf("https://example.org/rules" to true), calls)
    }

    @Test
    fun `字典按名称查重且TTS按ID与版本决定默认选择`() {
        val dict = io.legado.app.data.entities.DictRule(name = "same", urlRule = "new")
        val oldDict = dict.copy(urlRule = "old")
        assertFalse(dictImportCandidate(dict) { name ->
            assertEquals("same", name)
            oldDict
        }.selected)
        val tts = io.legado.app.data.entities.HttpTTS(id = 7, name = "renamed", lastUpdateTime = 20)
        for (version in listOf(10L, 20L, 30L)) {
            val candidate = ttsImportCandidate(tts) { id ->
                assertEquals(7L, id)
                tts.copy(name = "old name", lastUpdateTime = version)
            }
            assertEquals(version < 20L, candidate.selected)
        }
        assertEquals(true, ttsImportCandidate(tts) { null }.selected)
        assertEquals(true, dictImportCandidate(dict) { null }.selected)
    }

    @Test
    fun `对象与数组分派且格式错误保留异常`() = runTest {
        val reader = ImportInputReader({ _, _ -> error("unexpected network") },
            { error("unexpected uri") }, { IllegalArgumentException("format") })
        assertEquals(listOf("object"), reader.read("{}", { listOf("object") }, { emptyList<String>() }))
        assertEquals(listOf("a", "a"), reader.read("[]", { emptyList<String>() }, { listOf("a", "a") }))
        try {
            reader.read("invalid", { emptyList<String>() }, { emptyList<String>() })
            org.junit.Assert.fail("必须拒绝格式错误")
        } catch (e: IllegalArgumentException) {
            assertEquals("format", e.message)
        }
    }

    @Test
    fun `普通URL保留UA且文件URI沿用相同解析入口`() = runTest {
        val calls = mutableListOf<Pair<String, Boolean>>()
        val uris = mutableListOf<String>()
        val reader = ImportInputReader(
            readUrl = { url, withoutUa -> calls.add(url to withoutUa); "{}" },
            readUri = { uri -> uris.add(uri); "{}" },
            wrongFormat = { IllegalArgumentException("format") },
        )
        assertEquals(listOf("ok"), reader.read("https://example.org/rules", { listOf("ok") }, { emptyList<String>() }))
        assertEquals(listOf("https://example.org/rules" to false), calls)
        assertEquals(listOf("ok"), reader.read("file:///rules.json", { listOf("ok") }, { emptyList<String>() }))
        assertEquals(listOf("file:///rules.json"), uris)
    }

    @Test
    fun `候选条目选择和编辑不会改变已有数据`() {
        val candidate = ImportCandidate("new", "old", false)
        candidate.selected = true
        candidate.source = "edited"
        assertEquals("old", candidate.existing)
        assertEquals("edited", candidate.source)
        assertFalse(ImportCandidate("same", "same", false).selected)
    }
}
