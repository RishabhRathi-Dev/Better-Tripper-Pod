package dev.bettertripperpod.ble

import dev.bettertripperpod.ble.PodBenchWriteScope.Completion
import dev.bettertripperpod.ble.PodBenchWriteScope.Completion.Failure
import dev.bettertripperpod.ble.PodBenchWriteScope.Submission
import dev.bettertripperpod.core.model.Guidance
import dev.bettertripperpod.core.model.Maneuver
import dev.bettertripperpod.core.protocol.PodCodec
import dev.bettertripperpod.core.protocol.PodCommand
import dev.bettertripperpod.core.protocol.PodProfile
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class PodBenchWriteScopeTest {
    @Test
    fun discoveryAndCompletionApplyTheFloorAndAllowLongerPhaseGaps() {
        val link = WriteFixture()
        assertEquals(1_200L, link.writes.permittedAt(0))
        assertEquals(Submission.ACCEPTED, link.send(now = 1_200))
        assertEquals(3_700L, link.writes.pending?.expiresAt)
        assertEquals(Completion.Succeeded(PodCommand.KeepAlive), link.complete(now = 1_250))
        assertEquals(1_250L, link.writes.lastCompletedAt)
        assertEquals(1_450L, link.writes.permittedAt(0))
        assertEquals(1_600L, link.writes.permittedAt(1_600))
        assertEquals(Submission.ACCEPTED, link.send(now = 1_600, dueAt = 1_600))
        assertEquals(2, link.platformCalls)
    }

    @Test
    fun earlyAndOverlappingWritesFailBeforeCallingThePlatform() {
        val early = WriteFixture()
        assertEquals(Submission.BLOCKED, early.send(now = 1_199))
        assertEquals(Submission.BLOCKED, early.send(now = 1_500))
        assertEquals(0, early.platformCalls)

        val inFlight = WriteFixture()
        assertEquals(Submission.ACCEPTED, inFlight.send(now = 1_200))
        assertEquals(Submission.BLOCKED, inFlight.send(now = 1_500))
        assertEquals(Failure.STOPPED, inFlight.complete(now = 1_501))
        assertEquals(1, inFlight.platformCalls)

        val scheduled = WriteFixture()
        assertEquals(Submission.ACCEPTED, scheduled.send(now = 1_200))
        assertEquals(Completion.Succeeded(PodCommand.KeepAlive), scheduled.complete(now = 1_250))
        assertEquals(Submission.BLOCKED, scheduled.send(now = 1_500, dueAt = 1_501))
        assertEquals(1, scheduled.platformCalls)
    }

    @Test
    fun timedOutWritesAndLateCallbacksCannotUnlockAStoppedConnection() {
        val stalled = WriteFixture()
        assertEquals(Submission.ACCEPTED, stalled.send(now = 1_200))
        assertFalse(stalled.writes.expireIfDue(3_699))
        assertTrue(stalled.writes.expireIfDue(3_700))
        assertNull(stalled.writes.pending)

        val replacement = WriteFixture()
        assertEquals(Submission.ACCEPTED, replacement.send(now = 3_750))
        assertEquals(Failure.STOPPED, stalled.complete(now = 3_800))
        assertEquals(PodCommand.KeepAlive, replacement.writes.pending?.operation)
        assertEquals(Submission.BLOCKED, stalled.send(now = 3_800))
        assertEquals(1, stalled.platformCalls)
        assertEquals(Completion.Succeeded(PodCommand.KeepAlive), replacement.complete(now = 3_801))

        val late = WriteFixture()
        assertEquals(Submission.ACCEPTED, late.send(now = 1_200))
        assertEquals(Failure.TIMED_OUT, late.complete(now = 3_700))
        assertEquals(Submission.BLOCKED, late.send(now = 3_900))
        assertEquals(1, late.platformCalls)
    }

    @Test
    fun failedAndUnexpectedCompletionsStopSubsequentWrites() {
        val failure = WriteFixture()
        assertEquals(Submission.ACCEPTED, failure.send(now = 1_200))
        assertEquals(Failure.FAILED, failure.complete(now = 1_210, succeeded = false))
        assertEquals(Submission.BLOCKED, failure.send(now = 1_500))
        assertEquals(1, failure.platformCalls)

        val mismatched = WriteFixture()
        assertEquals(Submission.ACCEPTED, mismatched.send(now = 1_200))
        assertEquals(Failure.WRONG_TARGET, mismatched.complete(now = 1_210, matchesTarget = false))
        assertEquals(Failure.STOPPED, mismatched.complete(now = 1_220))
        assertEquals(Submission.BLOCKED, mismatched.send(now = 1_500))
        assertEquals(1, mismatched.platformCalls)

        val orphan = WriteFixture()
        assertEquals(Failure.NO_PENDING, orphan.complete(now = 1_250))
        assertEquals(Submission.BLOCKED, orphan.send(now = 1_500))
        assertEquals(0, orphan.platformCalls)
    }

    @Test
    fun explicitStopAndPlatformRejectionInvalidateTheScope() {
        val stopped = WriteFixture()
        assertEquals(Submission.ACCEPTED, stopped.send(now = 1_200))
        stopped.writes.stop()
        assertEquals(Failure.STOPPED, stopped.complete(now = 1_240))
        assertEquals(Submission.BLOCKED, stopped.send(now = 1_500))
        assertEquals(1, stopped.platformCalls)

        val rejected = WriteFixture { false }
        assertEquals(Submission.PLATFORM_REJECTED, rejected.send(now = 1_200))
        assertNull(rejected.writes.pending)
        assertEquals(Submission.BLOCKED, rejected.send(now = 1_500))
        assertEquals(1, rejected.platformCalls)

        val failed = WriteFixture { error("Fake Android write exception") }
        assertThrows(IllegalStateException::class.java) { failed.send(now = 1_200) }
        assertNull(failed.writes.pending)
        assertEquals(Submission.BLOCKED, failed.send(now = 1_500))
        assertEquals(1, failed.platformCalls)
    }

    @Test
    fun invalidLengthChecksumAndCommandNeverReachThePlatform() {
        val corrupt = PodCodec.encode(PodCommand.KeepAlive).also { it[19] = 0 }
        val wrongCommand = PodCodec.encode(PodCommand.Resume)
        for (frame in listOf(ByteArray(19), corrupt, wrongCommand)) {
            val link = WriteFixture()
            assertEquals(Submission.INVALID_FRAME, link.send(now = 1_200, frame = frame))
            assertEquals(Submission.BLOCKED, link.send(now = 1_300))
            assertEquals(0, link.platformCalls)
        }
    }

    @Test
    fun handingOffAnInFlightSampleRetainsPacingAndDoesNotConfirmAReselection() {
        val writes = PodBenchWriteScope<PodCommand>(PodProfile.INITIAL).apply { discovered(1_000) }
        val bench = PodBenchDisplay()
        val sample = PodCommand.Navigation(Guidance(Maneuver.LEFT, 167))
        val sampleFrame = PodCodec.encode(sample)
        val mapsFrame = PodCommand.Navigation(Guidance(Maneuver.LEFT, 320))
        val sent = mutableListOf<PodCommand>()

        bench.select(sample)
        assertEquals(Submission.ACCEPTED, writes.submit(sample, sample, sampleFrame, 1_200, bench.refresh.dueAt) {
            bench.submitted(sample)
            bench.refresh.submitted(1_200)
            sent.add(sample)
        })

        // The request is withdrawn while the same link still awaits the platform callback.
        bench.select(null)
        assertEquals(sample, writes.pending?.operation)
        assertNull(bench.command)
        bench.select(sample)
        assertEquals(Completion.Succeeded(sample), writes.complete(1_250, matchesTarget = true, succeeded = true))
        bench.completed()
        assertNull(bench.confirmable)
        assertEquals(1_450L, writes.permittedAt(0))

        val mirror = PodMirrorWriteState(7, "remembered") { _, _ -> true }
        assertNull(mirror.navigationAt(1_450))
        assertTrue(mirror.replace(7, mapsFrame.guidance, 3_000, 1_450))
        assertEquals(Submission.ACCEPTED, writes.submit(mapsFrame, mapsFrame, PodCodec.encode(mapsFrame), 1_450, 0) {
            sent.add(mapsFrame)
        })
        assertEquals(listOf(sample, mapsFrame), sent)
    }

    @Test
    fun timedAppearanceCheckExpiresAndCannotApproveANavigationIcon() {
        val bench = PodBenchDisplay()
        val sample = PodCommand.Navigation(Guidance(Maneuver.LEFT, 167))
        bench.select(sample, expiresAt = 7_200)

        bench.submitted(sample)
        bench.completed()
        assertNull(bench.confirmable)
        assertTrue(bench.isCurrent(sample, now = 7_199))
        assertFalse(bench.expireIfDue(7_199))

        assertFalse(bench.isCurrent(sample, now = 7_200))
        assertTrue(bench.expireIfDue(7_200))
        assertNull(bench.command)
        assertNull(bench.expiresAt)

        bench.select(sample)
        bench.submitted(sample)
        bench.completed()
        assertEquals(Maneuver.LEFT, bench.confirmable)
    }

    @Test
    fun keepaliveCallbacksDoNotMoveTheActiveScreenRefreshDeadline() {
        val link = WriteFixture()
        val display = PodDisplayRefresh()
        display.submitted(1_500)
        assertEquals(Submission.ACCEPTED, link.send(now = 3_200))
        assertEquals(Completion.Succeeded(PodCommand.KeepAlive), link.complete(now = 3_250))

        assertEquals(5_250L, link.writes.keepaliveAt)
        assertEquals(3_500L, display.dueAt)
        assertEquals(3_500L, link.writes.permittedAt(display.dueAt))
    }

    private class WriteFixture(private val dispatch: () -> Boolean = { true }) {
        val writes = PodBenchWriteScope<PodCommand>(PodProfile.INITIAL).apply { discovered(1_000) }
        var platformCalls = 0
            private set

        fun send(now: Long, dueAt: Long = 0, frame: ByteArray = PodCodec.encode(PodCommand.KeepAlive)): Submission =
            writes.submit(PodCommand.KeepAlive, PodCommand.KeepAlive, frame, now, dueAt) {
                platformCalls++
                dispatch()
            }

        fun complete(now: Long, matchesTarget: Boolean = true, succeeded: Boolean = true): Completion<PodCommand> =
            writes.complete(now, matchesTarget, succeeded)
    }
}
