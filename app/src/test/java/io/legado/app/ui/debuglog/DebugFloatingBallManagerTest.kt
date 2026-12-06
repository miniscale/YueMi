package io.legado.app.ui.debuglog

import android.app.Activity
import android.content.Context
import android.content.SharedPreferences
import android.view.ViewGroup
import androidx.compose.ui.platform.ComposeView
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.ViewModelStoreOwner
import androidx.preference.PreferenceManager
import io.legado.app.constant.PreferKey
import io.legado.app.data.repository.debug.DebugEventCenter
import io.legado.app.data.repository.debug.FlowLogRecorder
import io.legado.app.data.repository.debug.RssExecutionRecorder
import io.legado.app.help.LifecycleHelp
import io.legado.app.help.config.AppConfig
import io.legado.app.model.debug.RssExecutionStep
import io.legado.app.utils.getPrefInt
import io.mockk.Runs
import io.mockk.every
import io.mockk.just
import io.mockk.mockk
import io.mockk.mockkObject
import io.mockk.mockkStatic
import io.mockk.unmockkAll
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
    private var managerState = emptyMap<String, Any?>()
    private var panelState = emptyMap<String, Any?>()
    private var retainedState = emptyMap<Activity, ComposeView>()

    @Suppress("UNCHECKED_CAST")
    private fun retainedViews() = field("retainedViews").get(DebugFloatingBallManager) as MutableMap<Activity, ComposeView>

    @Before
    fun setUp() {
        managerState = listOf("currentActivity", "isShowing", "isAttaching", "floatingBallView",
            "showToken", "pendingRoot", "pendingShow", "hasLoggedShow")
            .associateWith { field(it).get(DebugFloatingBallManager) }
        panelState = listOf("currentActivity", "isShowing", "dialogView", "panelOwner",
            "hasLoggedShow", "hasLoggedDismiss")
            .associateWith { panelField(it).get(DebugLogPanelDialog) }
        retainedState = retainedViews().toMap()
        retainedViews().clear()
        mockkObject(DebugFloatingBallManager, FlowLogRecorder, DebugEventCenter, RssExecutionRecorder)
        every { DebugFloatingBallManager.hide() } just Runs
        every { FlowLogRecorder.clear() } just Runs
        every { DebugEventCenter.clearSync() } just Runs
        every { RssExecutionRecorder.isEnabled } returns true
        RssExecutionRecorder.clear()
    }

    @After
    fun tearDown() {
        RssExecutionRecorder.clear()
        unmockkAll()
        retainedViews().clear()
        retainedViews().putAll(retainedState)
        managerState.forEach { (name, value) -> field(name).set(DebugFloatingBallManager, value) }
        panelState.forEach { (name, value) -> panelField(name).set(DebugLogPanelDialog, value) }
    }

    @Test
    fun `stale callback cannot clear newer pending show ownership`() = withPendingShow { view ->
        val oldView = mockk<ComposeView>()
        listOf(1 to oldView, 1 to view, 2 to oldView).forEach { (token, callbackView) ->
            DebugFloatingBallManager.clearPendingShow(token, callbackView)
            assertEquals(true, field("isAttaching").get(DebugFloatingBallManager))
            assertSame(view, field("floatingBallView").get(DebugFloatingBallManager))
        }
    }

    @Test
    fun `matching callback clears its own pending show ownership`() = withPendingShow { view ->
        DebugFloatingBallManager.clearPendingShow(2, view)
        assertEquals(false, field("isAttaching").get(DebugFloatingBallManager))
        assertNull(field("floatingBallView").get(DebugFloatingBallManager))
    }

    @Test
    fun `enabling without cached host falls back to resumed activity`() {
        val activity = mockk<Activity>(relaxed = true)
        mockkObject(LifecycleHelp, DebugLogPanelDialog)
        every { LifecycleHelp.getCurrentActivity() } returns activity
        every { DebugLogPanelDialog.resetLogFlags() } just Runs
        every { DebugFloatingBallManager.show(activity) } just Runs
        val previous = field("currentActivity").get(DebugFloatingBallManager)
        try {
            field("currentActivity").set(DebugFloatingBallManager, null)
            DebugFloatingBallManager.updateFloatingBallState(true)
            verify(exactly = 1) { DebugFloatingBallManager.show(activity) }
        } finally {
            field("currentActivity").set(DebugFloatingBallManager, previous)
        }
    }

    @Test
    fun `hide synchronously removes and disposes pending view`() = withPendingShow { view ->
        val parent = mockk<ViewGroup>(relaxed = true)
        every { view.parent } returns parent
        every { view.disposeComposition() } just Runs
        every { DebugFloatingBallManager.hide() } answers { callOriginal() }

        DebugFloatingBallManager.hide()

        verify(exactly = 1) { parent.removeView(view) }
        verify(exactly = 1) { view.disposeComposition() }
        assertNull(field("floatingBallView").get(DebugFloatingBallManager))
    }

    @Test
    fun `resume keeps ball hidden while panel belongs to same host`() {
        val activity = mockk<Activity>(relaxed = true)
        // AppConfig 的静态初始化会读取 appCtx，先隔离 JVM 中不存在的 ActivityThread。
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
        every { DebugLogPanelDialog.isShowingFor(activity) } returns true
        every { DebugFloatingBallManager.show(activity) } just Runs

        DebugFloatingBallManager.onActivityResumed(activity)

        verify(exactly = 0) { DebugFloatingBallManager.show(activity) }
    }

    @Test
    fun `pause retains attached ball and resume reuses same composition`() {
        val activity = mockk<Activity>(relaxed = true)
        val view = mockk<ComposeView>(relaxed = true)
        val parent = mockk<ViewGroup>(relaxed = true)
        every { view.parent } returns parent
        field("currentActivity").set(DebugFloatingBallManager, activity)
        field("floatingBallView").set(DebugFloatingBallManager, view)
        field("isShowing").set(DebugFloatingBallManager, true)

        DebugFloatingBallManager.onActivityPaused(activity)

        verify(exactly = 0) { view.disposeComposition() }
        verify(exactly = 0) { parent.removeView(view) }
        verify(exactly = 1) { view.visibility = android.view.View.INVISIBLE }
        assertNull(field("currentActivity").get(DebugFloatingBallManager))

        mockEnabledConfig()
        mockkObject(DebugLogPanelDialog)
        every { DebugLogPanelDialog.isShowingFor(activity) } returns false
        DebugFloatingBallManager.onActivityResumed(activity)

        assertSame(view, field("floatingBallView").get(DebugFloatingBallManager))
        verify(exactly = 1) { view.visibility = android.view.View.VISIBLE }
        assertEquals(true, field("isShowing").get(DebugFloatingBallManager))
        verify(exactly = 0) { parent.addView(any(), any<ViewGroup.LayoutParams>()) }
        DebugFloatingBallManager.onActivityDestroyed(activity)
    }

    @Test
    fun `destroying paused host releases retained composition`() {
        val activity = mockk<Activity>(relaxed = true)
        val view = mockk<ComposeView>(relaxed = true)
        val parent = mockk<ViewGroup>(relaxed = true)
        every { view.parent } returns parent
        field("currentActivity").set(DebugFloatingBallManager, activity)
        field("floatingBallView").set(DebugFloatingBallManager, view)
        field("isShowing").set(DebugFloatingBallManager, true)

        DebugFloatingBallManager.onActivityPaused(activity)
        assertSame(view, retainedViews()[activity])
        verify(exactly = 0) { view.disposeComposition() }

        DebugFloatingBallManager.onActivityDestroyed(activity)

        verify(exactly = 1) { parent.removeView(view) }
        verify(exactly = 1) { view.disposeComposition() }
        assertTrue(retainedViews().isEmpty())
    }

    @Test
    fun `hide releases retained hosts as well as active ball`() {
        val oldActivity = mockk<Activity>(relaxed = true)
        val activeActivity = mockk<Activity>(relaxed = true)
        val retainedView = mockk<ComposeView>(relaxed = true)
        val activeView = mockk<ComposeView>(relaxed = true)
        val oldParent = mockk<ViewGroup>(relaxed = true)
        val activeParent = mockk<ViewGroup>(relaxed = true)
        every { retainedView.parent } returns oldParent
        every { activeView.parent } returns activeParent
        retainedViews()[oldActivity] = retainedView
        field("currentActivity").set(DebugFloatingBallManager, activeActivity)
        field("floatingBallView").set(DebugFloatingBallManager, activeView)
        field("isShowing").set(DebugFloatingBallManager, true)
        every { DebugFloatingBallManager.hide() } answers { callOriginal() }

        DebugFloatingBallManager.hide()
        DebugFloatingBallManager.onActivityDestroyed(oldActivity)

        verify(exactly = 1) { oldParent.removeView(retainedView) }
        verify(exactly = 1) { activeParent.removeView(activeView) }
        verify(exactly = 1) { retainedView.disposeComposition() }
        verify(exactly = 1) { activeView.disposeComposition() }
        assertTrue(retainedViews().isEmpty())
        assertNull(field("floatingBallView").get(DebugFloatingBallManager))
    }

    @Test
    fun `pause cancels queued callback without retaining unmounted view`() = withPendingShow { view ->
        val activity = mockk<Activity>(relaxed = true)
        val root = mockk<ViewGroup>(relaxed = true)
        val callback = Runnable { }
        every { view.parent } returns null
        field("currentActivity").set(DebugFloatingBallManager, activity)
        field("isShowing").set(DebugFloatingBallManager, false)
        field("pendingRoot").set(DebugFloatingBallManager, root)
        field("pendingShow").set(DebugFloatingBallManager, callback)

        DebugFloatingBallManager.onActivityPaused(activity)
        DebugFloatingBallManager.clearPendingShow(2, view)

        verify(exactly = 1) { root.removeCallbacks(callback) }
        verify(exactly = 1) { view.disposeComposition() }
        assertTrue(retainedViews().isEmpty())
        assertNull(field("pendingShow").get(DebugFloatingBallManager))
        assertEquals(false, field("isAttaching").get(DebugFloatingBallManager))
    }

    private fun mockEnabledConfig() {
        val context = mockk<Context>(relaxed = true)
        val preferences = mockk<SharedPreferences>(relaxed = true)
        mockkStatic("splitties.init.AppCtxKt")
        every { appCtx } returns context
        mockkStatic(PreferenceManager::class)
        every { PreferenceManager.getDefaultSharedPreferences(context) } returns preferences
        every { preferences.getBoolean(any(), any()) } answers { secondArg() }
        every { preferences.getString(any(), any()) } answers { secondArg() }
        every { preferences.getInt(any(), any()) } answers { secondArg() }
        mockkObject(AppConfig)
        every { AppConfig.debugLogFloatingBall } returns true
    }

    @Test
    fun `unmounting ball and destroying host preserve saved position`() = withPendingShow { view ->
        val activity = mockk<Activity>(relaxed = true)
        val context = mockk<Context>(relaxed = true)
        val preferences = mockk<SharedPreferences>(relaxed = true)
        val editor = mockk<SharedPreferences.Editor>(relaxed = true)
        val savedPosition = mutableMapOf(
            PreferKey.debugFloatingBallPosX to 320,
            PreferKey.debugFloatingBallPosY to 480
        )
        mockkStatic("splitties.init.AppCtxKt")
        every { appCtx } returns context
        mockkStatic(PreferenceManager::class)
        every { PreferenceManager.getDefaultSharedPreferences(context) } returns preferences
        every { preferences.getInt(any(), any()) } answers { savedPosition[firstArg()] ?: secondArg() }
        every { preferences.edit() } returns editor
        every { editor.remove(any()) } answers {
            savedPosition.remove(firstArg<String>())
            editor
        }
        field("currentActivity").set(DebugFloatingBallManager, activity)
        every { DebugFloatingBallManager.hide() } answers { callOriginal() }

        DebugFloatingBallManager.hide()
        DebugFloatingBallManager.onActivityDestroyed(activity)

        verify(exactly = 1) { view.disposeComposition() }
        verify(exactly = 0) { editor.remove(PreferKey.debugFloatingBallPosX) }
        verify(exactly = 0) { editor.remove(PreferKey.debugFloatingBallPosY) }
        assertEquals(320, context.getPrefInt(PreferKey.debugFloatingBallPosX))
        assertEquals(480, context.getPrefInt(PreferKey.debugFloatingBallPosY))
    }

    private fun withPendingShow(block: (ComposeView) -> Unit) {
        val fields = listOf("showToken", "isAttaching", "floatingBallView").map(::field)
        val originals = fields.map { it.get(DebugFloatingBallManager) }
        val view = mockk<ComposeView>(relaxed = true)
        try {
            fields[0].set(DebugFloatingBallManager, 2)
            fields[1].set(DebugFloatingBallManager, true)
            fields[2].set(DebugFloatingBallManager, view)
            block(view)
        } finally {
            fields.forEachIndexed { index, field ->
                field.set(DebugFloatingBallManager, originals[index])
            }
        }
    }

    @Test
    fun `hide cancels queued decor callback`() = withPendingShow { view ->
        val root = mockk<ViewGroup>(relaxed = true)
        val callback = Runnable { }
        field("pendingRoot").set(DebugFloatingBallManager, root)
        field("pendingShow").set(DebugFloatingBallManager, callback)
        every { DebugFloatingBallManager.hide() } answers { callOriginal() }
        DebugFloatingBallManager.hide()
        verify(exactly = 1) { root.removeCallbacks(callback) }
        verify(exactly = 1) { view.disposeComposition() }
        assertNull(field("pendingRoot").get(DebugFloatingBallManager))
        assertNull(field("pendingShow").get(DebugFloatingBallManager))
    }

    @Test
    fun `panel dismiss synchronously disposes composition and clears its store`() {
        val activity = mockk<Activity>(relaxed = true)
        val view = mockk<ComposeView>(relaxed = true)
        val parent = mockk<ViewGroup>(relaxed = true)
        val store = mockk<ViewModelStore>(relaxed = true)
        val owner = mockk<ViewModelStoreOwner>()
        every { owner.viewModelStore } returns store
        every { view.parent } returns parent
        every { DebugFloatingBallManager.onPanelDismissed(activity) } just Runs
        panelField("dialogView").set(DebugLogPanelDialog, view)
        panelField("panelOwner").set(DebugLogPanelDialog, owner)
        panelField("isShowing").set(DebugLogPanelDialog, true)
        panelField("currentActivity").set(DebugLogPanelDialog, activity)

        assertTrue(DebugLogPanelDialog.isShowingFor(activity))
        DebugLogPanelDialog.dismiss()

        verify(exactly = 1) { parent.removeView(view) }
        verify(exactly = 1) { view.disposeComposition() }
        verify(exactly = 1) { store.clear() }
        verify(exactly = 1) { DebugFloatingBallManager.onPanelDismissed(activity) }
        assertEquals(false, DebugLogPanelDialog.isShowingFor(activity))
        assertNull(panelField("dialogView").get(DebugLogPanelDialog))
        assertNull(panelField("panelOwner").get(DebugLogPanelDialog))
    }

    private fun panelField(name: String) = DebugLogPanelDialog.javaClass.getDeclaredField(name).apply {
        isAccessible = true
    }

    private fun field(name: String) = DebugFloatingBallManager.javaClass.getDeclaredField(name).apply {
        isAccessible = true
    }

    @Test
    fun `disabling floating ball clears rss records and rule replay snapshots`() {
        val session = RssExecutionRecorder.startSession("https://source", "source")
        session.success(RssExecutionStep.PARSE_LIST)
        session.ruleSuccess(RssExecutionStep.PARSE_RULE_TITLE, output = "title")

        DebugFloatingBallManager.updateFloatingBallState(false)

        verify(exactly = 1) { DebugFloatingBallManager.hide() }
        verify(exactly = 1) { FlowLogRecorder.clear() }
        verify(exactly = 1) { DebugEventCenter.clearSync() }
        assertTrue(RssExecutionRecorder.getCurrentRecords().isEmpty())
        assertTrue(RssExecutionRecorder.getCurrentRuleRecords().isEmpty())
        assertEquals(Unit, RssExecutionRecorder.recordsFlow.replayCache.single())
        assertEquals(Unit, RssExecutionRecorder.ruleRecordsFlow.replayCache.single())
    }
}
