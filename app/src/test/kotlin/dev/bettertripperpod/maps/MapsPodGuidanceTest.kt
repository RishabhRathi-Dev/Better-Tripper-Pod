package dev.bettertripperpod.maps

import dev.bettertripperpod.core.maps.MapsTripPhase
import dev.bettertripperpod.core.maps.MapsTripState
import dev.bettertripperpod.core.model.Guidance
import dev.bettertripperpod.core.model.Maneuver
import org.junit.Assert.*
import org.junit.Test

class MapsPodGuidanceTest {
    private val step = EmbeddedMapsStep(2, "ic_turn_right", true, "3", "1", "2")
    private fun following(at: Long = 100) = EmbeddedFollowing(Maneuver.LEFT, step, at)
    private fun trip(deadline: Long = 30_100) = MapsTripState(
        phase = MapsTripPhase.GUIDING, generation = 7,
        guidance = Guidance(Maneuver.RIGHT, 120), deadlineMillis = deadline,
    )

    @Test fun pairsOnlyTheSameOriginalObservationBoundary() {
        val original = following()
        val snapshot = MapsPodGuidance(trip(), original)
        assertSame(original, snapshot.pairedFollowing)
        assertEquals(100L, snapshot.pairedFollowing?.observedAtMillis)
        assertEquals(30_100L, snapshot.trip.deadlineMillis)
        // A new publication can move both timestamps together; neither side is
        // independently refreshed just because its maneuver stayed the same.
        val next = following(200)
        assertSame(next, MapsPodGuidance(trip(30_200), next).pairedFollowing)
        assertNull(MapsPodGuidance(trip(), next).pairedFollowing)
        assertNull(MapsPodGuidance(trip(30_200), original).pairedFollowing)
    }

    @Test fun absentAttachmentCurrentCueOrDeadlineCannotCarryFollowing() {
        val current = trip()
        val next = following()
        assertNull(MapsPodGuidance(current).pairedFollowing)
        assertNull(MapsPodGuidance(current.copy(generation = null), next).pairedFollowing)
        assertNull(MapsPodGuidance(current.copy(guidance = null), next).pairedFollowing)
        assertNull(MapsPodGuidance(current.copy(deadlineMillis = null), next).pairedFollowing)
        assertNull(MapsPodGuidance(MapsTripState(), next).pairedFollowing)
    }

    @Test fun evenOneMillisecondOfMismatchedOriginalAgeRejectsThePair() {
        val current = trip()
        assertNull(MapsPodGuidance(current, following(99)).pairedFollowing)
        assertNull(MapsPodGuidance(current, following(101)).pairedFollowing)
        assertNull(MapsPodGuidance(trip(30_099), following()).pairedFollowing)
        assertNull(MapsPodGuidance(trip(30_101), following()).pairedFollowing)
    }

    @Test fun negativeAndOverflowingObservationCannotMatchAWrappedDeadline() {
        assertNull(MapsPodGuidance(trip(29_999), following(-1)).pairedFollowing)
        val overflows = Long.MAX_VALUE - MapsPodGuidance.MAX_AGE_MILLIS + 1
        assertNull(MapsPodGuidance(trip(Long.MIN_VALUE), following(overflows)).pairedFollowing)
        assertNull(MapsPodGuidance(trip(29_999), following(Long.MAX_VALUE)).pairedFollowing)
    }

    @Test fun exactNonOverflowingLimitsRemainRepresentableWithoutChangingTheCue() {
        val zero = following(0)
        assertSame(zero, MapsPodGuidance(trip(MapsPodGuidance.MAX_AGE_MILLIS), zero).pairedFollowing)
        val latest = following(Long.MAX_VALUE - MapsPodGuidance.MAX_AGE_MILLIS)
        assertSame(latest, MapsPodGuidance(trip(Long.MAX_VALUE), latest).pairedFollowing)
    }
}
