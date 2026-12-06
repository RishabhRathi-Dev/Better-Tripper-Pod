package dev.bettertripperpod.maps

import dev.bettertripperpod.core.maps.RecordedEmulatorMapsProfile
import dev.bettertripperpod.core.model.Guidance
import dev.bettertripperpod.core.model.GuidanceReading
import dev.bettertripperpod.core.model.Maneuver
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MapsContinuationReviewTest {
    @Test
    fun replacementBetweenReviewAndCommitCannotInheritContinuityForTheSameTurn() {
        val guidance = Guidance(Maneuver.LEFT, 140)
        val bitmap = RecordedEmulatorMapsProfile.Bitmap(90, 90, "a".repeat(64))
        val offered = MapsAttachment.ContinuationReview(guidance, 7, "reviewed-source", "profile", bitmap, observedAtMillis = 100)
        val cue = EmulatorMapsProfile.Cue(GuidanceReading.Available(guidance), bitmap = bitmap)
        assertTrue(offered.stillMatches("reviewed-source", "profile", cue))
        assertFalse(offered.stillMatches("replacement-source", "profile", cue))
        assertFalse(offered.stillMatches("reviewed-source", "changed-profile", cue))
        assertFalse(offered.stillMatches("reviewed-source", "profile", cue.copy(bitmap = bitmap.copy(fingerprint = "b".repeat(64)))))
        assertFalse(offered.stillMatches("reviewed-source", "profile", cue.copy(reading = GuidanceReading.Available(Guidance(Maneuver.RIGHT, 140)))))
    }
}
