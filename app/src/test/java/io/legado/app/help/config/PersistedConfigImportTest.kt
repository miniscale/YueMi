package io.legado.app.help.config

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class PersistedConfigImportTest {
    private data class Config(val name: String, val revision: Int)

    @Test
    fun replacesFirstMiddleAndLastBeforePersisting() {
        for (name in listOf("A", "C", "E")) {
            val configs = "ABCDE".map { Config(it.toString(), 1) }.toMutableList()
            var disk = emptyList<Config>()
            replaceConfigAndPersist(configs, Config(name, 2), { it.name }) {
                disk = configs.toList()
            }
            assertEquals(5, disk.size)
            assertEquals(Config(name, 2), disk.single { it.name == name })
            assertEquals(disk, configs)
        }
    }

    @Test
    fun appendsToEmptyAndNonEmptyListsExactlyOnce() {
        for (initial in listOf(emptyList(), listOf(Config("A", 1)))) {
            val configs = initial.toMutableList()
            var saves = 0
            replaceConfigAndPersist(configs, Config("new", 2), { it.name }) { saves++ }
            assertEquals(initial.size + 1, configs.size)
            assertEquals(1, saves)
        }
    }

    @Test
    fun failedPersistencePropagatesAndRestoresMemory() {
        for (name in listOf("A", "new")) {
            val original = listOf(Config("A", 1), Config("B", 1))
            val configs = original.toMutableList()
            assertThrows(IllegalStateException::class.java) {
                replaceConfigAndPersist(configs, Config(name, 2), { it.name }) {
                    error("disk full")
                }
            }
            assertEquals(original, configs)
        }
    }
}
