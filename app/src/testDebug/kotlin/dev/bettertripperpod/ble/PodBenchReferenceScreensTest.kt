package dev.bettertripperpod.ble

import dev.bettertripperpod.ble.PodBenchWriteScope.Completion
import dev.bettertripperpod.ble.PodBenchWriteScope.Submission
import dev.bettertripperpod.core.model.Guidance
import dev.bettertripperpod.core.model.Maneuver
import dev.bettertripperpod.core.protocol.CompassSector
import dev.bettertripperpod.core.protocol.PodAppearance
import dev.bettertripperpod.core.protocol.PodCodec
import dev.bettertripperpod.core.protocol.PodCommand
import dev.bettertripperpod.core.protocol.PodProfile
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PodBenchReferenceScreensTest {
    @Test
    fun onlyExplicitBenchSubmissionAcceptsTheTwoReferenceFrames() {
        for (command in listOf(PodBenchReferenceScreens.SOUTHEAST_NIGHT, PodBenchReferenceScreens.LEFT_167_NIGHT)) {
            val frame = PodCodec.encodeDisplayPreview(command)
            val normal = PodBenchWriteScope<PodCommand>(PodProfile.INITIAL)
            assertEquals(Submission.INVALID_FRAME, normal.submit(command, command, frame, 1_200, 1_000) {
                error("A reference frame reached a normal write")
            })

            val bench = PodBenchWriteScope<PodCommand>(PodProfile.INITIAL).apply { discovered(1_000) }
            assertEquals(Submission.DISPLAY_WITHDRAWN, bench.submitReferenceScreen(command, command, frame, 1_200, 1_000, { false }) {
                error("A withdrawn reference frame reached the platform")
            })
            assertNull(bench.pending)
            var submitted = 0
            assertEquals(Submission.ACCEPTED, bench.submitReferenceScreen(command, command, frame, 1_220, 1_000, { true }) {
                submitted++
                true
            })
            assertEquals(1, submitted)
            assertEquals(3_720L, bench.pending?.expiresAt)
            assertEquals(Completion.Succeeded(command), bench.complete(1_250, matchesTarget = true, succeeded = true))
            assertEquals(1_450L, bench.permittedAt(1_000))
        }
    }

    @Test
    fun rechecksTypedFixtureAndEveryByteEvenWithValidChecksum() {
        val command = PodBenchReferenceScreens.LEFT_167_NIGHT
        val frame = PodCodec.encodeDisplayPreview(command)
        assertTrue(PodBenchReferenceScreens.allows(command, frame))
        assertFalse(PodBenchReferenceScreens.allows(PodBenchReferenceScreens.SOUTHEAST_NIGHT, frame))
        for (variant in listOf(
            command.copy(appearance = PodAppearance.DAY),
            command.copy(guidance = Guidance(Maneuver.RIGHT, 167)),
            command.copy(guidance = Guidance(Maneuver.LEFT, 168)),
            PodBenchReferenceScreens.SOUTHEAST_NIGHT.copy(sector = CompassSector.EAST),
        )) {
            val unsupported = PodCodec.encodeDisplayPreview(variant)
            val scope = PodBenchWriteScope<PodCommand>(PodProfile.INITIAL)
            assertFalse(PodBenchReferenceScreens.supports(variant))
            assertEquals(Submission.INVALID_FRAME, scope.submitReferenceScreen(variant, variant, unsupported, 1_200, 1_000, { true }) {
                error("An unsupported typed reference frame reached the platform")
            })
        }

        val changed = frame.copyOf().apply {
            this[11] = 0
            val crc = PodCodec.crc16CcittFalse(this, length = 18)
            this[18] = (crc ushr 8).toByte()
            this[19] = crc.toByte()
        }
        assertTrue(PodCodec.hasValidChecksum(changed))
        val scope = PodBenchWriteScope<PodCommand>(PodProfile.INITIAL)
        assertEquals(Submission.INVALID_FRAME, scope.submitReferenceScreen(command, command, changed, 1_200, 1_000, { true }) {
            error("A modified reference frame reached the platform")
        })
    }

    @Test
    fun referenceClockRequestIsConsumedByOneWriteOrAnyDisplayOnTheLink() {
        val clock = PodBenchReferenceClock()
        val writes = PodBenchWriteScope<PodCommand>(PodProfile.INITIAL)
        val command = PodCommand.Clock(13, 55)
        assertTrue(clock.request())
        assertFalse(clock.request())
        clock.cancelRequest()
        assertTrue(clock.request())
        assertEquals(Submission.ACCEPTED, writes.submit(
            command, command, PodCodec.encode(command), 1_200, 1_000, stillEligible = { clock.requested },
        ) { clock.consume(); true })
        assertEquals(Completion.Succeeded(command), writes.complete(1_250, matchesTarget = true, succeeded = true))
        assertFalse(clock.request())
        clock.cancelRequest()
        assertFalse(clock.available)

        val afterDisplay = PodBenchReferenceClock()
        afterDisplay.consume()
        assertFalse(afterDisplay.request())
        assertFalse(afterDisplay.requested)
    }
}
