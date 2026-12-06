package dev.bettertripperpod.core.protocol

import dev.bettertripperpod.core.model.Guidance
import dev.bettertripperpod.core.model.Maneuver
import kotlin.test.*

class ExpandedGuidanceTest {
    @Test fun extendedGuidanceMatchesReferenceSelectorsAndPreservesBlankFields() {
        // Documented large-icon selectors in the append-only maneuver order.
        val expected = listOf(0x16, 0x17, 0x18, 0x19, 0x28, 0x27, 0x2E, 0x2D, 0x1A, 0x3D) +
            (0x0B..0x13) + (0x32..0x3A)
        val extended = Maneuver.entries.filterNot { it.isBaseline }
        assertEquals(expected.size, extended.size)
        for ((index, maneuver) in extended.withIndex()) for (appearance in PodAppearance.entries) {
            val command = PodCommand.Navigation(Guidance(maneuver, 1_234), appearance)
            assertFailsWith<IllegalArgumentException> { PodCodec.encode(command, PodProfile.INITIAL) }
            val frame = PodCodec.encode(command, PodProfile.PARKED_DISPLAY)
            assertEquals(expected[index], frame[2].toInt() and 255)
            assertContentEquals(byteArrayOf(0, 12, 2), frame.copyOfRange(3, 6))
            assertContentEquals(byteArrayOf(-1, -1, -1, 0x41, -1, -1, -1, 0, 0, 0, 0), frame.copyOfRange(7, 18))
            assertTrue(PodCodec.hasValidChecksum(frame))
            assertTrue(PodWriteGuard.allows(command, frame, PodProfile.PARKED_DISPLAY))
            assertFalse(PodWriteGuard.allows(command, frame, PodProfile.INITIAL))
            val altered = frame.copyOf().also { it[7] = 0 }
            assertFalse(PodWriteGuard.allows(command, altered, PodProfile.PARKED_DISPLAY))
        }
    }
}
