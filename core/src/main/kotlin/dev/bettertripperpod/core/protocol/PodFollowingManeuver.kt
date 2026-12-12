package dev.bettertripperpod.core.protocol

import dev.bettertripperpod.core.model.Maneuver

/**
 * Documented candidates for byte 7 of the navigation frame, not hardware approval.
 *
 * The pinned reference uses small keep/exit glyphs 2B/2C instead of the large-slot
 * selectors. Other entries follow the documented icon families, with explicit
 * U-turn direction and roundabout exit. See docs/pod-resources.md and the pinned
 * TripperProtocol.nextManeuverByte reference in docs/upstream-comparison.md.
 * The rider's Pod renders following roundabouts without an exit number. These
 * selectors retain the route meaning; only the main slot is tested for numbers.
 * The application decides which candidates to allow and tracks rendering evidence
 * separately for each slot. This helper does not choose when the secondary arrow
 * appears or encode a second distance.
 */
object PodFollowingManeuver {
    fun selector(maneuver: Maneuver): Byte = when (maneuver) {
        Maneuver.STRAIGHT -> 0x09
        Maneuver.LEFT -> 0x14
        Maneuver.RIGHT -> 0x15
        Maneuver.DESTINATION -> 0x00
        Maneuver.SHARP_LEFT -> 0x16
        Maneuver.SHARP_RIGHT -> 0x17
        Maneuver.SLIGHT_LEFT -> 0x18
        Maneuver.SLIGHT_RIGHT -> 0x19
        Maneuver.KEEP_LEFT, Maneuver.EXIT_LEFT -> 0x2B
        Maneuver.KEEP_RIGHT, Maneuver.EXIT_RIGHT -> 0x2C
        Maneuver.CLOCKWISE_U_TURN -> 0x1A
        Maneuver.COUNTERCLOCKWISE_U_TURN -> 0x3D
        Maneuver.CLOCKWISE_ROUNDABOUT_1 -> 0x0B
        Maneuver.CLOCKWISE_ROUNDABOUT_2 -> 0x0C
        Maneuver.CLOCKWISE_ROUNDABOUT_3 -> 0x0D
        Maneuver.CLOCKWISE_ROUNDABOUT_4 -> 0x0E
        Maneuver.CLOCKWISE_ROUNDABOUT_5 -> 0x0F
        Maneuver.CLOCKWISE_ROUNDABOUT_6 -> 0x10
        Maneuver.CLOCKWISE_ROUNDABOUT_7 -> 0x11
        Maneuver.CLOCKWISE_ROUNDABOUT_8 -> 0x12
        Maneuver.CLOCKWISE_ROUNDABOUT_9 -> 0x13
        Maneuver.COUNTERCLOCKWISE_ROUNDABOUT_1 -> 0x32
        Maneuver.COUNTERCLOCKWISE_ROUNDABOUT_2 -> 0x33
        Maneuver.COUNTERCLOCKWISE_ROUNDABOUT_3 -> 0x34
        Maneuver.COUNTERCLOCKWISE_ROUNDABOUT_4 -> 0x35
        Maneuver.COUNTERCLOCKWISE_ROUNDABOUT_5 -> 0x36
        Maneuver.COUNTERCLOCKWISE_ROUNDABOUT_6 -> 0x37
        Maneuver.COUNTERCLOCKWISE_ROUNDABOUT_7 -> 0x38
        Maneuver.COUNTERCLOCKWISE_ROUNDABOUT_8 -> 0x39
        Maneuver.COUNTERCLOCKWISE_ROUNDABOUT_9 -> 0x3A
    }
}
