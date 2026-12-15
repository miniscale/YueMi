package io.legado.app.service

import java.io.IOException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.test.runTest
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class ExportPublicationTest {
    @get:Rule val dir = TemporaryFolder()

    @Test fun oldFileSurvivesEveryFailure() = runTest {
        for (name in listOf("a.txt", "a.epub", "a-1.epub")) {
            val file = dir.newFile(name).apply { writeText("original") }
            for (phase in 0..3) {
                val error = runCatching {
                    publishFile(file) { temp ->
                        if (phase == 0) throw IOException("open")
                        temp.outputStream().use {
                            it.write(42)
                            if (phase == 1) throw IOException("write")
                        }
                        if (phase == 2) throw IOException("close")
                        throw CancellationException()
                    }
                }.exceptionOrNull()
                assertTrue(if (phase == 3) error is CancellationException else error is IOException)
                assertEquals("original", file.readText())
                assertFalse(dir.root.listFiles()!!.any { it.name.endsWith(".part") })
            }
            publishFile(file) { it.writeText("new") }
            assertEquals("new", file.readText())
        }
    }
}
