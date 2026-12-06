package io.legado.app.help.config

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import java.io.IOException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test
import org.junit.runner.RunWith

/** 使用真实 Android 文件系统验证默认同目录发布器，独立于 Windows JVM 适配器。 */
@RunWith(AndroidJUnit4::class)
class ReadConfigFileStoreAndroidTest {
    @Test
    fun defaultPublisherReplacesExistingPairAndRestoresFailedPublication() {
        val root = InstrumentationRegistry.getInstrumentation().targetContext.cacheDir
        val directory = File(root, "read-config-store-${System.nanoTime()}")
        check(directory.mkdir())
        try {
            val read = File(directory, "readConfig.json")
            val share = File(directory, "shareReadConfig.json")
            read.writeText("old-read")
            share.writeText("old-share")
            ReadConfigFileStore(directory).save("new-read", "new-share")
            assertEquals("new-read", read.readText())
            assertEquals("new-share", share.readText())
            val failing = ReadConfigFileStore(directory) { phase ->
                if (phase == "firstPublished") throw IOException("Injected publication failure")
            }
            assertThrows(IOException::class.java) { failing.save("failed-read", "failed-share") }
            ReadConfigFileStore(directory).recover()
            assertEquals("new-read", read.readText())
            assertEquals("new-share", share.readText())
        } finally {
            directory.deleteRecursively()
        }
    }
}
