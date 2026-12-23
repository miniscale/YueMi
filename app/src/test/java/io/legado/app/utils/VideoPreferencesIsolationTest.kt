package io.legado.app.utils

import android.content.Context
import android.content.ContextWrapper
import android.content.SharedPreferences
import android.content.res.Configuration
import android.content.res.Resources
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertThrows
import org.junit.Test
import java.io.File

class VideoPreferencesIsolationTest {
    /** 模拟 ContextImpl 的目录字段，不执行 Android 桩构造器。 */
    class PreferencesContext(base: Context) : ContextWrapper(base) {
        @JvmField var mPreferencesDir: File? = null
    }

    @Test
    fun `backup preferences use an isolated context and restore its directory`() {
        val app = mockk<Context>()
        val isolated = mockk<PreferencesContext>()
        val resources = mockk<Resources>()
        val configuration = mockk<Configuration>()
        val preferences = mockk<SharedPreferences>()
        val original = File("normal")
        isolated.mPreferencesDir = original
        every { app.resources } returns resources
        every { resources.configuration } returns configuration
        every { app.createConfigurationContext(configuration) } returns isolated
        every { isolated.getSharedPreferences("videoConfig", Context.MODE_PRIVATE) } answers {
            assertEquals(File("backup"), isolated.mPreferencesDir)
            preferences
        }

        assertSame(preferences, app.getSharedPreferences("backup", "videoConfig"))
        assertEquals(original, isolated.mPreferencesDir)
        verify(exactly = 0) { app.getSharedPreferences(any<String>(), Context.MODE_PRIVATE) }
    }

    @Test
    fun `failed backup access restores the isolated directory without fallback to app context`() {
        val app = mockk<Context>()
        val isolated = mockk<PreferencesContext>()
        val resources = mockk<Resources>()
        val configuration = mockk<Configuration>()
        val original = File("normal")
        isolated.mPreferencesDir = original
        every { app.resources } returns resources
        every { resources.configuration } returns configuration
        every { app.createConfigurationContext(configuration) } returns isolated
        every { isolated.getSharedPreferences("videoConfig", Context.MODE_PRIVATE) } throws
            IllegalStateException("storage unavailable")

        assertThrows(IllegalStateException::class.java) {
            app.getSharedPreferences("backup", "videoConfig")
        }
        assertEquals(original, isolated.mPreferencesDir)
        verify(exactly = 0) { app.getSharedPreferences(any<String>(), Context.MODE_PRIVATE) }
    }
}
