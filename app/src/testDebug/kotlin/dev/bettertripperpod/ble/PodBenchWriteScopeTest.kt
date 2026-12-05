package dev.bettertripperpod.ble

import dev.bettertripperpod.ble.PodBenchWriteScope.Completion
import dev.bettertripperpod.ble.PodBenchWriteScope.Completion.Failure
import dev.bettertripperpod.ble.PodBenchWriteScope.Submission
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
