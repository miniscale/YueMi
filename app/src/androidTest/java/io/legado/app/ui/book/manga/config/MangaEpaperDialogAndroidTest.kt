package io.legado.app.ui.book.manga.config

import android.content.Intent
import android.widget.SeekBar
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import io.legado.app.R
import io.legado.app.help.config.AppConfig
import io.legado.app.ui.config.bubble.BubbleManageActivity
import io.legado.app.ui.widget.DetailSeekBar
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class MangaEpaperDialogAndroidTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()

    @Test
    fun openingAndDismissingWithoutEditingPreservesSavedThreshold() = withHost { host ->
        repeat(2) {
            val dialog = open(host)
            try {
                instrumentation.runOnMainSync {
                    assertEquals(200, slider(dialog).progress)
                }
            } finally {
                instrumentation.runOnMainSync { dialog.dismissNow() }
            }
            assertEquals(200, AppConfig.mangaEInkThreshold)
        }
    }

    @Test
    fun stoppingSliderDragPersistsThresholdAndReopensAtEditedValue() = withHost { host ->
        val dialog = open(host)
        try {
            instrumentation.runOnMainSync {
                val slider = slider(dialog)
                val seekBar = slider.findViewById<SeekBar>(R.id.seek_bar)
                slider.onStartTrackingTouch(seekBar)
                slider.progress = 180
                slider.onStopTrackingTouch(seekBar)
            }
        } finally {
            instrumentation.runOnMainSync { dialog.dismissNow() }
        }
        assertEquals(180, AppConfig.mangaEInkThreshold)
        val reopened = open(host)
        try {
            instrumentation.runOnMainSync { assertEquals(180, slider(reopened).progress) }
        } finally {
            instrumentation.runOnMainSync { reopened.dismissNow() }
        }
        assertEquals(180, AppConfig.mangaEInkThreshold)
    }

    private fun open(host: BubbleManageActivity): MangaEpaperDialog {
        lateinit var dialog: MangaEpaperDialog
        instrumentation.runOnMainSync {
            dialog = MangaEpaperDialog().also {
                it.showNow(host.supportFragmentManager, "manga-epaper-test")
            }
        }
        return dialog
    }

    private fun slider(dialog: MangaEpaperDialog): DetailSeekBar =
        dialog.requireView().findViewById(R.id.dsb_epaper)

    private fun withHost(test: (BubbleManageActivity) -> Unit) {
        val previous = AppConfig.mangaEInkThreshold
        var host: BubbleManageActivity? = null
        try {
            AppConfig.mangaEInkThreshold = 200
            host = instrumentation.startActivitySync(
                Intent(instrumentation.targetContext, BubbleManageActivity::class.java)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            ) as BubbleManageActivity
            test(host)
        } finally {
            instrumentation.runOnMainSync { host?.finish() }
            instrumentation.waitForIdleSync()
            AppConfig.mangaEInkThreshold = previous
        }
    }
}
