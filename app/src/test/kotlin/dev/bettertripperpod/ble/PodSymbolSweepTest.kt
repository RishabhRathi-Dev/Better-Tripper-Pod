package dev.bettertripperpod.ble

import dev.bettertripperpod.ble.PodSymbolSweep.Phase
import dev.bettertripperpod.ble.PodSymbolSweep.Slot
import dev.bettertripperpod.ble.PodSymbolSweep.StopReason
import dev.bettertripperpod.ble.PodSymbolSweep.VisualOutcome
import dev.bettertripperpod.ble.PodSymbolSweep.WriteOutcome
import dev.bettertripperpod.core.model.Guidance
import dev.bettertripperpod.core.model.Maneuver
import dev.bettertripperpod.core.protocol.CompassSector
import dev.bettertripperpod.core.protocol.PodAppearance
import dev.bettertripperpod.core.protocol.PodCodec
import dev.bettertripperpod.core.protocol.PodCommand
import dev.bettertripperpod.core.protocol.PodProfile
import org.junit.Assert.*
import org.junit.Test

class PodSymbolSweepTest {
    @Test fun completeCatalogCoversBothSlotsAndCompassWithoutChangingTheChosenAppearance() {
        for (appearance in PodAppearance.entries) {
            val samples = PodSymbolSweep.samples(appearance)
            assertEquals(54, samples.size)
            assertEquals((0..53).toList(), samples.map { it.index })
            val current = samples.filter { it.slot == Slot.CURRENT }
            val following = samples.filter { it.slot == Slot.FOLLOWING }
            val compass = samples.filter { it.slot == Slot.COMPASS }
            assertEquals(Maneuver.entries, current.map { it.maneuver })
            assertEquals(Maneuver.entries.filterNot { "ROUNDABOUT" in it.name }, following.map { it.maneuver })
            assertEquals(18, current.count { "ROUNDABOUT" in checkNotNull(it.maneuver).name })
            assertEquals(CompassSector.entries, compass.map { it.sector })
            for (sample in current) {
                assertEquals(PodCommand.Navigation(Guidance(checkNotNull(sample.maneuver), 167), appearance), sample.command)
                assertNull(sample.sector)
            }
            for (sample in following) {
                assertEquals(PodCommand.Navigation(Guidance(Maneuver.STRAIGHT, 75), appearance, sample.maneuver), sample.command)
                assertNull(sample.sector)
            }
            for (sample in compass) {
                assertEquals(PodCommand.Compass(checkNotNull(sample.sector), appearance), sample.command)
                assertNull(sample.maneuver)
            }
            for (sample in samples) {
                assertEquals(appearance, sample.command.appearance)
                assertTrue(PodCodec.hasValidChecksum(PodCodec.encode(sample.command, PodProfile.PARKED_DISPLAY)))
            }
        }
    }

    @Test fun threeSecondDwellStartsAtTheFirstCompletionAndRefreshDoesNotExtendIt() {
        val sweep = PodSymbolSweep()
        sweep.start(PodAppearance.DAY, 100)
        val token = current(sweep).token
        assertFalse(sweep.onWriteCompleted(token, 101)) // No accepted submission yet.
        assertFalse(sweep.tick(5_000))
        assertTrue(sweep.onWriteSubmitted(token, 5_100))
        assertFalse(sweep.tick(10_000)) // Submission alone cannot start the display timer.
        assertTrue(sweep.onWriteCompleted(token, 10_100))
        assertEquals(13_100L, sweep.state?.nextAdvanceAtMillis)
        assertFalse(sweep.onWriteSubmitted(token, 12_100))
        assertFalse(sweep.onWriteCompleted(token, 12_101))
        assertEquals(10_100L, current(sweep).completedAtMillis)
        assertFalse(sweep.tick(13_099))
        assertTrue(sweep.tick(13_100))
        assertEquals(1, sweep.state?.activeIndex)
        assertNull(sweep.state?.nextAdvanceAtMillis)
        assertFalse(sweep.tick(60_000)) // A delayed tick never skips unattempted cases.
        assertEquals(1, sweep.state?.activeIndex)
    }

