package dev.bettertripperpod.core.protocol

import dev.bettertripperpod.core.model.Guidance
import dev.bettertripperpod.core.model.Maneuver
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

class FollowingNavigationTest {
    @Test
    fun absentFollowingPreservesExistingFramesAndPositionalAppearance() {
        val guidance = Guidance(Maneuver.LEFT, 167)
        val day = PodCommand.Navigation(guidance)
        val night = PodCommand.Navigation(guidance, PodAppearance.NIGHT)
        assertEquals(day, PodCommand.Navigation(guidance, following = null))
        assertEquals(night, PodCommand.Navigation(guidance, PodAppearance.NIGHT, null))
        assertContentEquals(
            "10 11 14 00 A7 01 00 FF FF FF 41 FF FF FF 00 00 00 00 A7 EB".hexBytes(),
            PodCodec.encode(day),
        )
        assertContentEquals(
            "10 11 14 00 A7 01 01 FF FF FF 41 FF FF FF 00 00 00 00 A4 9E".hexBytes(),
            PodCodec.encode(night, PodProfile.PARKED_DISPLAY),
        )
    }

    @Test
    fun matchesIndependentSyntheticFollowingFrames() {
        // Synthetic layouts, not captures or rendering evidence. CRC expectations
        // were calculated with Python binascii.crc_hqx(bytes.fromhex(payload), 0xffff)
        // independently of PodCodec. Existing independent CRC corpus is unchanged.
        val cases = listOf(
            PodCommand.Navigation(Guidance(Maneuver.LEFT, 167), following = Maneuver.RIGHT) to
                "10 11 14 00 A7 01 00 15 FF FF 41 FF FF FF 00 00 00 00 C2 D3",
            PodCommand.Navigation(Guidance(Maneuver.LEFT, 167), PodAppearance.NIGHT, Maneuver.KEEP_LEFT) to
                "10 11 14 00 A7 01 01 2B FF FF 41 FF FF FF 00 00 00 00 6D 9B",
            PodCommand.Navigation(Guidance(Maneuver.RIGHT, 2_542), following = Maneuver.CLOCKWISE_ROUNDABOUT_9) to
                "10 11 15 00 19 02 00 13 FF FF 41 FF FF FF 00 00 00 00 B8 EC",
            PodCommand.Navigation(Guidance(Maneuver.LEFT, 0), following = Maneuver.DESTINATION) to
                "10 11 14 00 00 01 00 00 FF FF 41 FF FF FF 00 00 00 00 A4 57",
        )
        for ((command, expected) in cases) {
            val frame = PodCodec.encode(command, PodProfile.PARKED_DISPLAY)
            assertContentEquals(expected.hexBytes(), frame, command.toString())
            assertContentEquals(frame, PodCodec.encodeDisplayPreview(command))
            assertTrue(PodWriteGuard.allows(command, frame, PodProfile.PARKED_DISPLAY))
            assertFalse(PodWriteGuard.allows(command, frame))
        }
    }

    @Test
    fun mapsAllTypedSmallSlotCandidatesWithoutChangingOtherFields() {
        // Pinned catalog order, including the small-slot keep/exit exceptions.
        val selectors = listOf(
            0x09, 0x14, 0x15, 0x00, 0x16, 0x17, 0x18, 0x19,
            0x2B, 0x2C, 0x2B, 0x2C, 0x1A, 0x3D,
        ) + (0x0B..0x13) + (0x32..0x3A)
        assertEquals(32, selectors.size)
        assertEquals(selectors.size, Maneuver.entries.size)
        for ((maneuver, selector) in Maneuver.entries.zip(selectors)) for (appearance in PodAppearance.entries) {
            assertEquals(selector, PodFollowingManeuver.selector(maneuver).toInt() and 255, maneuver.name)
            val base = PodCommand.Navigation(Guidance(Maneuver.RIGHT, 1_234), appearance)
            val command = base.copy(following = maneuver)
            val frame = PodCodec.encode(command, PodProfile.PARKED_DISPLAY)
            val baseline = PodCodec.encode(base, PodProfile.PARKED_DISPLAY)
            assertEquals(selector, frame[7].toInt() and 255)
            assertContentEquals(baseline.copyOfRange(0, 7), frame.copyOfRange(0, 7))
            assertContentEquals(
                byteArrayOf(-1, -1, 0x41, -1, -1, -1, 0, 0, 0, 0),
                frame.copyOfRange(8, 18),
            )
            assertTrue(PodCodec.hasValidChecksum(frame))
        }
    }

