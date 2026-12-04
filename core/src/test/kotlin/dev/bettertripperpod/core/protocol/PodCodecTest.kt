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
    fun encodesOnlyTheFourCandidateArrows() {
        val icons = mapOf(
            Maneuver.STRAIGHT to 0x09,
            Maneuver.LEFT to 0x14,
            Maneuver.RIGHT to 0x15,
            Maneuver.DESTINATION to 0x00,
        )
        assertEquals(icons.keys, Maneuver.entries.toSet())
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
