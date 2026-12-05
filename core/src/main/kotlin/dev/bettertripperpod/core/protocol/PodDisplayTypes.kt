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

    enum class RoundaboutDirection(internal val baseSelector: Int) {
        CLOCKWISE(0x0A),
        COUNTERCLOCKWISE(0x31),
    }

    data class NumberedRoundabout(val direction: RoundaboutDirection, val exit: Int) : ExpandedManeuver {
        init {
            require(exit in 1..9)
        }
    }
}