    @Test
    fun initialProfileRejectsEveryFollowingCandidateEvenWithBaselineCurrent() {
        for (current in Maneuver.entries.filter { it.isBaseline }) {
            val baseline = PodCommand.Navigation(Guidance(current, 75))
            assertTrue(PodWriteGuard.allows(baseline, PodCodec.encode(baseline)))
            for (following in Maneuver.entries) {
                val command = baseline.copy(following = following)
                val candidate = PodCodec.encodeDisplayPreview(command)
                assertFailsWith<IllegalArgumentException> { PodCodec.encode(command, PodProfile.INITIAL) }
                assertFalse(PodWriteGuard.allows(command, candidate, PodProfile.INITIAL))
            }
        }
    }

    @Test
    fun canonicalGuardRejectsBorrowedLargeSelectorsAndAlteredOptionalFields() {
        for ((following, wrongLarge) in listOf(
            Maneuver.KEEP_LEFT to 0x28, Maneuver.KEEP_RIGHT to 0x27,
            Maneuver.EXIT_LEFT to 0x2E, Maneuver.EXIT_RIGHT to 0x2D,
        )) {
            val command = PodCommand.Navigation(Guidance(Maneuver.LEFT, 75), following = following)
            val frame = PodCodec.encode(command, PodProfile.PARKED_DISPLAY)
            val altered = frame.copyOf().apply { this[7] = wrongLarge.toByte() }
            repairChecksum(altered)
            assertTrue(PodCodec.hasValidChecksum(altered))
            assertFalse(PodWriteGuard.allows(command, altered, PodProfile.PARKED_DISPLAY))
        }
        val command = PodCommand.Navigation(Guidance(Maneuver.LEFT, 75), following = Maneuver.RIGHT)
        val frame = PodCodec.encode(command, PodProfile.PARKED_DISPLAY)
        for (index in 7..17) {
            val altered = frame.copyOf().apply { this[index] = (this[index].toInt() xor 1).toByte() }
            repairChecksum(altered)
            assertTrue(PodCodec.hasValidChecksum(altered))
            assertFalse(PodWriteGuard.allows(command, altered, PodProfile.PARKED_DISPLAY), "altered byte $index")
        }
    }

    @Test
    fun followingReplacementAndWithdrawalChangeCommandAndCanonicalFrame() {
        val original = PodCommand.Navigation(Guidance(Maneuver.LEFT, 75), following = Maneuver.RIGHT)
        val replacement = original.copy(following = Maneuver.LEFT)
        val withdrawn = original.copy(following = null)
        assertNotEquals(original, replacement)
        assertNotEquals(original, withdrawn)
        assertEquals(original.guidance, replacement.guidance)
        val originalFrame = PodCodec.encode(original, PodProfile.PARKED_DISPLAY)
        val replacementFrame = PodCodec.encode(replacement, PodProfile.PARKED_DISPLAY)
        val withdrawnFrame = PodCodec.encode(withdrawn, PodProfile.PARKED_DISPLAY)
        assertFalse(originalFrame.contentEquals(replacementFrame))
        assertFalse(originalFrame.contentEquals(withdrawnFrame))
        assertEquals(0xFF, withdrawnFrame[7].toInt() and 255)
        assertContentEquals(PodCodec.encode(PodCommand.Navigation(original.guidance)), withdrawnFrame)
        assertFalse(PodWriteGuard.allows(withdrawn, originalFrame, PodProfile.PARKED_DISPLAY))
        assertFalse(PodWriteGuard.allows(original, withdrawnFrame, PodProfile.PARKED_DISPLAY))
    }

    private fun repairChecksum(frame: ByteArray) {
        val checksum = PodCodec.crc16CcittFalse(frame, length = 18)
        frame[18] = (checksum ushr 8).toByte()
        frame[19] = checksum.toByte()
    }

    private fun String.hexBytes() = split(' ').map { it.toInt(16).toByte() }.toByteArray()
}
