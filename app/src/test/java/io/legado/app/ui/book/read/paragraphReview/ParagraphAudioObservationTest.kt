package io.legado.app.ui.book.read.paragraphReview

import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.runtime.snapshots.SnapshotStateObserver
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ParagraphAudioObservationTest {
    @Test fun `位置更新只使活动配音观察范围失效`() = runTest {
        val source = mutableStateOf(ParagraphAudioState(url = "first", playing = true,
            playWhenReady = true, durationMs = 10_000L, positionMs = 1_000L))
        val control = source.playbackBarState()
        val active = source.audioUrlState("first")
        val inactive = source.audioUrlState("second")
        Snapshot.sendApplyNotifications()
        val invalidated = mutableListOf<String>()
        val observer = SnapshotStateObserver { it() }
        val onChanged: (String) -> Unit = { invalidated += it }
        observer.start()
        try {
            observer.observeReads("parent", onChanged) { source }
            observer.observeReads("control", onChanged) { control.value }
            observer.observeReads("active", onChanged) { active.value }
            observer.observeReads("inactive", onChanged) { inactive.value }

            Snapshot.withMutableSnapshot { source.value = source.value.copy(positionMs = 1_250L) }

            assertEquals(listOf("active"), invalidated)
            assertEquals(1_250L, active.value.positionMs)
            assertEquals(ParagraphAudioState(), inactive.value)
        } finally {
            observer.stop()
            observer.clear()
        }
    }

    @Test fun `切曲失败和释放使对应URL更新且控制状态保持真实语义`() = runTest {
        val source = mutableStateOf(ParagraphAudioState(url = "first", playWhenReady = true))
        val first = source.audioUrlState("first")
        val second = source.audioUrlState("second")
        val control = source.playbackBarState()
        Snapshot.sendApplyNotifications()
        val observer = SnapshotStateObserver { it() }
        val invalidated = mutableSetOf<String>()
        val onChanged: (String) -> Unit = { invalidated += it }
        fun observe() {
            invalidated.clear()
            observer.observeReads("first", onChanged) { first.value }
            observer.observeReads("second", onChanged) { second.value }
            observer.observeReads("control", onChanged) { control.value }
        }
        observer.start()
        try {
            observe()
            Snapshot.withMutableSnapshot {
                source.value = ParagraphAudioState(url = "second", loading = true, playWhenReady = true)
            }
            assertEquals(setOf("first", "second", "control"), invalidated)
            assertEquals(ParagraphAudioState(), first.value)
            assertTrue(second.value.loading)

            observe()
            Snapshot.withMutableSnapshot { source.value = ParagraphAudioState(failedUrl = "second") }
            assertEquals(setOf("second", "control"), invalidated)
            assertEquals("second", second.value.failedUrl)

            observe()
            Snapshot.withMutableSnapshot { source.value = ParagraphAudioState() }
            assertEquals(setOf("second"), invalidated)
            assertEquals(ParagraphAudioState(), second.value)
            assertEquals(ParagraphAudioToggleAction.RESUME, control.value.toggleAction)

            source.value = ParagraphAudioState(url = "second", playWhenReady = true, ended = true)
            assertEquals(ParagraphAudioToggleAction.RESUME, control.value.toggleAction)
            source.value = source.value.copy(ended = false, playWhenReady = false, loading = true)
            assertFalse(second.value.playWhenReady)
            assertEquals(ParagraphAudioToggleAction.RESUME, control.value.toggleAction)
        } finally {
            observer.stop()
            observer.clear()
        }
    }

    @Test fun `真实时长更新不使控制条失效且释放活动配音恢复空闲`() = runTest {
        val source = mutableStateOf(ParagraphAudioState(url = "audio", playWhenReady = true))
        val row = source.audioUrlState("audio")
        val control = source.playbackBarState()
        Snapshot.sendApplyNotifications()
        val observer = SnapshotStateObserver { it() }
        val invalidated = mutableSetOf<String>()
        val onChanged: (String) -> Unit = { invalidated += it }
        observer.start()
        try {
            observer.observeReads("row", onChanged) { row.value }
            observer.observeReads("control", onChanged) { control.value }
            Snapshot.withMutableSnapshot {
                source.value = source.value.withPlaybackSnapshot(
                    playing = true, loading = false, positionMs = 250L, durationMs = 12_345L, seekable = true,
                )
            }
            assertEquals(setOf("row"), invalidated)
            assertEquals(12_345L, row.value.displayDurationMs("audio", 4))
            assertTrue(row.value.seekable)

            invalidated.clear()
            observer.observeReads("row", onChanged) { row.value }
            observer.observeReads("control", onChanged) { control.value }
            Snapshot.withMutableSnapshot { source.value = ParagraphAudioState() }
            assertEquals(setOf("row", "control"), invalidated)
            assertEquals(ParagraphAudioState(), row.value)
            assertEquals(ParagraphAudioToggleAction.RESUME, control.value.toggleAction)
        } finally {
            observer.stop()
            observer.clear()
        }
    }
}
