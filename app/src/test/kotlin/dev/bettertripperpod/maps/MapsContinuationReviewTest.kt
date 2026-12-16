package dev.bettertripperpod.maps

import dev.bettertripperpod.core.model.Maneuver
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MapsContinuationReviewTest {
    private val turn = EmbeddedMapsStep(1, "ic_turn_right", true, "3", "1", "2")
    private val beforePause = EmbeddedMapsPublication(
        EmbeddedMapsSource.PROFILE, "reviewed-source", 1, 50, 2, routeGeneration = 1,
        routeId = 10, metersToCurrent = 140.0, current = turn, onRoute = true,
    )
    private val initial = beforePause.copy(sequence = 2, observedAtMillis = 100, observedAtNanos = 100_000_000)
    private val next = initial.copy(sequence = 3, observedAtMillis = 200, observedAtNanos = 200_000_000)

    private fun pausedSource() = EmbeddedMapsSource(approved = { Maneuver.LEFT }).apply {
        accept(beforePause, 50, 50)
        assertNotNull(attach(50))
        assertTrue(pauseAtStop(75))
        accept(initial, 100, 100)
    }

    @Test
    fun replacementBetweenReviewAndCommitCannotInheritContinuityForTheSameTurn() {
        for (replacement in listOf(
            next.copy(sourceSession = "replacement-source"),
            next.copy(profile = "changed-profile"),
            next.copy(routeId = 11),
            next.copy(routeGeneration = 2),
            next.copy(current = turn.copy(drawable = "ic_turn_slight_right")),
            next.copy(metersToCurrent = 120.0),
        )) {
            val source = pausedSource()
            val offered = checkNotNull(source.continuationReview(100))
            source.accept(replacement, 200, 200)
            assertFalse(source.confirmContinuation(offered, 201))
        }
    }

    @Test
    fun identicalHeartbeatPreservesReviewWithoutRenewingItsLifetime() {
        val source = pausedSource()
        val offered = checkNotNull(source.continuationReview(100))
        source.accept(next, 200, 200)
        assertTrue(source.confirmContinuation(offered, 201))

        val expired = pausedSource()
        val old = checkNotNull(expired.continuationReview(100))
        expired.accept(next, 200, 200)
        assertFalse(expired.confirmContinuation(old, 30_100))
    }
}
