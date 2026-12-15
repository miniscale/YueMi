package io.legado.app.ui.book.read.paragraphReview

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ParagraphAudioPreferenceGateTest {
    @Test fun `initial read applies when the user has not changed the switch`() {
        val gate = ParagraphAudioPreferenceGate()
        val version = gate.snapshotVersion()

        assertTrue(gate.canApplyInitial(version))
    }

    @Test fun `user selection during the initial read prevents stale value from winning`() {
        val gate = ParagraphAudioPreferenceGate()
        val readVersion = gate.snapshotVersion()
        gate.markUserSelection()

        assertFalse(gate.canApplyInitial(readVersion))
    }

    @Test fun `read started after one user change only yields to a newer selection`() {
        val gate = ParagraphAudioPreferenceGate()
        gate.markUserSelection()
        val readVersion = gate.snapshotVersion()

        assertTrue(gate.canApplyInitial(readVersion))
        gate.markUserSelection()
        assertFalse(gate.canApplyInitial(readVersion))
        assertTrue(gate.canApplyInitial(gate.snapshotVersion()))
    }
}