    @Test fun completingAllFiftyFourWritesNeverCreatesVisualPasses() {
        val sweep = PodSymbolSweep()
        sweep.start(PodAppearance.NIGHT, 0)
        var now = 0L
        repeat(54) { index ->
            val sample = current(sweep)
            assertEquals(index, sample.sample.index)
            assertTrue(sweep.onWriteSubmitted(sample.token, now))
            assertTrue(sweep.onWriteCompleted(sample.token, now + 100))
            now += 3_100
            assertTrue(sweep.tick(now))
        }
        val result = checkNotNull(sweep.state)
        assertEquals(Phase.COMPLETED, result.phase)
        assertNull(result.current)
        assertNull(result.activeIndex)
        assertEquals(now, result.endedAtMillis)
        assertNull(result.stopReason)
        assertTrue(result.results.all { it.writeOutcome == WriteOutcome.COMPLETED })
        assertTrue(result.results.all { it.visualOutcome == VisualOutcome.NOT_REVIEWED })
        assertFalse(sweep.tick(now + 10_000))
    }

    @Test fun lateCallbacksAndTokensWithIdenticalNumbersCannotAffectTheActiveCase() {
        val sweep = PodSymbolSweep()
        sweep.start(PodAppearance.DAY, 100)
        val old = current(sweep).token
        sweep.onWriteSubmitted(old, 100)
        sweep.onWriteCompleted(old, 101)
        sweep.tick(3_101)
        val next = current(sweep).token
        val unchanged = sweep.state
        assertFalse(sweep.onWriteSubmitted(old, 3_102))
        assertFalse(sweep.onWriteCompleted(old, -1))
        assertFalse(sweep.fail(old, 3_103))
        assertFalse(sweep.markFailed(old))
        assertSame(unchanged, sweep.state)

        val differentOwner = PodSymbolSweep().apply { start(PodAppearance.DAY, 100) }
        val otherToken = current(differentOwner).token
        assertEquals(old.runId, otherToken.runId)
        assertEquals(old.sampleIndex, otherToken.sampleIndex)
        assertFalse(differentOwner.onWriteSubmitted(old, 101))
        assertTrue(differentOwner.onWriteSubmitted(otherToken, 101))
        assertTrue(sweep.onWriteSubmitted(next, 3_104))
        assertTrue(sweep.onWriteCompleted(next, 3_105))
    }

    @Test fun missingOrWrongMarksOnlyTheDisplayedCaseAndSurvivesAdvancement() {
        val sweep = PodSymbolSweep()
        sweep.start(PodAppearance.DAY, 100)
        val first = current(sweep).token
        assertFalse(sweep.markFailed(first))
        sweep.onWriteSubmitted(first, 100)
        assertFalse(sweep.markFailed(first))
        sweep.onWriteCompleted(first, 101)
        assertTrue(sweep.markFailed(first))
        assertFalse(sweep.markFailed(first))
        assertEquals(WriteOutcome.COMPLETED, current(sweep).writeOutcome)
        assertEquals(VisualOutcome.MISSING_OR_WRONG, current(sweep).visualOutcome)
        sweep.tick(3_101)
        assertFalse(sweep.markFailed(first))
        assertEquals(VisualOutcome.MISSING_OR_WRONG, sweep.state?.results?.first()?.visualOutcome)
        assertEquals(VisualOutcome.NOT_REVIEWED, current(sweep).visualOutcome)
    }

