package dev.bettertripperpod.maps

import dev.bettertripperpod.core.maps.MapsTripCandidate
import dev.bettertripperpod.core.maps.MapsTripPhase
import dev.bettertripperpod.core.maps.MapsTripSession
import dev.bettertripperpod.core.model.Guidance
import dev.bettertripperpod.core.model.GuidanceReading
import dev.bettertripperpod.core.model.GuidanceUnavailableReason
import dev.bettertripperpod.core.model.Maneuver
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class MapsCueWorkTest {
    private val available = GuidanceReading.Available(Guidance(Maneuver.RIGHT, 100))

    @Test
    fun aPublicationExpiringDuringThrottleDoesNoDecodeWorkAndWithdrawsTheSession() {
        val session = MapsTripSession()
        val generation = session.attach(listOf(MapsTripCandidate("source", available, 1_000)), 1_000)!!
        val receivedAt = 30_999L
        val parserStartedAt = receivedAt + 250L
        assertTrue(freshMapsObservation(1_000, receivedAt))
        var decodes = 0
        val cue = decodeFreshMapsCue(1_000, parserStartedAt) {
            decodes++
            EmulatorMapsProfile.Cue(available)
        }
        session.update(generation, 1, "source", cue.reading, receivedAt, parserStartedAt, observedAtMillis = 1_000)
        assertEquals(0, decodes)
        assertEquals(MapsTripPhase.WAITING_FOR_FRESH_GUIDANCE, session.state.phase)
        assertEquals(GuidanceUnavailableReason.STALE, session.state.unavailableReason)
        assertNull(session.state.guidance)
    }

    @Test
    fun queuedWorkCountDependsOnFreshPublicationsAndPreservesFreshDecoderResults() {
        var decodes = 0
        val rejected = EmulatorMapsProfile.Cue(GuidanceReading.Unavailable(GuidanceUnavailableReason.PHONE_APPROVAL_REQUIRED))
        val cue = EmulatorMapsProfile.Cue(available, verifiedPhoneFixture = true)
        val observed = listOf(null, -1L, 1_000L, 1_001L, 31_000L, 31_001L)
        for (at in observed) {
            val decoded = decodeFreshMapsCue(at, 31_000) { decodes++; cue }
            if (at == 1_001L || at == 31_000L) assertSame(cue, decoded)
            else assertEquals(GuidanceReading.Unavailable(GuidanceUnavailableReason.STALE), decoded.reading)
        }
        assertEquals(2, decodes) // Null, negative, expired and future timestamps do no image/profile work.
        assertSame(rejected, decodeFreshMapsCue(31_000, 31_000) { rejected })
    }

    @Test
    fun freshnessAtWorkerStartCannotExtendAgeWhenDecodingFinishesAfterTheDeadline() {
        val session = MapsTripSession()
        val generation = session.attach(listOf(MapsTripCandidate("source", available, 1_000)), 1_000)!!
        val receivedAt = 30_999L
        var clock = receivedAt
        var decodes = 0
        val cue = decodeFreshMapsCue(1_000, clock) {
            decodes++
            clock = 31_001
            EmulatorMapsProfile.Cue(available)
        }
        session.update(generation, 1, "source", cue.reading, receivedAt, clock, observedAtMillis = 1_000)
        assertEquals(1, decodes)
        assertNull(session.state.guidance)
        assertEquals(GuidanceUnavailableReason.STALE, session.state.unavailableReason)
    }

    @Test
    fun skippingDecodeDoesNotLetAnObsoleteWorkerWithdrawNewerGuidance() {
        val session = MapsTripSession()
        val generation = session.attach(listOf(MapsTripCandidate("source", available, 1_000)), 1_000)!!
        val newer = GuidanceReading.Available(Guidance(Maneuver.LEFT, 300))
        session.update(generation, 2, "source", newer, 31_001, 31_001)
        val expired = decodeFreshMapsCue(1_000, 31_002) { error("Expired snapshot must not decode") }
        val current = currentMapsCapture(generation, 1, "source", generation, 2, "source")
        assertFalse(current)
        if (current) session.update(generation, 1, "source", expired.reading, 30_999, 31_002, observedAtMillis = 1_000)
        assertEquals(newer.guidance, session.state.guidance)
        assertEquals(61_001L, session.state.deadlineMillis)
    }

    @Test
    fun pausedPostsKeepPublicationHistoryWithoutDecodingUntilExplicitContinuation() {
        val session = MapsTripSession()
        val generation = session.attach(listOf(MapsTripCandidate("source", available, 1_000)), 1_000)!!
        val clocks = MapsSourceClocks()
        clocks.seed("source", 100_000, 1_000, 1_000, 100_000)
        session.pauseAtVerifiedStop(generation, 1, "source", 2_000)
        var decodes = 0
        var order = 1L
        // These are the production entry-point decisions: stamp first, then decide whether
        // an unconfirmed post can change this phase, before enqueueing any bitmap work.
        for (at in 2_250L..5_000L step 250L) {
            val stamp = clocks.capture("source", 99_000 + at, at, 99_000 + at)
            if (!stamp.obsolete && shouldParseLiveMapsPost(session.state.phase)) {
                val cue = decodeFreshMapsCue(stamp.observedAtMillis, at) { decodes++; EmulatorMapsProfile.Cue(available) }
                session.update(generation, ++order, "source", cue.reading, at, at, observedAtMillis = stamp.observedAtMillis!!)
            }
        }
        assertEquals(0, decodes)
        assertEquals(MapsTripPhase.PAUSED_AT_STOP, session.state.phase)
        assertNull(session.state.guidance)

        // The explicit review retains the publication's original age and verifies continuity.
        val reviewed = clocks.capture("source", 104_000, 5_100, 104_100)
        assertEquals(5_000L, reviewed.observedAtMillis)
        val cue = decodeFreshMapsCue(reviewed.observedAtMillis, 5_100) { decodes++; EmulatorMapsProfile.Cue(available) }
        session.update(generation, ++order, "source", cue.reading, 5_100, 5_100,
            sameTripVerified = true, observedAtMillis = reviewed.observedAtMillis!!)
        assertEquals(1, decodes)
        assertEquals(available.guidance, session.state.guidance)
        assertEquals(35_000L, session.state.deadlineMillis)
        assertTrue(shouldParseLiveMapsPost(session.state.phase))
        assertTrue(clocks.capture("source", 103_750, 5_200, 104_200).obsolete)
    }
}
