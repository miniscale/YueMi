package io.legado.app.ui.book.read.paragraphReview.components

import android.content.Intent
import android.view.View
import android.widget.ImageView
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import io.legado.app.domain.model.ParagraphReviewItem
import io.legado.app.ui.about.AboutActivity
import io.legado.app.ui.theme.AppDimens
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

@RunWith(AndroidJUnit4::class)
class ParagraphReviewAvatarAndroidTest {
    private class LayoutSnapshot {
        var mainAvatar: LayoutCoordinates? = null
        var mainName: LayoutCoordinates? = null
        var replyAvatar: LayoutCoordinates? = null
        var replyName: LayoutCoordinates? = null
    }

    private data class Snapshot(
        val mainAvatar: LayoutCoordinates?,
        val mainName: LayoutCoordinates?,
        val replyAvatar: LayoutCoordinates?,
        val replyName: LayoutCoordinates?,
        val imageWidths: List<Int>,
        val loadedImageCount: Int,
        val density: Float,
    )

    @Test
    fun actualComposeAvatarAndAnimatedFrameRenderInMainAndReplyRows() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        val fixtureDir = File(context.cacheDir, "paragraph-review-avatar-fixture")
        val portrait = File(fixtureDir, "portrait.jpg")
        val frame = File(fixtureDir, "qidian_common/349573/a36f7d7d8a5e15e1cf3c32d05109467a/0")
        val evidence = File(context.filesDir, "paragraph-review-avatar-evidence/compose-window.png")
        val layout = LayoutSnapshot()
        try {
            fixtureDir.mkdirs()
            copyAsset("paragraph-review-avatar/portrait.jpg", portrait)
            frame.parentFile?.mkdirs()
            copyAsset("paragraph-review-avatar/frame.webp", frame)
            val intent = Intent(context, AboutActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            androidx.test.core.app.ActivityScenario.launch<AboutActivity>(intent).use { scenario ->
                scenario.onActivity { activity ->
                    activity.setContentView(ComposeView(activity).apply {
                        setContent {
                            MaterialTheme {
                                val localContext = LocalContext.current
                                Column(Modifier.padding(48.dp), verticalArrangement = Arrangement.spacedBy(24.dp)) {
                                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                        ParagraphReviewAvatar(
                                            reviewItem = fixture(localContext, portrait, frame, "main"),
                                            modifier = Modifier.onGloballyPositioned { layout.mainAvatar = it },
                                        )
                                        Text("main-username", Modifier.onGloballyPositioned { layout.mainName = it })
                                    }
                                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                        ParagraphReviewAvatar(
                                            reviewItem = fixture(localContext, portrait, frame, "reply"),
                                            isReply = true,
                                            modifier = Modifier.onGloballyPositioned { layout.replyAvatar = it },
                                        )
                                        Text("reply-username", Modifier.onGloballyPositioned { layout.replyName = it })
                                    }
                                }
                            }
                        }
                    })
                }
                val deadline = android.os.SystemClock.uptimeMillis() + 5_000
                var snapshot: Snapshot? = null
                do {
                    instrumentation.waitForIdleSync()
                    scenario.onActivity { activity ->
                        val views = mutableListOf<ImageView>()
                        collectImageViews(activity.window.decorView, views)
                        val loaded = views.filter { it.drawable != null }
                        snapshot = Snapshot(layout.mainAvatar, layout.mainName, layout.replyAvatar,
                            layout.replyName, loaded.map { it.width }, loaded.size, activity.resources.displayMetrics.density)
                    }
                    if ((snapshot?.loadedImageCount ?: 0) < 2) android.os.SystemClock.sleep(50)
                } while ((snapshot?.loadedImageCount ?: 0) < 2 && android.os.SystemClock.uptimeMillis() < deadline)

                val measured = requireNotNull(snapshot) { "Compose host did not produce a layout snapshot" }
                val density = measured.density
                val mainBounds = requireNotNull(measured.mainAvatar).boundsInWindow()
                val mainNameBounds = requireNotNull(measured.mainName).boundsInWindow()
                val replyBounds = requireNotNull(measured.replyAvatar).boundsInWindow()
                val replyNameBounds = requireNotNull(measured.replyName).boundsInWindow()
                assertEquals((AppDimens.paragraphReviewAvatarSize.value * density + 0.5f).toInt(), mainBounds.width.toInt())
                assertEquals((AppDimens.paragraphReviewReplyAvatarSize.value * density + 0.5f).toInt(), replyBounds.width.toInt())
                val mainBleed = (AppDimens.paragraphReviewAvatarSize.value * (AppDimens.PARAGRAPH_REVIEW_AVATAR_FRAME_RATIO - 1f) / 2f) * density
                val replyBleed = (AppDimens.paragraphReviewReplyAvatarSize.value * (AppDimens.PARAGRAPH_REVIEW_AVATAR_FRAME_RATIO - 1f) / 2f) * density
                assertTrue("Main gold frame overlaps username", mainBounds.right + mainBleed <= mainNameBounds.left)
                assertTrue("Reply gold frame overlaps username", replyBounds.right + replyBleed <= replyNameBounds.left)
                assertTrue("Timed out waiting for gold-frame AndroidView drawables; loaded=${measured.loadedImageCount}", measured.loadedImageCount >= 2)
                val expectedMainFrame = (AppDimens.paragraphReviewAvatarSize.value * density * AppDimens.PARAGRAPH_REVIEW_AVATAR_FRAME_RATIO + 0.5f).toInt()
                val expectedReplyFrame = (AppDimens.paragraphReviewReplyAvatarSize.value * density * AppDimens.PARAGRAPH_REVIEW_AVATAR_FRAME_RATIO + 0.5f).toInt()
                assertTrue("Expected main frame $expectedMainFrame px; loaded widths=${measured.imageWidths}", measured.imageWidths.any { kotlin.math.abs(it - expectedMainFrame) <= 1 })
                assertTrue("Expected reply frame $expectedReplyFrame px; loaded widths=${measured.imageWidths}", measured.imageWidths.any { kotlin.math.abs(it - expectedReplyFrame) <= 1 })
                val source = android.graphics.BitmapFactory.decodeFile(portrait.absolutePath)
                val sourceCenter = source.getPixel(source.width / 2, source.height / 2)
                source.recycle()
                val rootOffset = IntArray(2)
                scenario.onActivity { activity ->
                    val screen = IntArray(2)
                    val window = IntArray(2)
                    activity.window.decorView.getLocationOnScreen(screen)
                    activity.window.decorView.getLocationInWindow(window)
                    rootOffset[0] = screen[0] - window[0]
                    rootOffset[1] = screen[1] - window[1]
                }
                val centerX = (mainBounds.center.x + rootOffset[0]).toInt()
                val centerY = (mainBounds.center.y + rootOffset[1]).toInt()
                val portraitDeadline = android.os.SystemClock.uptimeMillis() + 5_000
                var screenshot: android.graphics.Bitmap? = null
                var renderedCenter = 0
                do {
                    screenshot?.recycle()
                    val currentScreenshot = instrumentation.uiAutomation.takeScreenshot()
                    screenshot = currentScreenshot
                    renderedCenter = currentScreenshot.getPixel(centerX, centerY)
                    if (colorsNear(sourceCenter, renderedCenter, tolerance = 24)) break
                    android.os.SystemClock.sleep(50)
                } while (android.os.SystemClock.uptimeMillis() < portraitDeadline)
                val finalScreenshot = requireNotNull(screenshot)
                try {
                    evidence.parentFile?.mkdirs()
                    evidence.outputStream().use { finalScreenshot.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it) }
                    assertTrue("Screenshot evidence: ${evidence.absolutePath}", finalScreenshot.width > 0 && finalScreenshot.height > 0 && evidence.length() > 0)
                    assertTrue("Compose AppImage center pixel differs from fixture; expected=$sourceCenter actual=$renderedCenter",
                        colorsNear(sourceCenter, renderedCenter, tolerance = 24))
                } finally {
                    finalScreenshot.recycle()
                }
            }
        } finally {
            fixtureDir.deleteRecursively()
        }
    }

    private fun fixture(context: android.content.Context, portrait: File, frame: File, id: String) = ParagraphReviewItem(
        id = id,
        userName = "$id-username",
        avatar = portrait.absolutePath,
        avatarFrame = frame.absolutePath,
    )

    private fun collectImageViews(view: View, output: MutableList<ImageView>) {
        if (view is ImageView) output += view
        if (view is android.view.ViewGroup) {
            for (index in 0 until view.childCount) collectImageViews(view.getChildAt(index), output)
        }
    }

    private fun colorsNear(expected: Int, actual: Int, tolerance: Int): Boolean =
        kotlin.math.abs(android.graphics.Color.red(expected) - android.graphics.Color.red(actual)) <= tolerance &&
            kotlin.math.abs(android.graphics.Color.green(expected) - android.graphics.Color.green(actual)) <= tolerance &&
            kotlin.math.abs(android.graphics.Color.blue(expected) - android.graphics.Color.blue(actual)) <= tolerance

    private fun copyAsset(name: String, destination: File) {
        InstrumentationRegistry.getInstrumentation().context.assets.open(name).use { input ->
            destination.outputStream().use { output -> input.copyTo(output) }
        }
    }

}
