package dev.bettertripperpod.maps

import dev.bettertripperpod.core.model.Guidance
import dev.bettertripperpod.core.model.GuidanceReading
import dev.bettertripperpod.core.model.GuidanceUnavailableReason
import dev.bettertripperpod.core.model.Maneuver
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class TargetMapsApprovalTest {
    @Test
    fun customCorrectionCannotGrantBlanketApprovalForItsManeuver() {
        val guidance = Guidance(Maneuver.RIGHT, 120)
        val cue = EmulatorMapsProfile.Cue(GuidanceReading.Available(guidance))
        assertEquals(guidance, TargetMapsApproval.fixedFixtureGuidance(cue))
        val custom = MapsSymbolMapping(MapsSymbolKey(90, 90, "a".repeat(64)), Maneuver.RIGHT)
        assertNull(TargetMapsApproval.fixedFixtureGuidance(cue.copy(customMapping = custom)))
    }

    @Test
    fun expandedOrUnknownCuesRequireTheirExactCustomMapping() {
        val expanded = EmulatorMapsProfile.Cue(GuidanceReading.Available(Guidance(Maneuver.SHARP_LEFT, 80)))
        assertNull(TargetMapsApproval.fixedFixtureGuidance(expanded))
        val unknown = EmulatorMapsProfile.Cue(GuidanceReading.Unavailable(GuidanceUnavailableReason.UNKNOWN_MANEUVER))
        assertNull(TargetMapsApproval.fixedFixtureGuidance(unknown))
    }
}
