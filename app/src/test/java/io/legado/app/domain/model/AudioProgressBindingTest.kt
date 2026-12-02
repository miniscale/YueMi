package io.legado.app.domain.model

import org.junit.Assert.*
import org.junit.Test

/** Tests the actual small admission helper used by AudioPlay and its player service. */
class AudioProgressBindingTest {
    @Test fun `old book boundary is allowed without changing new selection`() {
        val gate = AudioProgressBinding()
        val a = gate.select("A", 2)
        gate.bind(a)
        val b = gate.select("B", 7)
        assertTrue(gate.accepts(a))
        assertFalse(gate.isCurrent(a))
        assertEquals(b, gate.current)
    }

    @Test fun `A B A rejects first A even when chapter index repeats`() {
        val gate = AudioProgressBinding()
        val old = gate.select("A", 2)
        gate.bind(old)
        repeat(10) { gate.select("B", 7); gate.select("A", 2) }
        assertFalse(gate.accepts(old))
        assertNotEquals(old, gate.current)
    }

    @Test fun `same chapter seek rejects sample from before seek`() {
        val gate = AudioProgressBinding()
        val before = gate.select("A", 2)
        gate.bind(before)
        val after = gate.seek(before)!!
        assertFalse(gate.accepts(before))
        gate.bind(after)
        assertTrue(gate.accepts(after))
        assertEquals(before.chapterIndex, after.chapterIndex)
        assertNotEquals(before.generation, after.generation)
    }

    @Test fun `late stop for A cannot stop bound B`() {
        val gate = AudioProgressBinding()
        val a = gate.select("A", 2)
        val b = gate.select("B", 7)
        gate.bind(b)
        assertFalse(gate.targets(b, a.generation))
        assertTrue(gate.targets(b, b.generation))
        assertFalse(gate.targets(null, a.generation))
        assertTrue(gate.targets(b, null))
    }

    @Test fun `released player cannot submit detached samples`() {
        val gate = AudioProgressBinding()
        val a = gate.select("A", 2)
        gate.bind(a)
        gate.select("B", 7)
        gate.release(a)
        assertFalse(gate.accepts(a))
    }
}