    @Test fun stoppingPreservesCompletedWritesAndLeavesUnattemptedCasesUnattempted() {
        for (completed in listOf(false, true)) {
            val sweep = PodSymbolSweep()
            sweep.start(PodAppearance.DAY, 0)
            val token = current(sweep).token
            sweep.onWriteSubmitted(token, 10)
            if (completed) sweep.onWriteCompleted(token, 20)
            assertTrue(sweep.stop(StopReason.LINK_LOST, 30))
            val result = checkNotNull(sweep.state)
            assertEquals(Phase.STOPPED, result.phase)
            assertEquals(StopReason.LINK_LOST, result.stopReason)
            assertEquals(if (completed) WriteOutcome.COMPLETED else WriteOutcome.INTERRUPTED,
                result.results.first().writeOutcome)
            assertTrue(result.results.drop(1).all { it.writeOutcome == WriteOutcome.NOT_ATTEMPTED })
            assertNull(result.current)
            assertFalse(sweep.onWriteCompleted(token, 40))
        }
        val neverSubmitted = PodSymbolSweep().apply { start(PodAppearance.DAY, 100) }
        assertTrue(neverSubmitted.stop(StopReason.LEFT_BENCH, 101))
        assertTrue(checkNotNull(neverSubmitted.state).results.all { it.writeOutcome == WriteOutcome.NOT_ATTEMPTED })
    }

    @Test fun writeFailureStopsWithoutPretendingFollowingCasesWereAttempted() {
        val sweep = PodSymbolSweep()
        sweep.start(PodAppearance.DAY, 100)
        val token = current(sweep).token
        sweep.onWriteSubmitted(token, 100)
        sweep.onWriteCompleted(token, 101)
        sweep.markFailed(token)
        assertTrue(sweep.fail(token, 200)) // A later watchdog refresh can fail.
        val result = checkNotNull(sweep.state)
        assertEquals(StopReason.WRITE_FAILED, result.stopReason)
        assertEquals(WriteOutcome.FAILED, result.results.first().writeOutcome)
        assertEquals(101L, result.results.first().completedAtMillis)
        assertEquals(VisualOutcome.MISSING_OR_WRONG, result.results.first().visualOutcome)
        assertTrue(result.results.drop(1).all { it.writeOutcome == WriteOutcome.NOT_ATTEMPTED })
        assertFalse(sweep.fail(token, 201))
    }

    @Test fun restartHasFreshTokensFrozenAppearanceAndDoesNotModifyThePreviousSnapshot() {
        val sweep = PodSymbolSweep()
        val initial = sweep.start(PodAppearance.DAY, 100)
        val oldToken = current(sweep).token
        assertSame(initial, sweep.start(PodAppearance.NIGHT, 200))
        sweep.onWriteSubmitted(oldToken, 200)
        sweep.stop(StopReason.USER_STOPPED, 201)
        val saved = checkNotNull(sweep.state)
        val next = sweep.start(PodAppearance.NIGHT, 300)
        assertTrue(next.runId > saved.runId)
        assertEquals(PodAppearance.NIGHT, next.appearance)
        assertTrue(next.results.all { it.sample.command.appearance == PodAppearance.NIGHT })
        assertFalse(sweep.onWriteCompleted(oldToken, 301))
        assertEquals(WriteOutcome.INTERRUPTED, saved.results.first().writeOutcome)
        assertEquals(WriteOutcome.NOT_ATTEMPTED, next.results.first().writeOutcome)
        assertEquals(WriteOutcome.NOT_ATTEMPTED, initial.results.first().writeOutcome)
    }

    @Test fun regressingClockInterruptsPendingWriteInsteadOfAdvancing() {
        val sweep = PodSymbolSweep()
        sweep.start(PodAppearance.DAY, 1_000)
        val token = current(sweep).token
        sweep.onWriteSubmitted(token, 1_010)
        assertFalse(sweep.onWriteCompleted(token, 1_009))
        assertEquals(StopReason.CLOCK_INVALID, sweep.state?.stopReason)
        assertEquals(1_010L, sweep.state?.endedAtMillis)
        assertEquals(WriteOutcome.INTERRUPTED, sweep.state?.results?.first()?.writeOutcome)
        assertNull(sweep.state?.results?.first()?.completedAtMillis)
    }

    private fun current(sweep: PodSymbolSweep) = checkNotNull(sweep.state?.current)
}
