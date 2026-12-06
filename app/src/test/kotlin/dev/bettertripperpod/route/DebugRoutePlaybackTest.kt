package dev.bettertripperpod.route

import dev.bettertripperpod.core.maps.MapsTripPhase
import dev.bettertripperpod.core.model.Guidance
import dev.bettertripperpod.core.model.GuidanceReading
import dev.bettertripperpod.core.model.GuidanceUnavailableReason
import dev.bettertripperpod.core.model.Maneuver
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertNotEquals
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
        assertEquals(Maneuver.entries.filter { it.isBaseline }.toSet(), maneuvers.toSet())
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

    @Test
    fun sameAttachmentSpansTwoStopsButNeverDisplaysAnOldLegWhilePaused() {
        var elapsed = 0L
        val frames = DebugRoutePlayback.steps.associate { step ->
            val frame = DebugRoutePlayback.frameAt(elapsed)
            elapsed += step.durationMillis
            step.title to frame.mirror
        }
        val initial = frames.getValue("Attach to trip 1")
        assertEquals(MapsTripPhase.GUIDING, initial.phase)
        for (stop in listOf("Intermediate stop", "Second intermediate stop")) {
            val paused = frames.getValue(stop)
            assertEquals(MapsTripPhase.PAUSED_AT_STOP, paused.phase)
            assertEquals(initial.generation, paused.generation)
            assertNull(paused.guidance)
        }
        for (continuation in listOf("Resume trip 1", "Resume final leg")) {
            val resumed = frames.getValue(continuation)
            assertEquals(MapsTripPhase.GUIDING, resumed.phase)
            assertEquals(initial.generation, resumed.generation)
        }
        assertNull(frames.getValue("Delayed old update").guidance)
        assertNull(frames.getValue("Trip 1 ended").generation)
        assertNotEquals(initial.generation, frames.getValue("Attach to trip 2").generation)
    }
}
