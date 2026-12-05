package io.legado.app.ui.book.read.page

import android.view.ContextThemeWrapper
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ImageButton
import androidx.annotation.OptIn
import androidx.media3.common.util.UnstableApi
import androidx.media3.ui.PlayerControlView
import androidx.media3.ui.PlayerView
import androidx.test.platform.app.InstrumentationRegistry
import io.legado.app.R
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** 用真实 Media3 布局验证附加按钮随控制层显隐，并保留可访问的触摸区域。 */
@OptIn(UnstableApi::class)
class ReaderVideoControlsTest {
    private fun withPlayer(check: (View, PlayerView, PlayerControlView) -> Unit) {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        instrumentation.runOnMainSync {
            val context = ContextThemeWrapper(instrumentation.targetContext,
                android.R.style.Theme_Material_NoActionBar)
            val root = LayoutInflater.from(context).inflate(R.layout.view_reader_video_player, null)
            val playerView = root.findViewById<PlayerView>(R.id.reader_video_player)
            val controller = playerView.findViewById<PlayerControlView>(androidx.media3.ui.R.id.exo_controller)
            check(root, playerView, controller)
        }
    }

    @Test
    fun actionButtonsShareControllerVisibility() = withPlayer { root, playerView, controller ->
        val actions = listOf(R.id.reader_video_mute, R.id.reader_video_fullscreen)
            .map { root.findViewById<View>(it) }
        actions.forEach { action ->
            var ancestor = action.parent
            while (ancestor is ViewGroup && ancestor !== controller) ancestor = ancestor.parent
            assertTrue("音量和全屏按钮必须位于 Media3 控制层内", ancestor === controller)
        }
        playerView.showController()
        assertTrue(controller.visibility == View.VISIBLE)
        playerView.hideController()
        assertFalse("隐藏控制层时不能留下悬浮按钮", controller.visibility == View.VISIBLE)
        playerView.showController()
        assertTrue("再次显示控制层后按钮仍可用", controller.visibility == View.VISIBLE)
    }

    @Test
    fun actionButtonsHaveIconLabelsAndMinimumTouchTargets() = withPlayer { root, _, _ ->
        val minimum = (48 * root.resources.displayMetrics.density).toInt()
        listOf(R.id.reader_video_mute, R.id.reader_video_fullscreen).forEach { id ->
            val button = root.findViewById<View>(id)
            assertTrue("播放器操作使用图标按钮", button is ImageButton)
            assertTrue("按钮需要无障碍文案", !button.contentDescription.isNullOrBlank())
            assertTrue("触摸区宽度至少48dp", button.layoutParams.width >= minimum)
            assertTrue("触摸区高度至少48dp", button.layoutParams.height >= minimum)
        }
    }
}
