package dev.bettertripperpod.core.model

enum class Maneuver(val displayLabel: String) {
    STRAIGHT("Straight"),
    LEFT("Left"),
    RIGHT("Right"),
    DESTINATION("Destination"),
    SHARP_LEFT("Sharp left"),
    SHARP_RIGHT("Sharp right"),
    SLIGHT_LEFT("Slight left"),
    SLIGHT_RIGHT("Slight right"),
    KEEP_LEFT("Keep left"),
    KEEP_RIGHT("Keep right"),
    EXIT_LEFT("Exit left"),
    EXIT_RIGHT("Exit right"),
    CLOCKWISE_U_TURN("Clockwise U-turn"),
    COUNTERCLOCKWISE_U_TURN("Counterclockwise U-turn"),
    CLOCKWISE_ROUNDABOUT_1("Clockwise roundabout, exit 1"),
    CLOCKWISE_ROUNDABOUT_2("Clockwise roundabout, exit 2"),
    CLOCKWISE_ROUNDABOUT_3("Clockwise roundabout, exit 3"),
    CLOCKWISE_ROUNDABOUT_4("Clockwise roundabout, exit 4"),
    CLOCKWISE_ROUNDABOUT_5("Clockwise roundabout, exit 5"),
    CLOCKWISE_ROUNDABOUT_6("Clockwise roundabout, exit 6"),
    CLOCKWISE_ROUNDABOUT_7("Clockwise roundabout, exit 7"),
    CLOCKWISE_ROUNDABOUT_8("Clockwise roundabout, exit 8"),
    CLOCKWISE_ROUNDABOUT_9("Clockwise roundabout, exit 9"),
    COUNTERCLOCKWISE_ROUNDABOUT_1("Counterclockwise roundabout, exit 1"),
    COUNTERCLOCKWISE_ROUNDABOUT_2("Counterclockwise roundabout, exit 2"),
    COUNTERCLOCKWISE_ROUNDABOUT_3("Counterclockwise roundabout, exit 3"),
    COUNTERCLOCKWISE_ROUNDABOUT_4("Counterclockwise roundabout, exit 4"),
    COUNTERCLOCKWISE_ROUNDABOUT_5("Counterclockwise roundabout, exit 5"),
    COUNTERCLOCKWISE_ROUNDABOUT_6("Counterclockwise roundabout, exit 6"),
    COUNTERCLOCKWISE_ROUNDABOUT_7("Counterclockwise roundabout, exit 7"),
    COUNTERCLOCKWISE_ROUNDABOUT_8("Counterclockwise roundabout, exit 8"),
    COUNTERCLOCKWISE_ROUNDABOUT_9("Counterclockwise roundabout, exit 9");

    val isBaseline: Boolean get() = ordinal < 4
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
