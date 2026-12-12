package dev.bettertripperpod.ble

import dev.bettertripperpod.ble.PodBenchWriteScope.Completion
import dev.bettertripperpod.ble.PodBenchWriteScope.Submission
import dev.bettertripperpod.core.display.AutomaticPodAppearance
import dev.bettertripperpod.core.model.Guidance
import dev.bettertripperpod.core.model.Maneuver
import dev.bettertripperpod.core.protocol.PodAppearance
import dev.bettertripperpod.core.protocol.PodCodec
import dev.bettertripperpod.core.protocol.PodCommand
import dev.bettertripperpod.core.protocol.PodProfile
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PodBenchReferenceScreensTest {
    @Test
    fun documentedCatalogUsesTheIntendedFieldsAndStaysOutsideLiveWrites() {
        val entries = PodBenchSymbols.entries
        assertEquals(entries.size, entries.map { it.label }.toSet().size)
        assertEquals(entries.size, entries.map { it.command }.toSet().size)
        val large = mutableSetOf<Int>()
        val following = mutableSetOf<Int>()
        val sectors = mutableSetOf<Int>()
        for (symbol in entries) {
            val command = symbol.command
            val frame = PodCodec.encodeDisplayPreview(command)
            assertTrue(symbol.label, PodBenchReferenceScreens.allows(command, frame))
            assertTrue(symbol.label, PodCodec.hasValidChecksum(frame))
            assertEquals(0.toByte(), frame[6])
            assertArrayEquals(byteArrayOf(-1, -1, -1), frame.copyOfRange(11, 14))
            val scope = PodBenchWriteScope<PodCommand>(PodProfile.INITIAL)
            assertEquals(Submission.INVALID_FRAME, scope.submit(command, command, frame, 1_200, 1_000) {
                error("A catalog frame reached a normal write")
            })
            when (command) {
                is PodCommand.ExpandedNavigation -> {
                    large += frame[2].toInt() and 0xFF
                    assertArrayEquals(byteArrayOf(0, 0xA7.toByte(), 1), frame.copyOfRange(3, 6))
                    assertEquals((-1).toByte(), frame[7])
                }
                is PodCommand.LanePreview -> {
                    following += frame[7].toInt() and 0xFF
                    assertArrayEquals(byteArrayOf(0x09, 0, 75, 1), frame.copyOfRange(2, 6))
                }
                is PodCommand.Compass -> {
                    sectors += frame[14].toInt() and 0xFF
                    assertEquals(0x41.toByte(), frame[2])
                    assertEquals((-1).toByte(), frame[7])
                }
                is PodCommand.Navigation -> error("The catalog cannot replace the bench's evidence samples")
            }
        }
        val expectedLarge = (0x01..0x13).toSet() - 0x09 + (0x16..0x1B) + (0x1D..0x22) +
            (0x27..0x28) + (0x2D..0x3A) + (0x3C..0x3F)
        assertEquals(expectedLarge, large)
        assertEquals(setOf(0x2B, 0x2C), following)
        assertEquals((1..8).map { it * 0x10 }.toSet(), sectors)
    }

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
    fun everyLibraryTemplateSupportsBothThemesWithoutChangingItsPayloadOrAllowlist() {
        for (symbol in PodBenchSymbols.entries) {
            val day = PodCodec.encodeDisplayPreview(symbol.command)
            val night = AutomaticPodAppearance.withAppearance(symbol.command, PodAppearance.NIGHT)
            val frame = PodCodec.encodeDisplayPreview(night)
            assertTrue(symbol.label, PodBenchReferenceScreens.supports(night))
            assertTrue(symbol.label, PodBenchReferenceScreens.allows(night, frame))
            assertEquals(1.toByte(), frame[6])
            for (index in 0 until 18) if (index != 6) assertEquals(symbol.label, day[index], frame[index])
            val modified = frame.copyOf().apply {
                this[11] = 0
                val crc = PodCodec.crc16CcittFalse(this, 18)
                this[18] = (crc ushr 8).toByte()
                this[19] = crc.toByte()
            }
            assertFalse(PodBenchReferenceScreens.allows(night, modified))
        }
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
