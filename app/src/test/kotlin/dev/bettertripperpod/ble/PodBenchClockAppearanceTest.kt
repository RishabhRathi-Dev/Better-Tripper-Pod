package dev.bettertripperpod.ble

import dev.bettertripperpod.core.protocol.PodAppearance
import dev.bettertripperpod.core.protocol.PodCodec
import dev.bettertripperpod.core.protocol.PodCommand
import dev.bettertripperpod.core.protocol.PodProfile
import dev.bettertripperpod.core.protocol.PodWriteGuard
import org.junit.Assert.*
import org.junit.Test

class PodBenchClockAppearanceTest {
    private val clock = PodCommand.Clock(13, 55)

    @Test fun nightExperimentChangesOnlyByteSixAndChecksum() {
        // Synthetic experiment, not a hardware capture. CRC independently computed with crc_hqx.
        val frame = PodBenchClockAppearance.encode(clock, PodAppearance.NIGHT)
        assertArrayEquals("50 0D 37 00 00 00 01 00 00 00 00 00 00 00 00 00 00 00 96 45".bytes(), frame)
        assertTrue(PodCodec.hasValidChecksum(frame))
        val normal = PodCodec.encode(clock)
        assertEquals(listOf(6, 18, 19), frame.indices.filter { frame[it] != normal[it] })
        assertTrue(PodBenchClockAppearance.allows(clock, PodAppearance.NIGHT, frame))
        assertFalse(PodWriteGuard.allows(clock, frame, PodProfile.PARKED_DISPLAY))
        assertArrayEquals("50 0D 37 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 95 30".bytes(), PodCodec.encode(clock))
    }

    @Test fun standardComparisonIsExactlyNormalSyncIncludingTimeBoundaries() {
        for (time in listOf(PodCommand.Clock(0, 0), PodCommand.Clock(12, 0), clock, PodCommand.Clock(23, 59))) {
            assertArrayEquals(PodCodec.encode(time), PodBenchClockAppearance.encode(time, PodAppearance.DAY))
            val night = PodBenchClockAppearance.encode(time, PodAppearance.NIGHT)
            assertEquals(time.hour.toByte(), night[1])
            assertEquals(time.minute.toByte(), night[2])
            assertTrue(PodCodec.hasValidChecksum(night))
        }
    }

    @Test fun experimentGuardRejectsOtherFieldsEvenWithRecomputedChecksum() {
        val original = PodBenchClockAppearance.encode(clock, PodAppearance.NIGHT)
        for (index in 0..17) {
            val altered = original.copyOf()
            altered[index] = (altered[index].toInt() xor 1).toByte()
            val crc = PodCodec.crc16CcittFalse(altered, 18)
            altered[18] = (crc ushr 8).toByte()
            altered[19] = crc.toByte()
            assertTrue(PodCodec.hasValidChecksum(altered))
            assertFalse("Altered byte $index", PodBenchClockAppearance.allows(clock, PodAppearance.NIGHT, altered))
        }
        assertFalse(PodBenchClockAppearance.allows(clock, PodAppearance.DAY, original))
        assertFalse(PodBenchClockAppearance.allows(clock, PodAppearance.NIGHT, original.copyOf(19)))
        assertFalse(PodBenchClockAppearance.allows(PodCommand.Clock(24, 0), PodAppearance.NIGHT, original))
    }

    @Test fun onlyExplicitTestSubmissionMayDispatchNightClockPacket() {
        val frame = PodBenchClockAppearance.encode(clock, PodAppearance.NIGHT)
        val ordinary = PodBenchWriteScope<String>(PodProfile.PARKED_DISPLAY)
        assertEquals(PodBenchWriteScope.Submission.INVALID_FRAME,
            ordinary.submit("normal", clock, frame, 1_200, 1_000) { error("Ordinary clock accepted test byte") })

        val experimental = PodBenchWriteScope<String>(PodProfile.PARKED_DISPLAY)
        experimental.discovered(1_000)
        var calls = 0
        assertEquals(PodBenchWriteScope.Submission.ACCEPTED,
            experimental.submitClockAppearanceTest("night", clock, PodAppearance.NIGHT, frame, 1_200, 1_000,
                stillEligible = { true }) { assertArrayEquals(frame, it); calls++; true })
        assertEquals(1, calls)
        assertEquals("night", experimental.pending?.operation)
        assertEquals(PodBenchWriteScope.Completion.Succeeded("night"), experimental.complete(1_210, true, true))
        assertEquals(1_410L, experimental.permittedAt(0))
    }

    @Test fun revokedBenchRequestDoesNotDispatchOrLeaveAPendingWrite() {
        val scope = PodBenchWriteScope<String>(PodProfile.PARKED_DISPLAY)
        val frame = PodBenchClockAppearance.encode(clock, PodAppearance.NIGHT)
        assertEquals(PodBenchWriteScope.Submission.DISPLAY_WITHDRAWN,
            scope.submitClockAppearanceTest("night", clock, PodAppearance.NIGHT, frame, 1_200, 1_000,
                stillEligible = { false }) { error("Revoked request dispatched") })
        assertNull(scope.pending)
    }

    private fun String.bytes() = split(' ').map { it.toInt(16).toByte() }.toByteArray()
}
