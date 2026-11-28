package io.legado.app.ui.config.bubble

import android.accessibilityservice.AccessibilityServiceInfo
import android.app.Activity
import android.content.Intent
import android.content.pm.ActivityInfo
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.Rect
import android.os.Bundle
import android.os.ParcelFileDescriptor
import android.os.SystemClock
import android.view.InputDevice
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityWindowInfo
import androidx.lifecycle.ViewModelProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.runner.lifecycle.ActivityLifecycleMonitorRegistry
import androidx.test.runner.lifecycle.Stage
import io.legado.app.R
import io.legado.app.help.config.BubblePackageManager
import io.legado.app.model.NativeReviewCardTemplate
import io.legado.app.ui.code.CodeEditActivity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.util.UUID

/** Exercises the shipped Compose dialog through its Android accessibility surface. */
@RunWith(AndroidJUnit4::class)
class BubbleManageUiAndroidTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val automation get() = instrumentation.uiAutomation
    private val context get() = instrumentation.targetContext

    @Test
    fun shortLargePortraitKeepsActionsVisibleAndReturnsTemplateToTheDraft() = exercise(landscape = false)

    @Test
    fun shortLargeLandscapeKeepsActionsVisibleAndReturnsTemplateToTheDraft() = exercise(landscape = true)

    private fun exercise(landscape: Boolean) {
        val originalFont = shell("settings get system font_scale").trim()
        val originalSize = Regex("Override size: ([0-9]+x[0-9]+)").find(shell("wm size"))?.groupValues?.get(1)
        val originalFlags = automation.serviceInfo.flags
        val fixtureName = "BubbleUiFixture-${UUID.randomUUID()}"
        val profile = if (landscape) "landscape" else "portrait"
        try {
            automation.serviceInfo = automation.serviceInfo.apply {
                flags = flags or AccessibilityServiceInfo.FLAG_RETRIEVE_INTERACTIVE_WINDOWS or
                    AccessibilityServiceInfo.FLAG_REPORT_VIEW_IDS
            }
            shell("settings put system font_scale 1.5")
            shell("wm size 900x1200")
            val started = instrumentation.startActivitySync(Intent(context, BubbleManageActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) as BubbleManageActivity
            onMain {
                started.requestedOrientation = if (landscape) ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE
                    else ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
            }
            val orientation = if (landscape) Configuration.ORIENTATION_LANDSCAPE else Configuration.ORIENTATION_PORTRAIT
            await("The small-screen/large-font profile must really be active", 10_000) {
                onMain {
                    resumed<BubbleManageActivity>()?.resources?.configuration?.let {
                        it.orientation == orientation && it.fontScale >= 1.45f && it.screenHeightDp <= 450
                    } == true
                }
            }
            clickText(context.getString(R.string.bubble_create_manual))
            val host = onMain { resumed<BubbleManageActivity>()!! }
            val viewModel = onMain { ViewModelProvider(host)[BubbleManageViewModel::class.java] }
            await("The add action must open the real edit dialog") { onMain { viewModel.draft.value != null } }
            val name = awaitNode("The name editor must be visible") { it.isEditable && it.isVisibleToUser }
            tap(name)
            assertTrue(name.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, Bundle().apply {
                putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, fixtureName)
            }))
            await("Typing a name must update the draft") { onMain { viewModel.draft.value?.name == fixtureName } }
            await("The name editor must open the real IME") { imeWindow() != null }
            screenshot("bubble-$profile-keyboard")
            dumpWindows("bubble-$profile-keyboard-windows")
            assertActionVisible(R.string.ok, aboveIme = true)
            assertActionVisible(R.string.cancel, aboveIme = true)
            instrumentation.sendKeyDownUpSync(KeyEvent.KEYCODE_BACK)
            await("The IME must hide without dismissing the draft") { imeWindow() == null }
            assertNotNull(onMain { viewModel.draft.value })
            val colors = listOf(
                R.string.bubble_day_normal to "#13579B",
                R.string.bubble_day_emphasis to "#2468AC",
                R.string.bubble_night_normal to "#3579BD",
                R.string.bubble_night_emphasis to "#468ACE",
            )
            dumpWindows("bubble-$profile-before-colors")
            var scrollCount = 0
            colors.forEachIndexed { index, (label, color) ->
                scrollCount += scrollToText(context.getString(label))
                clickText(context.getString(label))
                val hex = scrollToColorInput()
                tap(hex)
                await("The color input must receive focus") {
                    node { it.isEditable && it.isFocused && it.viewIdResourceName?.endsWith(":id/cpv_hex") == true } != null
                }
                assertTrue(hex.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, Bundle().apply {
                    putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, color.removePrefix("#"))
                }))
                if (imeWindow() != null) {
                    instrumentation.sendKeyDownUpSync(KeyEvent.KEYCODE_BACK)
                    await("The color picker IME must close") { imeWindow() == null }
                }
                click(awaitNode("The color picker must expose its positive action") {
                    it.viewIdResourceName == "android:id/button1" && it.isVisibleToUser
                })
                await("The selected color must return to the same draft") {
                    onMain { viewModel.draft.value?.let(::draftColors)?.get(index) == color }
                }
                assertEquals(fixtureName, onMain { viewModel.draft.value?.name })
            }
            val svg = """<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 100 60"><rect width="100" height="60" rx="8" fill="#13579B"/></svg>"""
            scrollCount += scrollToText(context.getString(R.string.bubble_svg_template_title))
            clickText(context.getString(R.string.bubble_svg_template_title))
            editCodeAndSave(svg)
            await("The SVG editor must return its result to the same draft") {
                onMain { resumed<BubbleManageActivity>() != null && viewModel.draft.value?.svgTemplate == svg }
            }
            val label = context.getString(R.string.native_review_template_title)
            scrollCount += scrollToText(label)
            assertTrue("The form must require scrolling on a short large-font screen", scrollCount > 0)
            assertActionVisible(R.string.ok)
            assertActionVisible(R.string.cancel)
            screenshot("bubble-$profile-template-row")
            clickText(label)
            val template = NativeReviewCardTemplate.Config(godReviewTitle = "界面返回验证").toJson()
            editCodeAndSave(template)
            await("Saving must return the edited template to the same draft") {
                onMain { resumed<BubbleManageActivity>() != null && viewModel.draft.value?.nativeReviewTemplate == template }
            }
            assertEquals(colors.map { it.second }, onMain { draftColors(viewModel.draft.value!!) })
            assertEquals(svg, onMain { viewModel.draft.value?.svgTemplate })
            assertEquals(fixtureName, onMain { viewModel.draft.value?.name })
            assertActionVisible(R.string.ok)
            clickText(context.getString(R.string.ok))
            await("Saving the dialog must close the draft", 10_000) { onMain { viewModel.draft.value == null } }
            val saved = BubblePackageManager.loadEntries().single { it.config.name == fixtureName }
            assertEquals(template, saved.config.nativeReviewTemplate)
            assertEquals(svg, saved.config.svgTemplate)
            assertEquals(colors.map { it.second }, draftColors(saved.config))
            screenshot("bubble-$profile-saved")
            evidence("profile=$profile fontScale=${host.resources.configuration.fontScale} " +
                "heightDp=${host.resources.configuration.screenHeightDp} scrolls=$scrollCount " +
                "keyboardActionsVisible=true templateReturned=true saved=true")
        } catch (failure: Throwable) {
            screenshot("bubble-$profile-failure")
            dumpWindows("bubble-$profile-failure-windows")
            throw failure
        } finally {
            onMain {
                val monitor = ActivityLifecycleMonitorRegistry.getInstance()
                listOf(Stage.RESUMED, Stage.STARTED, Stage.PAUSED, Stage.STOPPED).flatMap {
                    monitor.getActivitiesInStage(it).toList()
                }.distinct().filter { it is BubbleManageActivity || it is CodeEditActivity }.forEach(Activity::finish)
            }
            BubblePackageManager.loadEntries().filter { it.config.name == fixtureName }.forEach(BubblePackageManager::deleteLocal)
            shell("wm size ${originalSize ?: "reset"}")
            if (originalFont == "null" || originalFont.isEmpty()) shell("settings delete system font_scale")
            else shell("settings put system font_scale $originalFont")
            automation.serviceInfo = automation.serviceInfo.apply { flags = originalFlags }
        }
    }

    private fun draftColors(config: BubblePackageManager.Config) = listOf(
        config.dayNormalColor, config.dayEmphasisColor, config.nightNormalColor, config.nightEmphasisColor,
    )

    private fun editCodeAndSave(text: String) {
        await("The row must open the actual code editor") { onMain { resumed<CodeEditActivity>() != null } }
        val editor = awaitNode("The code editor must finish loading") {
            it.isEditable && it.isVisibleToUser && !it.text.isNullOrEmpty()
        }
        assertTrue(editor.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, Bundle().apply {
            putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, text)
        }))
        click(awaitNode("The actual code editor save action must be visible") {
            it.viewIdResourceName == "${context.packageName}:id/menu_save" && it.isVisibleToUser
        })
    }

    private fun scrollToColorInput(): AccessibilityNodeInfo {
        val match: (AccessibilityNodeInfo) -> Boolean = {
            it.isEditable && it.viewIdResourceName?.endsWith(":id/cpv_hex") == true
        }
        awaitNode("The real color picker must create its HEX input", match)
        repeat(12) { count ->
            val hex = node(match) ?: throw AssertionError("The color picker lost its HEX input")
            val bounds = Rect().also(hex::getBoundsInScreen)
            if (hex.isVisibleToUser && !bounds.isEmpty) return hex
            var parent = hex.parent
            while (parent != null && (!parent.isScrollable || !parent.isVisibleToUser)) parent = parent.parent
            val scroll = parent ?: throw AssertionError("The color picker must expose scrolling to its HEX input")
            evidence("color input scroll=$count bounds=$bounds actions=${scroll.actionList}")
            assertTrue("The color picker must scroll its HEX input into view",
                scroll.performAction(AccessibilityNodeInfo.ACTION_SCROLL_FORWARD))
            instrumentation.waitForIdleSync()
            SystemClock.sleep(250)
        }
        throw AssertionError("The color picker HEX input never became visible after scrolling")
    }

    private fun scrollToText(text: String): Int {
        repeat(20) { count ->
            if (node { it.text?.toString() == text && it.isVisibleToUser } != null) return count
            val scroll = awaitNode("The edit form must expose its vertical scrolling container") {
                it.isVisibleToUser && it.isScrollable && !it.isEditable &&
                    it.actionList.any { action -> action.id == AccessibilityNodeInfo.ACTION_SCROLL_FORWARD }
            }
            val bounds = Rect().also(scroll::getBoundsInScreen)
            evidence("scroll target=$text count=$count class=${scroll.className} bounds=$bounds children=${scroll.childCount} actions=${scroll.actionList}")
            swipeUp(bounds)
            instrumentation.waitForIdleSync()
            SystemClock.sleep(350)
            if (count == 0) {
                screenshot("bubble-scroll-after-first-swipe")
                dumpWindows("bubble-scroll-after-first-swipe")
            }
        }
        dumpWindows("bubble-scroll-failure")
        throw AssertionError("The form row never became visible: $text")
    }

    private fun swipeUp(bounds: Rect) {
        val downTime = SystemClock.uptimeMillis()
        val x = bounds.centerX().toFloat()
        val start = bounds.bottom - bounds.height() * 0.15f
        val end = bounds.top + bounds.height() * 0.15f
        fun inject(action: Int, y: Float) {
            val event = MotionEvent.obtain(downTime, SystemClock.uptimeMillis(), action, x, y, 0)
            event.source = InputDevice.SOURCE_TOUCHSCREEN
            assertTrue("A user swipe must reach the dialog", automation.injectInputEvent(event, true))
            event.recycle()
        }
        inject(MotionEvent.ACTION_DOWN, start)
        repeat(10) { step ->
            SystemClock.sleep(25)
            inject(MotionEvent.ACTION_MOVE, start + (end - start) * (step + 1) / 10)
        }
        inject(MotionEvent.ACTION_UP, end)
    }

    private fun assertActionVisible(resource: Int, aboveIme: Boolean = false) {
        val action = awaitNode("Dialog action must remain visible: ${context.getString(resource)}") {
            it.text?.toString().equals(context.getString(resource), ignoreCase = true) && it.isVisibleToUser && it.isEnabled
        }
        val bounds = Rect().also(action::getBoundsInScreen)
        assertTrue("Action must have a visible touch target: $bounds", bounds.width() > 0 && bounds.height() > 0)
        val window = Rect().also { action.window.getBoundsInScreen(it) }
        assertTrue("Action must fit inside the dialog window: action=$bounds window=$window", window.contains(bounds))
        var childBounds = bounds
        var parent = action.parent
        while (parent != null) {
            val ancestor = Rect().also(parent::getBoundsInScreen)
            assertTrue("Action must not be clipped by its parent: child=$childBounds parent=$ancestor", ancestor.contains(childBounds))
            childBounds = ancestor
            parent = parent.parent
        }
        if (aboveIme) {
            val imeBounds = Rect().also { imeWindow()!!.getBoundsInScreen(it) }
            assertTrue("Keyboard must not cover the dialog action: action=$bounds ime=$imeBounds", bounds.bottom <= imeBounds.top)
        }
    }

    private fun clickText(text: String) = click(awaitNode("Visible text must be clickable: $text") {
        it.text?.toString().equals(text, ignoreCase = true) && it.isVisibleToUser
    })

    private fun tap(node: AccessibilityNodeInfo) {
        val bounds = Rect().also(node::getBoundsInScreen)
        assertTrue("The tapped control must have a visible area", !bounds.isEmpty)
        val downTime = SystemClock.uptimeMillis()
        for (action in listOf(MotionEvent.ACTION_DOWN, MotionEvent.ACTION_UP)) {
            val event = MotionEvent.obtain(downTime, SystemClock.uptimeMillis(), action,
                bounds.centerX().toFloat(), bounds.centerY().toFloat(), 0)
            event.source = InputDevice.SOURCE_TOUCHSCREEN
            assertTrue("The user tap must reach the control", automation.injectInputEvent(event, true))
            event.recycle()
        }
        instrumentation.waitForIdleSync()
    }

    private fun click(node: AccessibilityNodeInfo) {
        var candidate: AccessibilityNodeInfo? = node
        while (candidate != null) {
            if (candidate.isClickable && candidate.isEnabled) {
                assertTrue(candidate.performAction(AccessibilityNodeInfo.ACTION_CLICK))
                instrumentation.waitForIdleSync()
                return
            }
            candidate = candidate.parent
        }
        throw AssertionError("No clickable parent for ${node.text}")
    }

    private fun imeWindow() = automation.windows.firstOrNull { it.type == AccessibilityWindowInfo.TYPE_INPUT_METHOD }

    private fun awaitNode(message: String, match: (AccessibilityNodeInfo) -> Boolean): AccessibilityNodeInfo {
        var result: AccessibilityNodeInfo? = null
        await(message) { result = node(match); result != null }
        return result!!
    }

    private fun node(match: (AccessibilityNodeInfo) -> Boolean): AccessibilityNodeInfo? {
        fun walk(parent: AccessibilityNodeInfo): AccessibilityNodeInfo? {
            if (!parent.refresh()) return null
            if (match(parent)) return parent
            for (index in 0 until parent.childCount) parent.getChild(index)?.let { walk(it)?.let { found -> return found } }
            return null
        }
        automation.windows.filter { it.type == AccessibilityWindowInfo.TYPE_APPLICATION }
            .forEach { window ->
                window.root?.takeIf { it.packageName?.toString() == context.packageName }
                    ?.let { walk(it)?.let { found -> return found } }
            }
        return automation.rootInActiveWindow
            ?.takeIf { it.packageName?.toString() == context.packageName }?.let(::walk)
    }

    private fun dumpWindows(name: String) {
        val text = buildString {
            fun walk(node: AccessibilityNodeInfo, depth: Int) {
                val bounds = Rect().also(node::getBoundsInScreen)
                append("  ".repeat(depth)).append(node.className).append(" text=").append(node.text)
                    .append(" desc=").append(node.contentDescription).append(" visible=").append(node.isVisibleToUser)
                    .append(" enabled=").append(node.isEnabled).append(" bounds=").append(bounds)
                    .append(" id=").append(node.viewIdResourceName).append(" focused=").append(node.isFocused)
                    .append(" clickable=").append(node.isClickable).append(" actions=").append(node.actionList).appendLine()
                for (index in 0 until node.childCount) node.getChild(index)?.let { walk(it, depth + 1) }
            }
            automation.windows.forEach { window ->
                append("window type=").append(window.type).append(" active=").append(window.isActive).appendLine()
                window.root?.let { walk(it, 0) }
            }
        }
        File(context.getExternalFilesDir("task4-evidence"), "$name.txt").writeText(text)
    }

    private inline fun <reified T : Activity> resumed(): T? =
        ActivityLifecycleMonitorRegistry.getInstance().getActivitiesInStage(Stage.RESUMED).filterIsInstance<T>().firstOrNull()

    private fun shell(command: String): String = ParcelFileDescriptor.AutoCloseInputStream(automation.executeShellCommand(command))
        .bufferedReader().use { it.readText() }

    private fun screenshot(name: String) {
        val bitmap = automation.takeScreenshot() ?: throw AssertionError("Device screenshot unavailable")
        File(context.getExternalFilesDir("task4-evidence"), "$name.png").outputStream().use {
            bitmap.compress(Bitmap.CompressFormat.PNG, 100, it)
        }
        bitmap.recycle()
    }

    private fun evidence(message: String) {
        File(context.getExternalFilesDir("task4-evidence"), "bubble-ui-metrics.txt").appendText("$message\n")
        instrumentation.sendStatus(0, Bundle().apply { putString("task4Evidence", message) })
    }

    private fun await(message: String, timeoutMs: Long = 5_000, condition: () -> Boolean) {
        val deadline = SystemClock.uptimeMillis() + timeoutMs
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
