package io.legado.app.ui.debuglog

import android.app.Activity
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Rect
import android.os.SystemClock
import android.view.InputDevice
import android.view.MotionEvent
import android.view.accessibility.AccessibilityNodeInfo
import androidx.compose.ui.platform.AbstractComposeView
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.runner.lifecycle.ActivityLifecycleMonitorRegistry
import androidx.test.runner.lifecycle.Stage
import io.legado.app.R
import io.legado.app.constant.PreferKey
import io.legado.app.ui.about.AboutActivity
import io.legado.app.ui.main.MainActivity
import io.legado.app.utils.defaultSharedPreferences
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/** 用真实窗口验证同一组合跨传统页面、Compose 页面及前后台交接后仍能响应。 */
@RunWith(AndroidJUnit4::class)
class SharedDebugFloatingBallAndroidTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context get() = instrumentation.targetContext
    private val automation get() = instrumentation.uiAutomation

    @Test
    fun sharedBallSurvivesHostTransferAndOpensPanelInCurrentActivity() {
        val preferences = context.defaultSharedPreferences
        val keys = listOf(PreferKey.debugLogFloatingBall, PreferKey.debugFloatingBallPosX, PreferKey.debugFloatingBallPosY)
        val original = keys.associateWith { preferences.all[it] }
        var about: AboutActivity? = null
        var main: MainActivity? = null
        try {
            onMain { DebugFloatingBallManager.hide() }
            assertTrue(preferences.edit()
                .putBoolean(PreferKey.debugLogFloatingBall, true)
                .putInt(PreferKey.debugFloatingBallPosX, 100_000)
                .putInt(PreferKey.debugFloatingBallPosY, 500)
                .commit())
            val mainHost = instrumentation.startActivitySync(Intent(context, MainActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) as MainActivity
            main = mainHost
            onMain { DebugFloatingBallManager.updateFloatingBallState(true) }
            await("主页面必须显示已创建组合的球") { onMain { ball()?.let { it.isShown && it.hasComposition } == true } }
            val shared = onMain { ball()!! }
            val composition = onMain { composition(shared) }
            assertTrue("必须存在实际组合", composition != null)
            screenshot("main-before")
            if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.Q) {
                await("贴边球必须建立系统手势排除区域") { onMain { exclusions(shared).isNotEmpty() } }
                onMain {
                    // 在同一主线程轮次内复现 pause→resume，刻意不留重组或重新布局的机会。
                    val before = exclusions(shared)
                    DebugFloatingBallManager.onActivityPaused(mainHost)
                    assertTrue("暂停后必须同步清空系统手势排除", exclusions(shared).isEmpty())
                    DebugFloatingBallManager.onActivityResumed(mainHost)
                    assertTrue("同宿主直接恢复必须同步恢复手势排除", exclusions(shared).containsAll(before))
                }
            }

            onMain { mainHost.startActivity(Intent(mainHost, AboutActivity::class.java)) }
            await("必须进入真实 Compose 页面") { onMain { resumed<AboutActivity>() != null } }
            val aboutHost = onMain { resumed<AboutActivity>()!! }
            about = aboutHost
            await("新页面必须接管同一个球") {
                onMain { ball() === shared && shared.isShown && shared.rootView === aboutHost.window.decorView }
            }
            onMain {
                assertSame("切换宿主不能重建组合", composition, composition(shared))
            }
            screenshot("about-shared")
            dragBallToCenter()
            screenshot("about-dragged")
            tapBall()
            await("点击必须打开当前 Compose 页面的面板") { onMain { DebugLogPanelDialog.isShowingFor(aboutHost) } }
            onMain { DebugLogPanelDialog.dismiss() }
            await("关闭面板必须恢复同一球和组合") {
                onMain { ball() === shared && shared.isShown && composition(shared) === composition }
            }
            onMain { aboutHost.finish() }
            await("返回传统页面后必须仍使用原球") {
                onMain { resumed<MainActivity>() === mainHost && ball() === shared && shared.isShown }
            }
            onMain { assertSame("旧宿主销毁不能释放已转交的组合", composition, composition(shared)) }
            tapBall()
            await("返回后点击必须打开主页面面板") { onMain { DebugLogPanelDialog.isShowingFor(mainHost) } }
            onMain { DebugLogPanelDialog.dismiss() }
            screenshot("main-returned")

            // 真实 HOME 触发 pause/stop；不能仅手工调用管理器模拟后台。
            android.os.ParcelFileDescriptor.AutoCloseInputStream(automation.executeShellCommand("input keyevent 3"))
                .use { it.readBytes() }
            await("后台球必须脱离页面且不可触摸") { onMain { shared.parent == null && !shared.isShown } }
            onMain { mainHost.startActivity(Intent(mainHost, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_REORDER_TO_FRONT)) }
            await("回到前台必须恢复同一组合") {
                onMain { ball() === shared && shared.isShown && composition(shared) === composition }
            }
            tapBall()
            await("后台恢复后必须仍可交互") { onMain { DebugLogPanelDialog.isShowingFor(mainHost) } }
        } finally {
            onMain {
                DebugLogPanelDialog.dismiss()
                DebugFloatingBallManager.hide()
                about?.takeUnless { it.isDestroyed }?.finish()
                main?.takeUnless { it.isDestroyed }?.finish()
            }
            val editor = preferences.edit()
            original.forEach { (key, value) ->
                when (value) {
                    null -> editor.remove(key)
                    is Boolean -> editor.putBoolean(key, value)
                    is Int -> editor.putInt(key, value)
                }
            }
            assertTrue(editor.commit())
        }
    }

    @androidx.annotation.RequiresApi(android.os.Build.VERSION_CODES.Q)
    private fun exclusions(view: android.view.View): List<Rect> {
        val result = view.systemGestureExclusionRects.map(::Rect).toMutableList()
        if (view is android.view.ViewGroup) {
            for (index in 0 until view.childCount) result.addAll(exclusions(view.getChildAt(index)))
        }
        return result
    }

    private fun ball() = DebugFloatingBallManager::class.java.getDeclaredField("floatingBallView")
        .apply { isAccessible = true }.get(DebugFloatingBallManager) as? AbstractComposeView

    private fun composition(view: AbstractComposeView): Any? = AbstractComposeView::class.java.getDeclaredField("composition")
        .apply { isAccessible = true }.get(view)

    private fun dragBallToCenter() {
        val before = ballBounds()
        val width = onMain { ball()!!.width }
        val height = onMain { ball()!!.height }
        val startX = before.centerX().toFloat()
        val startY = before.centerY().toFloat()
        val targetX = width * 0.5f
        val targetY = height * 0.45f
        val downTime = SystemClock.uptimeMillis()
        for (step in 0..13) {
            val fraction = (step.coerceAtMost(12) / 12f)
            val action = when (step) {
                0 -> MotionEvent.ACTION_DOWN
                13 -> MotionEvent.ACTION_UP
                else -> MotionEvent.ACTION_MOVE
            }
            val event = MotionEvent.obtain(downTime, SystemClock.uptimeMillis(), action,
                startX + (targetX - startX) * fraction,
                startY + (targetY - startY) * fraction, 0)
            event.source = InputDevice.SOURCE_TOUCHSCREEN
            try { assertTrue(automation.injectInputEvent(event, true)) } finally { event.recycle() }
            SystemClock.sleep(20)
        }
        await("切页后的同一球必须仍能拖动并刷新位置") {
            val after = ballBounds()
            kotlin.math.abs(after.centerX() - before.centerX()) > width / 5 &&
                kotlin.math.abs(after.centerX() - targetX) < width / 6
        }
    }

    private fun tapBall() {
        val bounds = ballBounds()
        val downTime = SystemClock.uptimeMillis()
        for (action in listOf(MotionEvent.ACTION_DOWN, MotionEvent.ACTION_UP)) {
            val event = MotionEvent.obtain(downTime, SystemClock.uptimeMillis(), action,
                bounds.centerX().toFloat(), bounds.centerY().toFloat(), 0)
            event.source = InputDevice.SOURCE_TOUCHSCREEN
            try { assertTrue(automation.injectInputEvent(event, true)) } finally { event.recycle() }
        }
        instrumentation.waitForIdleSync()
    }

    private fun ballBounds(): Rect {
        var target: AccessibilityNodeInfo? = null
        fun walk(node: AccessibilityNodeInfo): AccessibilityNodeInfo? {
            if (node.contentDescription?.toString() == context.getString(R.string.debug_log) && node.isVisibleToUser) return node
            for (index in 0 until node.childCount) node.getChild(index)?.let { walk(it)?.let { found -> return found } }
            return null
        }
        await("球必须向无障碍树暴露可见图标") {
            target = automation.rootInActiveWindow?.let(::walk)
            target != null
        }
        val bounds = Rect().also { target!!.getBoundsInScreen(it) }
        // 窗口属性只在主线程读取，测试线程仅使用快照执行无障碍边界计算。
        val (screenWidth, screenHeight) = onMain { ball()!!.rootView.let { it.width to it.height } }
        assertTrue(bounds.intersect(0, 0, screenWidth, screenHeight))
        return bounds
    }

    private inline fun <reified T : Activity> resumed(): T? =
        ActivityLifecycleMonitorRegistry.getInstance().getActivitiesInStage(Stage.RESUMED).filterIsInstance<T>().firstOrNull()

    private fun screenshot(name: String) {
        val image = automation.takeScreenshot() ?: throw AssertionError("无法采集设备画面")
        try {
            File(context.getExternalFilesDir("shared-ball-evidence"), "$name.png").outputStream().use {
                image.compress(Bitmap.CompressFormat.PNG, 100, it)
            }
        } finally { image.recycle() }
    }

    private fun await(message: String, condition: () -> Boolean) {
        val deadline = SystemClock.uptimeMillis() + 10_000
        while (SystemClock.uptimeMillis() < deadline) {
            if (condition()) return
            SystemClock.sleep(50)
        }
        assertTrue(message, condition())
    }

    private fun <T> onMain(block: () -> T): T {
        var result: Result<T>? = null
        instrumentation.runOnMainSync { result = runCatching(block) }
        return result!!.getOrThrow()
    }
}
