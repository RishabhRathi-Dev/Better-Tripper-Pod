package dev.bettertripperpod.diagnostics

import org.junit.Assert.*
import org.junit.Test

class RideDiagnosticBufferTest {
    @Test fun startingPausedKeepsPreviouslySavedHistoryAndRejectsNewEvents() {
        val log = RideDiagnosticBuffer(listOf("previous event"), enabled = false)
        assertFalse(log.record("startup transport event"))
        assertFalse(log.recordingEnabled)
        assertEquals(listOf("previous event"), log.rows)
    }

    @Test fun pauseAndResumeRetainHistoryWithoutBackfillingPausedEvents() {
        val log = RideDiagnosticBuffer(emptyList(), enabled = true)
        assertTrue(log.record("before pause"))
        log.setRecording(false)
        assertFalse(log.record("while paused"))
        log.setRecording(true)
        assertTrue(log.record("after resume"))
        assertEquals(listOf("before pause", "after resume"), log.rows)
    }

    @Test fun clearWhilePausedDoesNotEnableRecordingAndResumeStartsEmpty() {
        val log = RideDiagnosticBuffer(listOf("previous event"), enabled = false)
        log.clear()
        assertFalse(log.recordingEnabled)
        assertFalse(log.record("still paused"))
        assertTrue(log.rows.isEmpty())
        log.setRecording(true)
        assertTrue(log.record("new ride"))
        assertEquals(listOf("new ride"), log.rows)
    }

    @Test fun savedSnapshotsRemainStableWhileRecordingAndClearingContinue() {
        val log = RideDiagnosticBuffer(List(2_000) { "event $it" }, enabled = true)
        val snapshot = log.rows
        assertTrue(log.record("latest"))
        assertEquals(2_000, log.rows.size)
        assertEquals("event 1", log.rows.first())
        assertEquals("latest", log.rows.last())
        log.clear()
        assertTrue(log.rows.isEmpty())
        assertEquals(2_000, snapshot.size)
        assertEquals("event 0", snapshot.first())
        assertEquals("event 1999", snapshot.last())
    }
}
