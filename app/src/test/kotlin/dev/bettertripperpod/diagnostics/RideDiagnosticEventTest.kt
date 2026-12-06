package dev.bettertripperpod.diagnostics

import dev.bettertripperpod.core.model.GuidanceUnavailableReason
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RideDiagnosticEventTest {
    @Test
    fun mapsCueReportsOnlyValidatedBitmapMetadata() {
        val cue = RideDiagnosticEvent.MapsCue(
            fresh = true,
            reason = GuidanceUnavailableReason.UNKNOWN_MANEUVER,
            verifiedFixture = false,
            bitmapWidth = 90,
            bitmapHeight = 90,
            bitmapDigest = "a".repeat(64),
        )
        assertTrue(cue.describe().contains("90×90 · SHA-256"))
        assertTrue(cue.describe().contains("unknown maneuver"))
        assertFalse(cue.copy(bitmapWidth = 513).describe().contains("SHA-256"))
        val privateText = "unexpected user text"
        assertFalse(cue.copy(bitmapDigest = privateText).describe().contains(privateText))
    }
}
