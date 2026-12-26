package io.legado.app.model

import android.content.Context
import android.content.SharedPreferences
import androidx.preference.PreferenceManager
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkStatic
import io.mockk.unmockkStatic
import org.junit.After
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import splitties.init.appCtx
import java.io.File

class ImageProviderGifFileCacheTest {
    @get:Rule val temporaryFolder = TemporaryFolder()

    @Before
    fun setUp() {
        // ImageProvider 首次加载还会读取位图缓存大小，单独运行时不能依赖其他测试先初始化它。
        val context = mockk<Context>(relaxed = true)
        val preferences = mockk<SharedPreferences>(relaxed = true)
        mockkStatic("splitties.init.AppCtxKt")
        every { appCtx } returns context
        mockkStatic(PreferenceManager::class)
        every { PreferenceManager.getDefaultSharedPreferences(context) } returns preferences
        every { preferences.getInt(any(), any()) } answers { secondArg() }
    }

    @After
    fun tearDown() {
        unmockkStatic(PreferenceManager::class)
        unmockkStatic("splitties.init.AppCtxKt")
    }

    @Test
    fun `old gif entries are evicted after cache reaches its bound`() {
        val firstGif = temporaryFolder.newFile("first.gif").apply { writeBytes("GIF89a".toByteArray()) }
        assertTrue(ImageProvider.isGifFile(firstGif))

        repeat(512) { index ->
            val file = File(temporaryFolder.root, "image-$index.jpg")
            file.writeBytes(byteArrayOf(0, 1, 2, 3, 4, 5))
            assertFalse(ImageProvider.isGifFile(file))
        }

        firstGif.writeBytes(byteArrayOf(0, 1, 2, 3, 4, 5))
        assertFalse("evicted paths must be checked against the current file", ImageProvider.isGifFile(firstGif))
    }
}
