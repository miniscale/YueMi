package io.legado.app.help

import android.content.ComponentName
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import io.legado.app.constant.PreferKey
import io.legado.app.ui.welcome.WelcomeActivity
import io.legado.app.utils.defaultSharedPreferences
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith

/** 串行验证真实图标入口切换，结束后精确恢复组件覆盖状态及偏好；不启动桌面或 Activity。 */
@RunWith(AndroidJUnit4::class)
class LauncherIconAndroidTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context = instrumentation.targetContext
    private val packageManager = context.packageManager

    @Test
    fun launcher10To13ResolveExclusivelyAndRestoreOriginalState() {
        assertEquals("仅运行于本轮 debug 目标", "io.legado.app.yuedu.debug", context.packageName)
        if (Build.VERSION.SDK_INT < 26) evidence("UNAVAILABLE sdk=${Build.VERSION.SDK_INT}")
        assumeTrue("产品图标切换仅支持 API 26 及以上", Build.VERSION.SDK_INT >= 26)

        val welcome = ComponentName(context, WelcomeActivity::class.java.name)
        val components = listOf(welcome) + (1..13).map { number ->
            ComponentName(context, "io.legado.app.ui.welcome.Launcher$number")
        }
        val managedComponents = components.toSet()
        val originalStates = components.associateWith { packageManager.getComponentEnabledSetting(it) }
        val preferences = context.defaultSharedPreferences
        val key = PreferKey.launcherIcon
        val keyExisted = preferences.contains(key)
        val originalValue = preferences.getString(key, null)
        val intent = Intent(Intent.ACTION_MAIN)
            .addCategory(Intent.CATEGORY_LAUNCHER)
            .setPackage(context.packageName)
        // debug 依赖可另有桌面入口；记录切换前集合，要求切换不影响这些非受管组件。
        val baselineExtras = packageManager.queryIntentActivities(intent, 0).map {
            ComponentName(it.activityInfo.packageName, it.activityInfo.name)
        }.filterNot { it in managedComponents }.toSet()
        evidence("BEFORE extraComponents=$baselineExtras")
        originalStates.forEach { (component, state) ->
            evidence("BEFORE component=${component.className} raw=$state")
        }
        evidence("BEFORE preferencePresent=$keyExisted value=$originalValue")

        var primaryFailure: Throwable? = null
        try {
            for (number in 10..13) {
                val icon = "launcher$number"
                val selected = components.first { it.className.endsWith(".Launcher$number") }
                // changeIcon 本身不写偏好；这里同步模拟产品选择控件先持久化值的顺序。
                assertTrue("测试选择值写入失败", preferences.edit().putString(key, icon).commit())
                LauncherIconHelp.changeIcon(icon)

                for (component in components) {
                    val raw = packageManager.getComponentEnabledSetting(component)
                    val expected = if (component == selected) {
                        PackageManager.COMPONENT_ENABLED_STATE_ENABLED
                    } else {
                        PackageManager.COMPONENT_ENABLED_STATE_DISABLED
                    }
                    assertEquals("$icon 组件状态: ${component.className}", expected, raw)
                    evidence("$icon component=${component.className} raw=$raw")
                }
                // 不传 disabled 匹配标记；受管入口必须唯一，额外 debug 入口必须与切换前一致。
                val resolved = packageManager.queryIntentActivities(intent, 0).map {
                    ComponentName(it.activityInfo.packageName, it.activityInfo.name)
                }.toSet()
                assertEquals("$icon 受管桌面入口必须唯一", setOf(selected), resolved.intersect(managedComponents))
                val extras = resolved - managedComponents
                assertEquals("$icon 不得改变额外 debug 入口", baselineExtras, extras)
                evidence("$icon EXTRA_UNCHANGED components=$extras")
                val launch = packageManager.resolveActivity(Intent(intent).setComponent(selected), 0)
                val launchComponent = launch?.activityInfo?.let { ComponentName(it.packageName, it.name) }
                assertEquals("$icon launch resolve 必须为已启用组件", selected, launchComponent)
                assertEquals(icon, preferences.getString(key, null))
                evidence("$icon RESOLVED component=${selected.className}")
            }
        } catch (failure: Throwable) {
            primaryFailure = failure
            throw failure
        } finally {
            val restoreFailures = mutableListOf<Throwable>()
            fun restoreStep(block: () -> Unit) {
                try {
                    block()
                } catch (failure: Throwable) {
                    restoreFailures += failure
                }
            }
            // 先恢复原先可用的入口，随后恢复所有原始覆盖值（包括 DEFAULT），不用 changeIcon 猜原状态。
            val restoreOrder = originalStates.entries.sortedBy { (component, state) ->
                if (state == PackageManager.COMPONENT_ENABLED_STATE_ENABLED ||
                    (component == welcome && state == PackageManager.COMPONENT_ENABLED_STATE_DEFAULT)
                ) 0 else 1
            }
            for ((component, state) in restoreOrder) {
                restoreStep {
                    packageManager.setComponentEnabledSetting(component, state, PackageManager.DONT_KILL_APP)
                }
            }
            restoreStep {
                val editor = preferences.edit()
                if (keyExisted) editor.putString(key, originalValue) else editor.remove(key)
                assertTrue("原图标偏好恢复失败", editor.commit())
            }
            for ((component, state) in originalStates) {
                restoreStep {
                    assertEquals(
                        "组件原始覆盖状态恢复失败: ${component.className}",
                        state,
                        packageManager.getComponentEnabledSetting(component),
                    )
                    evidence("RESTORED component=${component.className} raw=$state")
                }
            }
            restoreStep {
                assertEquals("偏好存在性恢复失败", keyExisted, preferences.contains(key))
                assertEquals("偏好原值恢复失败", originalValue, preferences.getString(key, null))
                evidence("RESTORED preferencePresent=$keyExisted value=$originalValue")
            }
            if (restoreFailures.isNotEmpty()) {
                val failure = primaryFailure ?: AssertionError("图标探针未能完整恢复原始状态")
                restoreFailures.forEach { failure.addSuppressed(it) }
                if (primaryFailure == null) throw failure
            }
        }
    }

    private fun evidence(message: String) {
        instrumentation.sendStatus(0, Bundle().apply { putString("launcherProbeEvidence", message) })
    }
}
