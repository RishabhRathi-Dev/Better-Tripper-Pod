package dev.bettertripperpod.maps

import dev.bettertripperpod.ble.PodDistanceMotion
import org.junit.Assert.*
import org.junit.Test

class EmbeddedDistanceMotionTest {
    private val speed = PodDistanceMotion(15.0, 0.5, 1_000)
    private fun publication() = EmbeddedMapsPublication(
        profile = "11.129.0103", sourceSession = "ride", sequence = 1, observedAtMillis = 1_000,
        mode = 2, routeGeneration = 1, routeId = 7, metersToCurrent = 160.0,
        current = EmbeddedMapsStep(1, "ic_turn_right", false, "3", "2", "2"),
        onRoute = true, nativeGuidanceVisible = true, motion = speed,
    )
    private fun source(input: EmbeddedMapsPublication = publication()) = EmbeddedMapsSource(
        approved = { it.suggestedManeuver },
    ).apply { accept(input, 1_000, 1_000); attach(1_000) }

    @Test fun bindsMotionToTheSameAttachedCurrentDistanceWithoutRefreshingAge() {
        val source = source()
        val motion = source.distanceMotion()!!
        assertEquals(1_000L, motion.cueObservedAtMillis)
        val pair = MapsPodGuidance(source.state, motion = motion)
        assertEquals(speed, pair.pairedMotion?.copy(anchorIdentity = null))
        assertNotNull(pair.pairedMotion?.anchorIdentity)
        assertNull(pair.copy(trip = pair.trip.copy(deadlineMillis = 31_001)).pairedMotion)
        assertNull(pair.copy(trip = pair.trip.copy(generation = null)).pairedMotion)
        assertNull(pair.copy(trip = pair.trip.copy(guidance = null)).pairedMotion)
        source.advanceTime(31_000)
        assertNull(source.distanceMotion())
    }

    @Test fun heartbeatKeepsAnchorIdentityButRouteAndStepChangesDoNot() {
        val source = source()
        val identity = source.distanceMotion()!!.value.anchorIdentity
        val heartbeat = publication().copy(sequence = 2, observedAtMillis = 1_100, observedAtNanos = 1_100_000_000)
        source.accept(heartbeat, 1_100, 1_100)
        assertEquals(identity, source.distanceMotion()!!.value.anchorIdentity)
        val nextStep = heartbeat.copy(sequence = 3, observedAtMillis = 1_200, observedAtNanos = 1_200_000_000,
            current = heartbeat.current!!.copy(index = 2))
        source.accept(nextStep, 1_200, 1_200)
        assertNotEquals(identity, source.distanceMotion()!!.value.anchorIdentity)
        val anotherRoute = this.source(publication().copy(routeId = 8))
        assertNotEquals(identity, anotherRoute.distanceMotion()!!.value.anchorIdentity)
    }

    @Test fun visibleBackgroundRerouteOrOffRouteCanKeepRawCueButCannotProject() {
        for (input in listOf(publication().copy(rerouting = true), publication().copy(onRoute = false))) {
            val source = source(input)
            assertNotNull(source.state.guidance)
            assertNull(source.distanceMotion())
        }
        for (input in listOf(publication().copy(locationPending = true), publication().copy(newRouteRequested = true),
            publication().copy(error = "capture-error"), publication().copy(mode = 1), publication().copy(completed = true))) {
            assertNull(source(input).distanceMotion())
        }
    }

    @Test fun stopAndMissingSpeedReplacePriorMotionEvenWhenRawDistanceDoesNotChange() {
        val source = source()
        val stopped = publication().copy(sequence = 2, observedAtMillis = 1_100, observedAtNanos = 1_100_000_000,
            motion = PodDistanceMotion(0.0, 0.5, 1_100))
        source.accept(stopped, 1_100, 1_100)
        assertEquals(0.0, source.distanceMotion()!!.value.speedMetersPerSecond, 0.0)
        source.accept(stopped.copy(sequence = 3, observedAtMillis = 1_200, observedAtNanos = 1_200_000_000, motion = null), 1_200, 1_200)
        assertNull(source.distanceMotion())
        source.unavailable(1_300)
        assertNull(source.distanceMotion())
    }
}
