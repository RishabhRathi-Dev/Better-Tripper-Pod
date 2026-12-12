package dev.bettertripperpod.guidance

import dev.bettertripperpod.core.maps.MapsTripCandidate
import dev.bettertripperpod.core.maps.MapsTripSession
import dev.bettertripperpod.core.model.Guidance
import dev.bettertripperpod.core.model.GuidanceReading
import dev.bettertripperpod.core.model.Maneuver
import dev.bettertripperpod.core.protocol.PodCommand
import dev.bettertripperpod.core.protocol.PodWriteGuard
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalTime

class FakeGuidanceSinkTest {
    @Test
    fun aClockBoundaryUpdatesTheFrameWithoutChangingOrResurrectingGuidance() {
        var localTime = LocalTime.of(18, 59)
        val sink = FakeGuidanceSink { localTime }
        val guidance = Guidance(Maneuver.LEFT, 150)
        sink.setGuidance(guidance)
        val snapshot = sink.snapshot
        val day = checkNotNull(snapshot.copyFrame())
        localTime = LocalTime.of(19, 0)
        val night = checkNotNull(snapshot.copyFrame())
        assertEquals(0.toByte(), day[6])
        assertEquals(1.toByte(), night[6])
        for (index in 0 until 18) if (index != 6) assertEquals(day[index], night[index])
        assertSame(snapshot, sink.snapshot)
        assertEquals(guidance, sink.snapshot.guidance)
        sink.setGuidance(null)
        localTime = LocalTime.of(7, 0)
        assertNull(sink.snapshot.copyFrame())
    }

    @Test
    fun previewsEveryTypedManeuverWithoutGrantingHardwareApproval() {
        val sink = FakeGuidanceSink { LocalTime.NOON }
        for (maneuver in Maneuver.entries) {
            val guidance = Guidance(maneuver, 167)
            sink.setGuidance(guidance)
            assertEquals(guidance, sink.snapshot.guidance)
            assertTrue(PodWriteGuard.allows(PodCommand.Navigation(guidance), checkNotNull(sink.snapshot.copyFrame()),
                dev.bettertripperpod.core.protocol.PodProfile.PARKED_DISPLAY))
        }
    }
    @Test
    fun replacesChangedStepDistanceAndClearsTheFrameWithoutRetainingAnOldTurn() {
        val sink = FakeGuidanceSink { LocalTime.NOON }
        val empty = sink.snapshot
        assertNull(empty.guidance)
        assertNull(empty.copyFrame())
        assertEquals(0L, empty.revision)

        val firstStep = Guidance(Maneuver.LEFT, 167)
        sink.setGuidance(firstStep)
        val first = sink.snapshot
        assertEquals(firstStep, first.guidance)
        assertEquals(1L, first.revision)
        assertTrue(PodWriteGuard.allows(PodCommand.Navigation(firstStep), checkNotNull(first.copyFrame())))

        sink.setGuidance(firstStep.copy())
        assertSame(first, sink.snapshot)

        val nextStep = firstStep.copy(distanceMeters = 90)
        sink.setGuidance(nextStep)
        val next = sink.snapshot
        assertEquals(nextStep, next.guidance)
        assertEquals(2L, next.revision)
        assertTrue(PodWriteGuard.allows(PodCommand.Navigation(nextStep), checkNotNull(next.copyFrame())))

        sink.setGuidance(null)
        val cleared = sink.snapshot
        assertNull(cleared.guidance)
        assertNull(cleared.copyFrame())
        assertEquals(3L, cleared.revision)
        sink.setGuidance(null)
        assertSame(cleared, sink.snapshot)
    }

    @Test
    fun diagnosticReaderReceivesAnOwnedFrameCopy() {
        val sink = FakeGuidanceSink { LocalTime.NOON }
        val guidance = Guidance(Maneuver.RIGHT, 1000)
        sink.setGuidance(guidance)

        val snapshot = sink.snapshot
        val diagnosticCopy = checkNotNull(snapshot.copyFrame())
        diagnosticCopy.fill(0)
        val nextCopy = checkNotNull(snapshot.copyFrame())

        assertNotSame(diagnosticCopy, nextCopy)
        assertTrue(PodWriteGuard.allows(PodCommand.Navigation(guidance), nextCopy))
    }

    @Test
    fun oneAttachmentClearsAndResumesTheFakeDisplayAcrossTwoVerifiedStops() {
        val trip = MapsTripSession(maxGuidanceAgeMillis = 30, recoveryWindowMillis = 10)
        val sink = FakeGuidanceSink { LocalTime.NOON }
        val first = Guidance(Maneuver.RIGHT, 30)
        val next = Guidance(Maneuver.LEFT, 90)
        val last = Guidance(Maneuver.RIGHT, 55)
        val candidate = MapsTripCandidate("first", GuidanceReading.Available(first), 99)
        val generation = checkNotNull(trip.attach(listOf(candidate), nowMillis = 100))

        fun show(guidance: Guidance?) {
            sink.setGuidance(trip.state.guidance)
            assertEquals(guidance, sink.snapshot.guidance)
            if (guidance == null) {
                assertNull(sink.snapshot.copyFrame())
            } else {
                assertTrue(PodWriteGuard.allows(PodCommand.Navigation(guidance), checkNotNull(sink.snapshot.copyFrame())))
                assertEquals(generation, trip.state.generation)
            }
        }

        show(first)
        trip.pauseAtVerifiedStop(generation, 1, "first", 101)
        show(null)
        trip.remove(generation, 2, "first", 102)
        trip.update(generation, 3, "first", GuidanceReading.Available(next), 200, 200)
        show(null)
        trip.update(generation, 4, "second", GuidanceReading.Available(next), 201, 201, sameTripVerified = true)
        show(next)
        trip.pauseAtVerifiedStop(generation, 5, "second", 202)
        show(null)
        trip.update(generation, 6, "second", GuidanceReading.Available(last), 300, 300, sameTripVerified = true)
        show(last)
        trip.end(generation, 7, "second")
        trip.update(generation, 8, "second", GuidanceReading.Available(first), 310, 310, sameTripVerified = true)
        show(null)
        assertNull(trip.state.generation)
    }
}
