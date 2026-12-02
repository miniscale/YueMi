package io.legado.app.help

import android.app.Activity
import android.content.Context
import android.content.SharedPreferences
import androidx.preference.PreferenceManager
import io.legado.app.constant.PreferKey
import io.legado.app.utils.getPrefInt
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkStatic
import io.mockk.unmockkAll
import io.mockk.verify
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import splitties.init.appCtx

class LifecycleHelpTest {
    private var originalActivities = emptyList<Any?>()
    private var originalServices = emptyList<Any?>()
    private var originalListener: Any? = null
    private val finishedListener = mockk<() -> Unit>(relaxed = true)
    private val context = mockk<Context>(relaxed = true)
    private val preferences = mockk<SharedPreferences>(relaxed = true)
    private val editor = mockk<SharedPreferences.Editor>(relaxed = true)
    private val savedPosition = mutableMapOf(
        PreferKey.debugFloatingBallPosX to 320,
        PreferKey.debugFloatingBallPosY to 480
    )

    @Before
    fun setUp() {
        originalActivities = collection("activities").toList()
        originalServices = collection("services").toList()
        originalListener = field("appFinishedListener").get(LifecycleHelp)
        collection("activities").clear()
        collection("services").clear()
        LifecycleHelp.setOnAppFinishedListener(finishedListener)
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
    }

    @After
    fun tearDown() {
        unmockkAll()
        collection("activities").apply {
            clear()
            addAll(originalActivities)
        }
        collection("services").apply {
            clear()
            addAll(originalServices)
        }
        field("appFinishedListener").set(LifecycleHelp, originalListener)
    }

    @Test
    fun `configuration recreation of last activity preserves debug position and finished listener`() {
        val activity = mockk<Activity>(relaxed = true)
        every { activity.isChangingConfigurations } returns true
        LifecycleHelp.onActivityCreated(activity, null)

        LifecycleHelp.onActivityDestroyed(activity)

        assertPositionPreserved()
        verify(exactly = 1) { finishedListener.invoke() }
        assertEquals(0, LifecycleHelp.activitySize())
    }

    @Test
    fun `finishing last activity preserves debug position and notifies finished listener`() {
        val activity = mockk<Activity>(relaxed = true)
        every { activity.isChangingConfigurations } returns false
        every { activity.isFinishing } returns true
        LifecycleHelp.onActivityCreated(activity, null)

        LifecycleHelp.onActivityDestroyed(activity)

        assertPositionPreserved()
        verify(exactly = 1) { finishedListener.invoke() }
        assertEquals(0, LifecycleHelp.activitySize())
    }

    @Test
    fun `destroying activity while another remains does not finish app or reset debug position`() {
        val finishingActivity = mockk<Activity>(relaxed = true)
        val remainingActivity = mockk<Activity>(relaxed = true)
        LifecycleHelp.onActivityCreated(finishingActivity, null)
        LifecycleHelp.onActivityCreated(remainingActivity, null)

        LifecycleHelp.onActivityDestroyed(finishingActivity)

        assertPositionPreserved()
        verify(exactly = 0) { finishedListener.invoke() }
        assertEquals(1, LifecycleHelp.activitySize())
    }

    @Test
    fun `fresh restart with old host destroyed first preserves debug position`() {
        val oldActivity = mockk<Activity>(relaxed = true)
        val replacement = mockk<Activity>(relaxed = true)
        every { oldActivity.isChangingConfigurations } returns false
        LifecycleHelp.onActivityCreated(oldActivity, null)

        LifecycleHelp.onActivityDestroyed(oldActivity)
        LifecycleHelp.onActivityCreated(replacement, null)

        assertPositionPreserved()
        verify(exactly = 1) { finishedListener.invoke() }
        assertEquals(1, LifecycleHelp.activitySize())
    }

    @Test
    fun `fresh restart with replacement created first preserves debug position`() {
        val oldActivity = mockk<Activity>(relaxed = true)
        val replacement = mockk<Activity>(relaxed = true)
        LifecycleHelp.onActivityCreated(oldActivity, null)

        LifecycleHelp.onActivityCreated(replacement, null)
        LifecycleHelp.onActivityDestroyed(oldActivity)

        assertPositionPreserved()
        verify(exactly = 0) { finishedListener.invoke() }
        assertEquals(1, LifecycleHelp.activitySize())
    }

    private fun assertPositionPreserved() {
        assertEquals(320, context.getPrefInt(PreferKey.debugFloatingBallPosX))
        assertEquals(480, context.getPrefInt(PreferKey.debugFloatingBallPosY))
        verify(exactly = 0) { editor.remove(PreferKey.debugFloatingBallPosX) }
        verify(exactly = 0) { editor.remove(PreferKey.debugFloatingBallPosY) }
    }

    @Suppress("UNCHECKED_CAST")
    private fun collection(name: String): MutableList<Any?> =
        field(name).get(LifecycleHelp) as MutableList<Any?>

    private fun field(name: String) = LifecycleHelp.javaClass.getDeclaredField(name).apply {
        isAccessible = true
    }
}
