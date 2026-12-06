package dev.bettertripperpod.core.model

enum class Maneuver {
    STRAIGHT,
    LEFT,
    RIGHT,
    DESTINATION,
}

data class Guidance(val maneuver: Maneuver, val distanceMeters: Int) {
    init {
        require(distanceMeters in 0..MAX_DISTANCE_METERS)
    }

    companion object {
        // The last displayable tenth of a kilometre starts at 6,553,500 m.
        const val MAX_DISTANCE_METERS = 0xFFFF * 100 + 99
    }
}

enum class GuidanceUnavailableReason {
    UNKNOWN_MANEUVER,
    MISSING_DISTANCE,
    INVALID_DISTANCE,
    UNSUPPORTED_LAYOUT,
    PHONE_APPROVAL_REQUIRED,
    REROUTING,
    SOURCE_LOST,
    STALE,
}

sealed interface GuidanceReading {
    data class Available(val guidance: Guidance) : GuidanceReading
    data class Unavailable(val reason: GuidanceUnavailableReason) : GuidanceReading
}
