package dev.bettertripperpod.maps

import dev.bettertripperpod.core.model.Guidance
import dev.bettertripperpod.core.model.GuidanceReading

/** Historical notification fixtures only. The app receives typed guidance directly from Maps. */
internal object EmulatorMapsProfile {
    data class Cue(
        val reading: GuidanceReading,
        val verifiedPhoneFixture: Boolean = false,
        val customMapping: MapsSymbolMapping? = null,
    )
}

internal object TargetMapsApproval {
    fun fixedFixtureGuidance(cue: EmulatorMapsProfile.Cue): Guidance? {
        if (cue.customMapping != null) return null
        return (cue.reading as? GuidanceReading.Available)?.guidance?.takeIf { it.maneuver.isBaseline }
    }
}
