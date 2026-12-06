package dev.bettertripperpod.core.protocol

import dev.bettertripperpod.core.model.Guidance
import dev.bettertripperpod.core.model.Maneuver
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class PodCodecTest {
    @Test
    fun matchesExternalCrcCheckVector() {
        assertEquals(0x29B1, PodCodec.crc16CcittFalse("123456789".encodeToByteArray()))
    }

    @Test
    fun matchesDocumentedFixedFrames() {
        assertFrame(PodCommand.ShowPin, "21 01 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 50 A7")
        assertFrame(PodCommand.Resume, "21 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 40 45")
        assertFrame(PodCommand.KeepAlive, "03 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 45 D9")
        assertFrame(PodCommand.Clock(13, 55), "50 0D 37 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 95 30")
    }

    @Test
    fun preservesLeadingZerosAndPadsTheSyntheticShortPin() {
        val syntheticProfile = PodProfile(pinLength = 4)
        val shortPin = PodCommand.SubmitPin("0123")
        val frame = PodCodec.encode(shortPin, syntheticProfile)

        assertContentEquals(
            "20 30 31 32 33 00 00 00 00 00 00 00 00 00 00 00 00 00 17 91".hexBytes(),
            frame,
        )
        assertTrue(PodWriteGuard.allows(shortPin, frame, syntheticProfile))
        assertFalse(PodWriteGuard.allows(shortPin, frame))
        assertFailsWith<IllegalArgumentException> { PodCodec.encode(shortPin) }

        val sixDigitPin = PodCommand.SubmitPin("001234")
        val initialFrame = PodCodec.encode(sixDigitPin)
        assertContentEquals("20 30 30 31 32 33 34 00".hexBytes(), initialFrame.copyOfRange(0, 8))
        assertTrue(PodWriteGuard.allows(sixDigitPin, initialFrame))
        assertFailsWith<IllegalArgumentException> { PodCodec.encode(PodCommand.SubmitPin("١٢٣٤٥٦")) }
    }

    @Test
    fun matchesSyntheticNavigationFrameWithBlankOptionalFields() {
        assertFrame(
            PodCommand.Navigation(Guidance(Maneuver.LEFT, 167)),
            "10 11 14 00 A7 01 00 FF FF FF 41 FF FF FF 00 00 00 00 A7 EB",
        )
    }

    @Test
    fun compassPreviewMatchesTheReferenceHardwareFixtureAndRequiresTheParkedProfile() {
        val compass = PodCommand.Compass(CompassSector.SOUTHEAST, PodAppearance.NIGHT)
        assertContentEquals(
            "10 11 41 00 00 00 01 FF 00 00 00 FF FF FF 70 00 00 00 CE D1".hexBytes(),
            PodCodec.encodeDisplayPreview(compass),
        )
        val selectors = listOf(0x10, 0x50, 0x20, 0x70, 0x40, 0x80, 0x30, 0x60)
        assertEquals(selectors.size, CompassSector.entries.size)
        for ((sector, selector) in CompassSector.entries.zip(selectors)) {
            val command = PodCommand.Compass(sector)
            val frame = PodCodec.encodeDisplayPreview(command)
            assertEquals(selector, frame[14].toInt() and 0xFF)
            assertTrue(PodCodec.hasValidChecksum(frame))
            assertFalse(PodWriteGuard.allows(command, frame))
        }
        val frame = PodCodec.encodeDisplayPreview(compass)
        assertFailsWith<IllegalArgumentException> { PodCodec.encode(compass) }
        assertFalse(PodWriteGuard.allows(compass, frame))
        val parked = PodProfile.PARKED_DISPLAY
        assertContentEquals(frame, PodCodec.encode(compass, parked))
        assertTrue(PodWriteGuard.allows(compass, frame, parked))
        val inconsistent = frame.copyOf().apply { this[14] = 0x10 }
        repairChecksum(inconsistent)
        assertFalse(PodWriteGuard.allows(compass, inconsistent, parked))
    }

    @Test
    fun nightNavigationChangesTheAppearanceByteAndChecksumOnly() {
        val day = PodCommand.Navigation(Guidance(Maneuver.LEFT, 167))
        val night = day.copy(appearance = PodAppearance.NIGHT)
        val dayFrame = PodCodec.encode(day)
        val nightFrame = PodCodec.encodeDisplayPreview(night)
        val expected = dayFrame.copyOf().apply { this[6] = 1 }
        repairChecksum(expected)
        assertContentEquals(dayFrame, PodCodec.encodeDisplayPreview(day))
        assertContentEquals(expected, nightFrame)
        assertFailsWith<IllegalArgumentException> { PodCodec.encode(night) }
        assertFalse(PodWriteGuard.allows(night, nightFrame))
        assertFalse(PodWriteGuard.allows(day, nightFrame))
        assertTrue(PodWriteGuard.allows(night, nightFrame, PodProfile.PARKED_DISPLAY))
        assertFalse(PodWriteGuard.allows(day, nightFrame, PodProfile.PARKED_DISPLAY))
    }

    @Test
    fun expandedPreviewKeepsExactLargeIconCandidatesAndRequiresNumberedExitDirection() {
        val arrows = listOf(0x16, 0x17, 0x18, 0x19, 0x28, 0x27, 0x2E, 0x2D, 0x1A, 0x3D)
        assertEquals(arrows.size, ExpandedManeuver.Arrow.entries.size)
        val candidates = ExpandedManeuver.Arrow.entries.zip(arrows) +
            (1..9).map { ExpandedManeuver.NumberedRoundabout(ExpandedManeuver.RoundaboutDirection.CLOCKWISE, it) to 0x0A + it } +
            (1..9).map { ExpandedManeuver.NumberedRoundabout(ExpandedManeuver.RoundaboutDirection.COUNTERCLOCKWISE, it) to 0x31 + it }
        val baseline = PodCodec.encode(PodCommand.Navigation(Guidance(Maneuver.LEFT, 167)))
        for ((candidate, selector) in candidates) {
            val command = PodCommand.ExpandedNavigation(candidate, 167)
            val frame = PodCodec.encodeDisplayPreview(command)
            val expected = baseline.copyOf().apply { this[2] = selector.toByte() }
            repairChecksum(expected)
            assertContentEquals(expected, frame)
            assertFalse(PodWriteGuard.allows(command, frame))
            assertFalse(PodWriteGuard.allows(command, frame, PodProfile.PARKED_DISPLAY))
        }
        assertFailsWith<IllegalArgumentException> {
            ExpandedManeuver.NumberedRoundabout(ExpandedManeuver.RoundaboutDirection.CLOCKWISE, 0)
        }
        assertFailsWith<IllegalArgumentException> {
            ExpandedManeuver.NumberedRoundabout(ExpandedManeuver.RoundaboutDirection.COUNTERCLOCKWISE, 10)
        }
        assertFailsWith<IllegalArgumentException> { PodCommand.ExpandedNavigation(ExpandedManeuver.Arrow.KEEP_LEFT, -1) }
    }

    @Test
    fun encodesOnlyTheFourCandidateArrows() {
        val icons = mapOf(
            Maneuver.STRAIGHT to 0x09,
            Maneuver.LEFT to 0x14,
            Maneuver.RIGHT to 0x15,
            Maneuver.DESTINATION to 0x00,
        )
        assertEquals(icons.keys, Maneuver.entries.filter { it.isBaseline }.toSet())
        for ((maneuver, icon) in icons) {
            val command = PodCommand.Navigation(Guidance(maneuver, 100))
            val frame = PodCodec.encode(command)
            assertEquals(icon, frame[2].toInt())
            assertTrue(PodWriteGuard.allows(command, frame))
        }
    }

    @Test
    fun usesBigEndianDistanceAndChangesUnitsAtOneKilometer() {
        assertContentEquals("00 00 01".hexBytes(), distanceBytes(0))
        assertContentEquals("03 E7 01".hexBytes(), distanceBytes(999))
        assertContentEquals("00 0A 02".hexBytes(), distanceBytes(1000))
        assertContentEquals("00 0A 02".hexBytes(), distanceBytes(1099))
        assertContentEquals("FF FF 02".hexBytes(), distanceBytes(Guidance.MAX_DISTANCE_METERS))
        assertFailsWith<IllegalArgumentException> { Guidance(Maneuver.LEFT, -1) }
        assertFailsWith<IllegalArgumentException> {
            Guidance(Maneuver.LEFT, Guidance.MAX_DISTANCE_METERS + 1)
        }
    }

    @Test
    fun rejectsReferenceCaptureWithNightAndTripSummaryDespiteCorrectCrc() {
        // Upstream Pod capture, kept for checksum comparison only.
        val capture = "10 11 14 00 A7 01 01 FF FF FF 41 00 19 02 00 00 00 00 19 1A".hexBytes()
        assertTrue(PodCodec.hasValidChecksum(capture))
        assertFalse(PodWriteGuard.allows(PodCommand.Navigation(Guidance(Maneuver.LEFT, 167)), capture))
    }

    @Test
    fun rejectsWrongCommandLengthChecksumAndEveryAlteredPayloadByte() {
        val command = PodCommand.Navigation(Guidance(Maneuver.LEFT, 167))
        val frame = PodCodec.encode(command)

        assertFalse(PodWriteGuard.allows(PodCommand.KeepAlive, frame))
        assertFalse(PodWriteGuard.allows(command, frame.copyOf(19)))
        assertFalse(PodWriteGuard.allows(command, frame.copyOf(21)))
        assertFalse(PodWriteGuard.allows(command, frame.copyOf().apply { this[19] = 0 }))

        for (index in 0..17) {
            val altered = frame.copyOf()
            altered[index] = (altered[index].toInt() xor 1).toByte()
            repairChecksum(altered)
            assertTrue(PodCodec.hasValidChecksum(altered))
            assertFalse(PodWriteGuard.allows(command, altered), "accepted an altered byte at $index")
        }
    }

    @Test
    fun rejectsInvalidClockFieldsAndReturnsOwnedFrames() {
        assertFailsWith<IllegalArgumentException> { PodCodec.encode(PodCommand.Clock(-1, 0)) }
        assertFailsWith<IllegalArgumentException> { PodCodec.encode(PodCommand.Clock(24, 0)) }
        assertFailsWith<IllegalArgumentException> { PodCodec.encode(PodCommand.Clock(23, 60)) }

        val command = PodCommand.Clock(23, 59)
        val frame = PodCodec.encode(command)
        val damaged = PodCodec.encode(command)
        damaged[0] = 0
        assertTrue(PodWriteGuard.allows(command, frame))
        assertFalse(PodWriteGuard.allows(PodCommand.Clock(23, 60), frame))
        assertFalse(PodWriteGuard.allows(command, damaged))
    }

    private fun assertFrame(command: PodCommand, hex: String) {
        val frame = PodCodec.encode(command)
        assertContentEquals(hex.hexBytes(), frame)
        assertTrue(PodWriteGuard.allows(command, frame))
    }

    private fun distanceBytes(meters: Int) =
        PodCodec.encode(PodCommand.Navigation(Guidance(Maneuver.LEFT, meters))).copyOfRange(3, 6)

    private fun repairChecksum(frame: ByteArray) {
        val checksum = PodCodec.crc16CcittFalse(frame, length = 18)
        frame[18] = (checksum ushr 8).toByte()
        frame[19] = checksum.toByte()
    }

    private fun String.hexBytes() = split(' ').map { it.toInt(16).toByte() }.toByteArray()
}
