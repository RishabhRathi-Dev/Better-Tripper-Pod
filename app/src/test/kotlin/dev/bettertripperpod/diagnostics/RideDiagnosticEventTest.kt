package dev.bettertripperpod.diagnostics

import dev.bettertripperpod.ble.PodWriteCategory
import dev.bettertripperpod.core.model.GuidanceUnavailableReason
import dev.bettertripperpod.core.model.Maneuver
import dev.bettertripperpod.core.protocol.PodAppearance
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

    @Test fun reportsMapsDirectionAndPreviewOutcomeWithoutUnknownDrawableText() {
        val main = MapsArrowDiagnostic.from("ic_turn_right", true, "3", "1", "2", null, null)
        val following = MapsArrowDiagnostic.from("private_address", false, "private_route", "99", "0", -1, "9")
        val row = RideDiagnosticEvent.MapsArrows(main, following, Maneuver.LEFT, null, FollowingPreviewStatus.UNRECOGNIZED).describe()
        assertTrue(row.contains("ic_turn_right mirrored (type=3, side=1, subtype=2) → left"))
        assertTrue(row.contains("other artwork (type=?, side=?, subtype=0) → unrecognized"))
        assertFalse(row.contains("private"))
    }

    @Test fun distinguishesSubmissionFromCallbackAndShowsIndependentSmallSlotSelector() {
        val pair = PodArrowDiagnostic(Maneuver.LEFT, Maneuver.EXIT_RIGHT, 0x14, 0x2c)
        val blank = pair.copy(following = null, followingSelector = 0xff.toByte())
        val submitted = RideDiagnosticEvent.DisplaySubmitted(PodWriteCategory.MAPS_DISPLAY, PodAppearance.DAY, pair).describe()
        val completed = RideDiagnosticEvent.DisplayCompleted(PodWriteCategory.MAPS_DISPLAY, PodAppearance.DAY, blank).describe()
        assertTrue(submitted.startsWith("Submitted Maps display write"))
        assertTrue(submitted.contains("main=left (14) · following=exit right (2C)"))
        assertTrue(completed.startsWith("Android completed Maps display write"))
        assertTrue(completed.contains("main=left (14) · following=blank (FF)"))
    }
}
