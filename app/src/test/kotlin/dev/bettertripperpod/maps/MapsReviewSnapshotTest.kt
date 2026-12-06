package dev.bettertripperpod.maps

import dev.bettertripperpod.core.maps.MapsTripCandidate
import dev.bettertripperpod.core.maps.MapsTripPhase
import dev.bettertripperpod.core.maps.MapsTripSession
import dev.bettertripperpod.core.model.Guidance
import dev.bettertripperpod.core.model.GuidanceReading
import dev.bettertripperpod.core.model.Maneuver
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MapsReviewSnapshotTest {
    private val left = GuidanceReading.Available(Guidance(Maneuver.LEFT, 120))
    private val right = GuidanceReading.Available(Guidance(Maneuver.RIGHT, 80))

    @Test
    fun rejectedReviewWithdrawsSynchronouslyAndInvalidatesTheOlderWorker() {
        val session = MapsTripSession()
        val generation = checkNotNull(session.attach(listOf(MapsTripCandidate("maps", left, 1_000)), 1_000))
        var order = 1L
        var pending: String? = "old snapshot"
        val actions = mutableListOf<String>()
        assertEquals("old snapshot", pending)
        val withdrawn = applyReviewedMapsSnapshot(
            session, "maps", "maps", MapsPostClock.Stamp(null), 1_100,
            clearPending = { pending = null; actions += "clear" },
            nextCaptureOrder = { actions += "advance"; ++order },
            enqueue = { _, _, _ -> error("An invalid review must not queue decoding") },
        )
        assertTrue(withdrawn)
        assertEquals(listOf("clear", "advance"), actions)
        assertNull(pending)
        assertEquals(MapsTripPhase.WAITING_FOR_FRESH_GUIDANCE, session.state.phase)
        assertNull(session.state.guidance)
        assertFalse(currentMapsCapture(generation, 1, "maps", session.state.generation, order, "maps"))
        // Core order validation independently rejects that completion even if it reaches update.
        session.update(generation, 1, "maps", right, 1_050, 1_101)
        assertNull(session.state.guidance)
    }

    @Test
    fun freshReviewedSnapshotReplacesPendingWorkWithoutApprovingIt() {
        val session = MapsTripSession()
        val generation = checkNotNull(session.attach(listOf(MapsTripCandidate("maps", left, 1_000)), 1_000))
        var order = 1L
        var queued: Triple<Long, Long, Long>? = null
        val withdrawn = applyReviewedMapsSnapshot(
            session, "maps", "maps", MapsPostClock.Stamp(1_090), 1_100,
            clearPending = { queued = null }, nextCaptureOrder = { ++order },
            enqueue = { owner, capture, observed -> queued = Triple(owner, capture, observed) },
        )
        assertFalse(withdrawn)
        assertEquals(Triple(generation, 2L, 1_090L), queued)
        assertFalse(currentMapsCapture(generation, 1, "maps", session.state.generation, order, "maps"))
        assertTrue(currentMapsCapture(generation, 2, "maps", session.state.generation, order, "maps"))
        assertEquals(left.guidance, session.state.guidance) // Decode/approval still owns publication.
        session.update(generation, 2, "maps", right, 1_100, 1_101, observedAtMillis = 1_090)
        assertEquals(right.guidance, session.state.guidance)
        assertEquals(31_090L, session.state.deadlineMillis)
    }

    @Test
    fun obsoleteReplacementAndPausedReviewsCannotDisturbTheTrackedOwner() {
        val session = MapsTripSession()
        val generation = checkNotNull(session.attach(listOf(MapsTripCandidate("maps", left, 1_000)), 1_000))
        fun review(source: String, stamp: MapsPostClock.Stamp) = applyReviewedMapsSnapshot(
            session, "maps", source, stamp, 1_100,
            clearPending = { error("Ignored review must not invalidate work") },
            nextCaptureOrder = { error("Ignored review must not advance capture order") },
            enqueue = { _, _, _ -> error("Ignored review must not queue decoding") },
        )
        assertFalse(review("maps", MapsPostClock.Stamp(null, obsolete = true)))
        assertFalse(review("replacement", MapsPostClock.Stamp(null)))
        assertEquals(left.guidance, session.state.guidance)
        session.pauseAtVerifiedStop(generation, 2, "maps", 1_050)
        assertFalse(review("maps", MapsPostClock.Stamp(null)))
        assertEquals(MapsTripPhase.PAUSED_AT_STOP, session.state.phase)
        assertNull(session.state.deadlineMillis)
    }
}
