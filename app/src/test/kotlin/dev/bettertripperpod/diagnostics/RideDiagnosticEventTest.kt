package dev.bettertripperpod.diagnostics

import dev.bettertripperpod.ble.PodWriteCategory
import dev.bettertripperpod.core.model.GuidanceUnavailableReason
import dev.bettertripperpod.core.model.Guidance
import dev.bettertripperpod.core.model.Maneuver
import dev.bettertripperpod.core.protocol.PodAppearance
import dev.bettertripperpod.core.display.CompassMode
import org.junit.Assert.assertFalse
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class RideDiagnosticEventTest {
    @Test fun compassSetupSeparatesSavedAlignmentFromConfirmedUseWithoutSensorValues() {
        val saved = RideDiagnosticEvent.CompassSetup(CompassSetupAction.CALIBRATION_SAVED, CompassMode.FIXED_MOUNT,
            enabled = true, calibrated = true, confirmed = false)
        assertEquals("Compass setup · calibration saved · mode=fixed mount · enabled=true · calibrated=true · confirmed=false", saved.describe())
        val confirmed = saved.copy(action = CompassSetupAction.CONFIRMATION_ACCEPTED, confirmed = true)
        assertTrue(confirmed.describe().contains("confirmation accepted"))
        assertTrue(confirmed.describe().endsWith("confirmed=true"))
        for (action in CompassSetupAction.entries) for (mode in CompassMode.entries) {
            val row = saved.copy(action = action, mode = mode).describe()
            assertTrue(row.length < 180)
            assertFalse(row.any(Char::isDigit))
        }
    }

    @Test fun timingReportContainsOnlyBoundedLatencyCounters() {
        val row = RideDiagnosticEvent.NavigationTiming(12, 1_125, 201, 18).describe()
        assertEquals("Maps delivery timing · samples=12 · max source age=1125 ms · max transport wait=201 ms · max Android callback=18 ms", row)
        val bounded = RideDiagnosticEvent.NavigationTiming(Int.MAX_VALUE, Long.MAX_VALUE, -1, Long.MAX_VALUE).describe()
        assertTrue(bounded.contains("samples=10000"))
        assertTrue(bounded.contains("max source age=60000 ms"))
        assertTrue(bounded.contains("max transport wait=0 ms"))
        assertTrue(bounded.length < 280)
    }

    @Test fun embeddedFeedDistinguishesWithdrawalsWithoutKeepingDistanceValues() {
        val distances = listOf(
            null to "missing", Double.NaN to "nonfinite", Double.POSITIVE_INFINITY to "nonfinite",
            -1.0 to "negative", (Guidance.MAX_DISTANCE_METERS + 1.0) to "out of range",
            0.0 to "valid", 12345.25 to "valid",
        )
        for ((meters, category) in distances) {
            val feed = RideDiagnosticEvent.EmbeddedMapsFeed.from(
                2, true, false, false, true, true, false, false, meters, null,
            )
            assertEquals(category, feed.distance)
            val row = feed.describe()
            assertTrue(row.contains("mode=navigation · rerouting=true · requested=false · on route=false"))
            assertTrue(row.contains("location pending=true · route present=true"))
            assertTrue(row.contains("distance=$category · extraction=ok"))
            assertFalse(row.contains("12345"))
            assertTrue(row.length <= 280)
        }
        val first = RideDiagnosticEvent.EmbeddedMapsFeed.from(2, false, false, true, false, true, false, false, 30.0, null)
        val next = RideDiagnosticEvent.EmbeddedMapsFeed.from(2, false, false, true, false, true, false, false, 20.0, null)
        assertEquals(first, next) // Changing distance alone does not add another diagnostic row.
    }

    @Test fun embeddedFeedKeepsOnlyControlledModesAndExtractionReasons() {
        val errors = mapOf(
            "missing-guided-state" to "missing guided state", "capture-error" to "capture error",
            "enqueue-rejected" to "enqueue rejected", "delivery-overflow" to "delivery overflow",
            "private destination and exception message" to "other error",
        )
        for ((error, expected) in errors) {
            val feed = RideDiagnosticEvent.EmbeddedMapsFeed.from(
                Int.MAX_VALUE, false, false, false, false, false, false, false, null, error,
            )
            assertEquals("unknown", feed.mode)
            assertEquals(expected, feed.extraction)
            assertFalse(feed.describe().contains("private"))
            assertFalse(feed.describe().contains(Int.MAX_VALUE.toString()))
        }
    }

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
