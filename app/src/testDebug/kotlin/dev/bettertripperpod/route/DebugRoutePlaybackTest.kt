package dev.bettertripperpod.route

import dev.bettertripperpod.core.model.Guidance
import dev.bettertripperpod.core.model.GuidanceReading
import dev.bettertripperpod.core.model.GuidanceUnavailableReason
import dev.bettertripperpod.core.model.Maneuver
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DebugRoutePlaybackTest {
    @Test
    fun explicitElapsedTimePicksEveryStepAndClampsToTheCompletedRun() {
        val steps = DebugRoutePlayback.steps
        var start = 0L
        for ((index, step) in steps.withIndex()) {
            val frame = DebugRoutePlayback.frameAt(start)
            assertEquals(index + 1, frame.stepNumber)
            assertEquals(steps.size, frame.stepCount)
            assertEquals(step, frame.step)
            assertEquals(start, frame.stepStartMillis)
            assertFalse(frame.finished)
            start += step.durationMillis
            assertEquals(step, DebugRoutePlayback.frameAt(start - 1).step)
        }
        assertEquals(DebugRoutePlayback.durationMillis, start)
        assertEquals(0L, DebugRoutePlayback.frameAt(-1).elapsedMillis)
        val completed = DebugRoutePlayback.frameAt(Long.MAX_VALUE)
        assertEquals(start, completed.elapsedMillis)
        assertEquals(steps.last(), completed.step)
        assertTrue(completed.finished)
    }

    @Test
    fun fixtureExercisesAllManeuversAndSeparatesTripAndStepDistance() {
        val steps = DebugRoutePlayback.steps.associateBy { it.title }
        val maneuvers = steps.values.mapNotNull { (it.reading as? GuidanceReading.Available)?.guidance?.maneuver }
        assertEquals(Maneuver.entries.toSet(), maneuvers.toSet())
        assertEquals(steps.getValue("Attach to trip 1").reading, steps.getValue("Steady leg").reading)
        assertEquals(GuidanceReading.Available(Guidance(Maneuver.STRAIGHT, 260)), steps.getValue("Straight countdown").reading)
        assertEquals(GuidanceReading.Available(Guidance(Maneuver.RIGHT, 107)), steps.getValue("Right turn").reading)
        val tripOnly = steps.getValue("Step distance missing")
        assertEquals("2.1 km", tripOnly.tripDistance)
        assertNull(tripOnly.stepDistance)
        assertEquals(GuidanceReading.Unavailable(GuidanceUnavailableReason.MISSING_DISTANCE), tripOnly.reading)
    }

    @Test
    fun scenariosRestoreTheSameTripAfterAReplacementAndAttachSeparatelyAfterArrival() {
        val steps = DebugRoutePlayback.steps.associateBy { it.title }
        assertEquals(GuidanceReading.Unavailable(GuidanceUnavailableReason.REROUTING), steps.getValue("Wrong turn").reading)
        assertEquals(GuidanceReading.Unavailable(GuidanceUnavailableReason.SOURCE_LOST), steps.getValue("Notification removed").reading)
        assertEquals(GuidanceReading.Unavailable(GuidanceUnavailableReason.STALE), steps.getValue("Delayed old update").reading)
        assertEquals("B", steps.getValue("Replacement notification").source)
        assertEquals(steps.getValue("Attach to trip 1").tripNumber, steps.getValue("Resume trip 1").tripNumber)
        assertNull(steps.getValue("Intermediate stop").reading)
        assertNull(steps.getValue("Trip 1 ended").tripNumber)
        assertEquals(2, steps.getValue("Attach to trip 2").tripNumber)
        assertNull(steps.getValue("Trip 2 cancelled").reading)
    }
}
