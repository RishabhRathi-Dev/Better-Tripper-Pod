package dev.bettertripperpod.core.maps

import dev.bettertripperpod.core.model.Guidance
import dev.bettertripperpod.core.model.GuidanceReading
import dev.bettertripperpod.core.model.GuidanceUnavailableReason
import dev.bettertripperpod.core.model.Maneuver
import java.util.Locale

object GuidanceParser {
    /** Use the step distance from an extractor profile that establishes its meaning. */
    fun parse(maneuver: Maneuver?, stepDistanceToken: String?, locale: Locale): GuidanceReading {
        maneuver ?: return GuidanceReading.Unavailable(GuidanceUnavailableReason.UNKNOWN_MANEUVER)
        if (stepDistanceToken != null && stepDistanceToken.length > DistanceParser.MAX_TOKEN_LENGTH) {
            return GuidanceReading.Unavailable(GuidanceUnavailableReason.INVALID_DISTANCE)
        }
        if (stepDistanceToken.isNullOrBlank()) {
            return GuidanceReading.Unavailable(GuidanceUnavailableReason.MISSING_DISTANCE)
        }
        val distanceMeters = DistanceParser.parseMeters(stepDistanceToken, locale)
            ?: return GuidanceReading.Unavailable(GuidanceUnavailableReason.INVALID_DISTANCE)
        return GuidanceReading.Available(Guidance(maneuver, distanceMeters))
    }
}
