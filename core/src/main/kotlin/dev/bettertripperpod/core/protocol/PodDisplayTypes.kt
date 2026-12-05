package dev.bettertripperpod.core.protocol

enum class PodAppearance(internal val flag: Byte) {
    DAY(0x00),
    NIGHT(0x01),
}

enum class CompassSector(internal val selector: Byte) {
    NORTH(0x10),
    NORTHEAST(0x50),
    EAST(0x20),
    SOUTHEAST(0x70),
    SOUTH(0x40),
    SOUTHWEST(0x80.toByte()),
    WEST(0x30),
    NORTHWEST(0x60),
}

/** Reference large-icon candidates. Maps and physical Pod mappings require their own evidence. */
sealed interface ExpandedManeuver {
    enum class Arrow(internal val selector: Byte) : ExpandedManeuver {
        SHARP_LEFT(0x16),
        SHARP_RIGHT(0x17),
        SLIGHT_LEFT(0x18),
        SLIGHT_RIGHT(0x19),
        KEEP_LEFT(0x28),
        KEEP_RIGHT(0x27),
        EXIT_LEFT(0x2E),
        EXIT_RIGHT(0x2D),
        CLOCKWISE_U_TURN(0x1A),
        COUNTERCLOCKWISE_U_TURN(0x3D),
    }

    /** Documented current-slot candidates exposed for parked symbol inspection. */
    enum class CatalogIcon(internal val selector: Byte) : ExpandedManeuver {
        DESTINATION_ON_LEFT(0x01),
        DESTINATION_ON_RIGHT(0x02),
        RIGHT_SIDE_MERGE(0x03),
        LEFT_SIDE_MERGE(0x04),
        FORK_RIGHT(0x05),
        FORK_LEFT(0x06),
        OFF_RAMP_RIGHT(0x07),
        OFF_RAMP_LEFT(0x08),
        MERGE(0x1B),
        ON_RAMP_RIGHT(0x1D),
        REFERENCE_1E(0x1E),
        REFERENCE_1F(0x1F),
        SLIGHT_LEFT_ON_RAMP(0x20),
        SHARP_RIGHT_ON_RAMP(0x21),
        SHARP_LEFT_ON_RAMP(0x22),
        KEEP_RIGHT_OFF_RAMP(0x2F),
        KEEP_LEFT_OFF_RAMP(0x30),
        DEPART_MARKER(0x3C),
        BOAT_FERRY(0x3E),
        RAIL_FERRY(0x3F),
    }

    enum class RoundaboutDirection(internal val baseSelector: Int) : ExpandedManeuver {
        CLOCKWISE(0x0A),
        COUNTERCLOCKWISE(0x31),
    }

    data class NumberedRoundabout(val direction: RoundaboutDirection, val exit: Int) : ExpandedManeuver {
        init {
            require(exit in 1..9)
        }
    }
}

enum class PodLaneCue(internal val selector: Byte) {
    LEFT(0x2B),
    RIGHT(0x2C),
}
