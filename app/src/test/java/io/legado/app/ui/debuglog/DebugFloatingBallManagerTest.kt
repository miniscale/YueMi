package io.legado.app.ui.debuglog

import android.app.Activity
import android.content.Context
import android.content.SharedPreferences
import android.view.View
import android.view.ViewGroup
import androidx.appcompat.app.AppCompatActivity
import androidx.compose.ui.platform.ComposeView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.ViewModelStoreOwner
import androidx.preference.PreferenceManager
import io.legado.app.constant.AppLog
import io.legado.app.data.repository.debug.DebugEventCenter
import io.legado.app.data.repository.debug.FlowLogRecorder
import io.legado.app.data.repository.debug.RssExecutionRecorder
import io.legado.app.help.LifecycleHelp
import io.legado.app.help.config.AppConfig
import io.legado.app.model.debug.RssExecutionStep
import io.mockk.Runs
import io.mockk.every
import io.mockk.just
import io.mockk.mockk
import io.mockk.mockkObject
import io.mockk.mockkStatic
import io.mockk.unmockkAll
import io.mockk.unmockkObject
import io.mockk.verify
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import splitties.init.appCtx

class DebugFloatingBallManagerTest {
    @Before
    fun setUp() {
        val context = mockk<Context>(relaxed = true)
        val preferences = mockk<SharedPreferences>(relaxed = true)
        mockkStatic("splitties.init.AppCtxKt")
        every { appCtx } returns context
        mockkStatic(PreferenceManager::class)
        every { PreferenceManager.getDefaultSharedPreferences(context) } returns preferences
        every { preferences.getBoolean(any(), any()) } answers { secondArg() }
        every { preferences.getString(any(), any()) } answers { secondArg() }
        every { preferences.getInt(any(), any()) } answers { secondArg() }
        mockkObject(AppConfig, DebugLogPanelDialog)
        every { AppConfig.debugLogFloatingBall } returns true
        every { DebugLogPanelDialog.isShowingFor(any()) } returns false
    }

    @After
    fun tearDown() {
        DebugFloatingBallManager.hide()
        field("currentActivity").set(DebugFloatingBallManager, null)
        field("attachedActivity").set(DebugFloatingBallManager, null)
        unmockkAll()
    }

    @Test
    fun `switching hosts synchronously reparents the same ball without disposing or posting`() {
        val old = mockk<Activity>(relaxed = true)
        val next = mockk<Activity>(relaxed = true)
        val oldRoot = mockk<ViewGroup>(relaxed = true)
        val newRoot = mockk<ViewGroup>(relaxed = true)
        val view = installBall(old, oldRoot)
        every { next.window.decorView } returns newRoot
        every { oldRoot.removeView(view) } answers { every { view.parent } returns null }
        every { newRoot.addView(view, any<ViewGroup.LayoutParams>()) } answers {
            every { view.parent } returns newRoot
        }

        DebugFloatingBallManager.onActivityPaused(old)
        verify(exactly = 0) { view.visibility = View.INVISIBLE }
        DebugFloatingBallManager.onActivityResumed(next)
        DebugFloatingBallManager.onActivityStopped(old)
        DebugFloatingBallManager.onActivityDestroyed(old)

        assertSame(view, field("floatingBallView").get(DebugFloatingBallManager))
        assertSame(next, field("currentActivity").get(DebugFloatingBallManager))
        verify(exactly = 1) { oldRoot.removeView(view) }
        verify(exactly = 1) { newRoot.addView(view, any<ViewGroup.LayoutParams>()) }
        verify(exactly = 0) { view.disposeComposition() }
        verify(exactly = 0) { newRoot.post(any()) }
    }

    @Test
    fun `background stop detaches but keeps the one composition for return`() {
        val activity = mockk<Activity>(relaxed = true)
        val root = mockk<ViewGroup>(relaxed = true)
        val view = installBall(activity, root)
        DebugFloatingBallManager.onActivityPaused(activity)
        assertNull(field("currentActivity").get(DebugFloatingBallManager))
        verify(exactly = 1) { view.isEnabled = false }
        DebugFloatingBallManager.openPanel()
        verify(exactly = 0) { DebugLogPanelDialog.show(any()) }
        DebugFloatingBallManager.onActivityStopped(activity)
        assertNull(field("attachedActivity").get(DebugFloatingBallManager))
        assertSame(view, field("floatingBallView").get(DebugFloatingBallManager))
        verify(exactly = 1) { root.removeView(view) }
        verify(exactly = 0) { view.disposeComposition() }
    }

    @Test
    fun `panel suspension preserves composition while close disposes it`() {
        val activity = mockk<Activity>(relaxed = true)
        val root = mockk<ViewGroup>(relaxed = true)
        val view = installBall(activity, root)
        DebugFloatingBallManager.suspendForPanel()
        verify(exactly = 0) { view.disposeComposition() }
        assertSame(view, field("floatingBallView").get(DebugFloatingBallManager))
        DebugFloatingBallManager.hide()
        verify(exactly = 1) { view.disposeComposition() }
        assertNull(field("floatingBallView").get(DebugFloatingBallManager))
    }

    @Test
    fun `resume while panel visible does not mount ball`() {
        val activity = mockk<Activity>(relaxed = true)
        every { DebugLogPanelDialog.isShowingFor(activity) } returns true
        DebugFloatingBallManager.onActivityResumed(activity)
        assertNull(field("floatingBallView").get(DebugFloatingBallManager))
    }

