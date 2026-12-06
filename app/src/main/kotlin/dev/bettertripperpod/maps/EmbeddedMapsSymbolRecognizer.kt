package dev.bettertripperpod.maps

import dev.bettertripperpod.core.model.Maneuver

internal data class EmbeddedSymbolMapping(val symbolKey: String, val maneuver: Maneuver, val enabled: Boolean = true)

/** Symbol semantics for the pinned Maps profile, independent of the Pod display slot. */
internal object EmbeddedMapsSymbolRecognizer {
    fun resolve(step: EmbeddedMapsStep, correction: EmbeddedSymbolMapping?): Maneuver? =
        if (correction == null) recognize(step) else correction.maneuver.takeIf {
            correction.enabled && correction.symbolKey == step.symbolKey && step.permitsMapping(it)
        }

    // Maps 11.129.0103 rmn.g reuses the same artwork for different step types.
    // bnjf, bsyo and bsyp supply the serialized type, side and subtype numbers.
    fun recognize(step: EmbeddedMapsStep): Maneuver? = with(step) {
        val left = side == "1" && mirrored
        val right = side == "2" && !mirrored
        when (type) {
            "2", "12" -> Maneuver.STRAIGHT.takeIf { side == "3" && !mirrored && drawable == "ic_straight" }
            "3" -> when {
                side == "3" && !mirrored && drawable == "ic_straight" && (subtype == "4" || subtype == "6") -> Maneuver.STRAIGHT
                !left && !right -> null
                subtype == "1" && drawable == "ic_turn_slight_right" -> if (left) Maneuver.SLIGHT_LEFT else Maneuver.SLIGHT_RIGHT
                subtype == "2" && drawable == "ic_turn_right" -> if (left) Maneuver.LEFT else Maneuver.RIGHT
                subtype == "3" && drawable == "ic_turn_sharp_right" -> if (left) Maneuver.SHARP_LEFT else Maneuver.SHARP_RIGHT
                else -> null
            }
            "6" -> when {
                !left && !right -> null
                subtype == "1" && drawable == "ic_turn_slight_right" ||
                    subtype == "2" && drawable == "ic_merge_right" ||
                    subtype == "3" && drawable == "ic_turn_sharp_right" ||
                    subtype == "4" && drawable == "ic_merge_slight_right" -> if (left) Maneuver.EXIT_LEFT else Maneuver.EXIT_RIGHT
                else -> null
            }
            "30" -> Maneuver.DESTINATION.takeIf {
                drawable == "ic_place" && side == "3" && !mirrored || drawable == "ic_arrive_right" && (left || right)
            }
            else -> null
        }
    }
}
