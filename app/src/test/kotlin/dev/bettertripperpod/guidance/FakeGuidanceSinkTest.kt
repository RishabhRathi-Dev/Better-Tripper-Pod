package dev.bettertripperpod.guidance

import dev.bettertripperpod.core.model.Guidance
import dev.bettertripperpod.core.model.Maneuver
import dev.bettertripperpod.core.protocol.PodCommand
import dev.bettertripperpod.core.protocol.PodWriteGuard
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class FakeGuidanceSinkTest {
    @Test
    fun replacesChangedStepDistanceAndClearsTheFrameWithoutRetainingAnOldTurn() {
        val sink = FakeGuidanceSink()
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
        val sink = FakeGuidanceSink()
        val guidance = Guidance(Maneuver.RIGHT, 1000)
        sink.setGuidance(guidance)

        val snapshot = sink.snapshot
        val diagnosticCopy = checkNotNull(snapshot.copyFrame())
        diagnosticCopy.fill(0)
        val nextCopy = checkNotNull(snapshot.copyFrame())

        assertNotSame(diagnosticCopy, nextCopy)
        assertTrue(PodWriteGuard.allows(PodCommand.Navigation(guidance), nextCopy))
    }
}