    @Test
    fun `click resolves current host rather than the first activity`() {
        val old = mockk<Activity>(relaxed = true)
        val current = mockk<Activity>(relaxed = true)
        installBall(old, mockk(relaxed = true))
        field("currentActivity").set(DebugFloatingBallManager, current)
        every { DebugLogPanelDialog.show(current) } answers {
            every { DebugLogPanelDialog.isShowingFor(current) } returns true
        }
        DebugFloatingBallManager.openPanel()
        verify(exactly = 1) { DebugLogPanelDialog.show(current) }
        verify(exactly = 0) { DebugLogPanelDialog.show(old) }
    }

    @Test
    fun `disable clears recorders and releases shared view`() {
        val view = installBall(mockk(relaxed = true), mockk(relaxed = true))
        mockkObject(FlowLogRecorder, RssExecutionRecorder, DebugEventCenter)
        every { FlowLogRecorder.clear() } just Runs
        every { RssExecutionRecorder.clear() } just Runs
        every { DebugEventCenter.clearSync() } just Runs
        DebugFloatingBallManager.updateFloatingBallState(false)
        verify { FlowLogRecorder.clear(); RssExecutionRecorder.clear(); DebugEventCenter.clearSync() }
        verify(exactly = 1) { view.disposeComposition() }
    }

    @Test
    fun `panel dismiss releases its own composition and viewmodel store`() {
        unmockkObject(DebugLogPanelDialog)
        val activity = mockk<Activity>(relaxed = true)
        val view = mockk<ComposeView>(relaxed = true)
        val parent = mockk<ViewGroup>(relaxed = true)
        val store = mockk<ViewModelStore>(relaxed = true)
        val owner = mockk<ViewModelStoreOwner>()
        every { owner.viewModelStore } returns store
        every { view.parent } returns parent
        panelField("dialogView").set(DebugLogPanelDialog, view)
        panelField("panelOwner").set(DebugLogPanelDialog, owner)
        panelField("isShowing").set(DebugLogPanelDialog, true)
        panelField("currentActivity").set(DebugLogPanelDialog, activity)
        DebugLogPanelDialog.dismiss()
        verify(exactly = 1) { parent.removeView(view) }
        verify(exactly = 1) { view.disposeComposition() }
        verify(exactly = 1) { store.clear() }
    }

    @Test
    fun `enabling in background does not use last paused activity`() {
        val activity = mockk<AppCompatActivity>(relaxed = true)
        val lifecycle = mockk<Lifecycle>()
        every { activity.lifecycle } returns lifecycle
        every { lifecycle.currentState } returns Lifecycle.State.STARTED
        mockkObject(LifecycleHelp)
        every { LifecycleHelp.getCurrentActivity() } returns activity
        DebugFloatingBallManager.updateFloatingBallState(true)
        assertNull(field("floatingBallView").get(DebugFloatingBallManager))
        assertNull(field("currentActivity").get(DebugFloatingBallManager))
    }

    @Test
    fun `hide disposes composition even when removing view fails`() {
        val root = mockk<ViewGroup>(relaxed = true)
        val view = installBall(mockk(relaxed = true), root)
        every { root.removeView(view) } throws IllegalStateException("detach failed")
        mockkObject(AppLog)
        every { AppLog.putReaderDebug(any()) } just Runs
        DebugFloatingBallManager.hide()
        verify(exactly = 1) { view.disposeComposition() }
        assertNull(field("floatingBallView").get(DebugFloatingBallManager))
    }

    @Test
    fun `disabling clears rss records and replay snapshots`() {
        mockkObject(FlowLogRecorder, RssExecutionRecorder, DebugEventCenter)
        every { FlowLogRecorder.clear() } just Runs
        every { DebugEventCenter.clearSync() } just Runs
        every { RssExecutionRecorder.isEnabled } returns true
        RssExecutionRecorder.clear()
        val session = RssExecutionRecorder.startSession("https://source", "source")
        session.success(RssExecutionStep.PARSE_LIST)
        session.ruleSuccess(RssExecutionStep.PARSE_RULE_TITLE, output = "title")
        DebugFloatingBallManager.updateFloatingBallState(false)
        assertTrue(RssExecutionRecorder.getCurrentRecords().isEmpty())
        assertTrue(RssExecutionRecorder.getCurrentRuleRecords().isEmpty())
        assertEquals(Unit, RssExecutionRecorder.recordsFlow.replayCache.single())
        assertEquals(Unit, RssExecutionRecorder.ruleRecordsFlow.replayCache.single())
    }

    private fun installBall(activity: Activity, root: ViewGroup): ComposeView {
        val view = mockk<ComposeView>(relaxed = true)
        every { view.parent } returns root
        every { activity.window.decorView } returns root
        field("floatingBallView").set(DebugFloatingBallManager, view)
        field("currentActivity").set(DebugFloatingBallManager, activity)
        field("attachedActivity").set(DebugFloatingBallManager, activity)
        field("isShowing").set(DebugFloatingBallManager, true)
        return view
    }

    private fun field(name: String) = DebugFloatingBallManager.javaClass.getDeclaredField(name).apply {
        isAccessible = true
    }

    private fun panelField(name: String) = DebugLogPanelDialog.javaClass.getDeclaredField(name).apply {
        isAccessible = true
    }
}
