package io.legado.app.help.config

import android.content.Context
import android.content.ContextWrapper
import android.content.SharedPreferences
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import io.legado.app.utils.GSON
import io.legado.app.utils.defaultSharedPreferences
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.util.UUID

/** 使用隔离的偏好验证历史重复身份迁移，不修改用户当前配置。 */
@RunWith(AndroidJUnit4::class)
class NavigationBarIdentityAndroidTest {
    @Test
    fun duplicateIdsArePersistedOnceAndKeepBothActiveModesAndAssets() = withPreferences { context ->
        val id = "custom_${UUID.randomUUID()}"
        val source = NavigationBarConfig(
            id = id,
            name = "original",
            isNight = false,
            icons = mapOf("home_normal" to "/preserved/icon.png"),
        )
        val night = source.copy(name = "night", isNight = true)
        val duplicate = source.copy(name = "duplicate")
        context.defaultSharedPreferences.edit()
            .putString("customNavBarConfigs", GSON.toJson(listOf(source, night, duplicate)))
            .putString("activeDayNavBarId", id)
            .putString("activeNightNavBarId", id)
            .commit()

        val loaded = NavigationBarConfig.loadConfigs(context)
        val custom = loaded.filterNot { it.isBuiltin }
        assertEquals(3, custom.size)
        assertEquals(loaded.size, loaded.map { it.id }.toSet().size)
        assertEquals(id, custom[0].id)
        assertNotEquals(id, custom[1].id)
        assertNotEquals(id, custom[2].id)
        assertEquals(custom[0].id, NavigationBarConfig.activeId(context, false))
        assertEquals(custom[1].id, NavigationBarConfig.activeId(context, true))
        assertTrue(custom.all { it.icons == source.icons })
        val reloaded = NavigationBarConfig.loadConfigs(context)
        assertEquals(loaded.map { it.id }, reloaded.map { it.id })
        val persisted = GSON.fromJson(
            context.defaultSharedPreferences.getString("customNavBarConfigs", null),
            Array<NavigationBarConfig>::class.java,
        )
        assertEquals(custom.map { it.id }, persisted.map { it.id })
    }

    @Test
    fun legacyObjectDuplicatesKeepAllConfigsAndPreserveFirstIdentity() = withPreferences { context ->
        val id = "legacy_${UUID.randomUUID()}"
        val source = NavigationBarConfig(id, "first", false)
        context.defaultSharedPreferences.edit()
            .putString("customNavBarConfigs", source.toJson() + source.copy(name = "second").toJson())
            .commit()
        val custom = NavigationBarConfig.loadConfigs(context).filterNot { it.isBuiltin }
        assertEquals(listOf("first", "second"), custom.map { it.name })
        assertEquals(id, custom.first().id)
        assertNotEquals(custom[0].id, custom[1].id)
        assertEquals(custom.map { it.id }, NavigationBarConfig.loadConfigs(context)
            .filterNot { it.isBuiltin }.map { it.id })
    }

    private fun withPreferences(block: (Context) -> Unit) {
        val base = InstrumentationRegistry.getInstrumentation().targetContext
        val prefsName = "navbar-regression-${UUID.randomUUID()}"
        val context = object : ContextWrapper(base) {
            override fun getSharedPreferences(name: String?, mode: Int): SharedPreferences =
                base.getSharedPreferences(prefsName, mode)
        }
        try {
            block(context)
        } finally {
            context.defaultSharedPreferences.edit().clear().commit()
        }
    }
}
