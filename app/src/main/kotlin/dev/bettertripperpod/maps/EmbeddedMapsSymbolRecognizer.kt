package dev.bettertripperpod.maps

import dev.bettertripperpod.core.model.Maneuver

internal data class EmbeddedSymbolMapping(val symbolKey: String, val maneuver: Maneuver, val enabled: Boolean = true)

/** A representative of a real registered rule, shared by lookup and the settings catalog. */
internal data class EmbeddedDefaultSymbol(val maneuver: Maneuver, val step: EmbeddedMapsStep) {
    val symbolKey: String get() = step.symbolKey
}

/** Symbol semantics for the pinned Maps profile, independent of the Pod display slot. */
internal object EmbeddedMapsSymbolRecognizer {
    private data class Signature(
        val drawable: String,
        val mirrored: Boolean,
        val type: String,
        val side: String,
        val subtype: String,
        val roundaboutExit: Int?,
        val drivingSide: String?,
    )

    private fun signature(step: EmbeddedMapsStep) = with(step) {
        // Non-roundabout metadata is incidental (native steps often use -1/0).
        // Exit number and driving side are mandatory parts of roundabout identity.
        Signature(drawable, mirrored, type, side, subtype,
            roundaboutExit.takeIf { type == "11" }, drivingSide.takeIf { type == "11" })
    }

    private val registered: Map<Signature, EmbeddedDefaultSymbol> = buildRegistry()

    /** Every visible default comes from the registry used by both live arrow slots. */
    val defaults: List<EmbeddedDefaultSymbol> = registered.values.distinctBy { it.maneuver }.sortedBy { it.maneuver.ordinal }

    fun resolve(step: EmbeddedMapsStep, correction: EmbeddedSymbolMapping?): Maneuver? =
        if (correction == null) recognize(step) else correction.maneuver.takeIf {
            correction.enabled && correction.symbolKey == step.symbolKey && step.permitsMapping(it)
        }

    fun recognize(step: EmbeddedMapsStep): Maneuver? = registered[signature(step)]?.maneuver

    /** Rotation evidence also constrains explicit numbered-roundabout corrections. */
    fun roundaboutManeuver(step: EmbeddedMapsStep): Maneuver? {
        val exit = step.roundaboutExit?.takeIf { it in 1..9 && step.type == "11" } ?: return null
        val direction = when {
            step.drivingSide == "1" && step.mirrored -> "CLOCKWISE"
            step.drivingSide == "2" && !step.mirrored -> "COUNTERCLOCKWISE"
            else -> return null
        }
        return Maneuver.valueOf("${direction}_ROUNDABOUT_$exit")
    }

    private fun buildRegistry(): Map<Signature, EmbeddedDefaultSymbol> = buildMap {
        val subtypes = (0..8).map(Int::toString) // Exact bsyp values in this Maps profile.
        val sides = listOf("3", "1", "2")
        fun add(maneuver: Maneuver, drawable: String, type: String, side: String,
            variants: List<String> = subtypes, mirrored: Boolean = false,
            exit: Int? = null, drivingSide: String? = null) {
            for (subtype in variants) {
                val step = EmbeddedMapsStep(1, drawable, mirrored, type, side, subtype, exit, drivingSide)
                check(put(signature(step), EmbeddedDefaultSymbol(maneuver, step)) == null)
            }
        }

        // Native rmn.f/g selects artwork from bnjf/bsyo/bsyp. Generic Maneuver
        // entries use side=3 as a wildcard; BaseTurnManeuver also requires subtype.
        for (type in listOf("2", "12")) for (side in sides) add(Maneuver.STRAIGHT, "ic_straight", type, side)
        // The observed native departure cue is an upward arrow with a dashed
        // stem (ic_depart), sharing ic_straight's arrowhead. Use the Pod's
        // straight glyph for this exact neutral departure shape; it conveys no
        // cardinal heading, and does not promote the following turn to current.
        add(Maneuver.STRAIGHT, "ic_depart", "1", "3", listOf("0"))
        for (type in listOf("3", "5", "6")) {
            for (side in listOf("1", "2")) {
                val left = side == "1"
                val ordinary = if (type == "3") listOf("2", "0", "7", "8") else listOf("2")
                add(if (type == "6") { if (left) Maneuver.EXIT_LEFT else Maneuver.EXIT_RIGHT }
                    else if (left) Maneuver.LEFT else Maneuver.RIGHT,
                    if (type == "6") "ic_merge_right" else "ic_turn_right", type, side, ordinary, left)
                add(if (type == "6") { if (left) Maneuver.EXIT_LEFT else Maneuver.EXIT_RIGHT }
                    else if (left) Maneuver.SLIGHT_LEFT else Maneuver.SLIGHT_RIGHT,
                    "ic_turn_slight_right", type, side, listOf("1"), left)
                add(if (type == "6") { if (left) Maneuver.EXIT_LEFT else Maneuver.EXIT_RIGHT }
                    else if (left) Maneuver.SHARP_LEFT else Maneuver.SHARP_RIGHT,
                    "ic_turn_sharp_right", type, side, listOf("3"), left)
                add(if (type == "6") { if (left) Maneuver.EXIT_LEFT else Maneuver.EXIT_RIGHT }
                    else if (left) Maneuver.KEEP_LEFT else Maneuver.KEEP_RIGHT,
                    "ic_merge_slight_right", type, side, listOf("4"), left)
            }
            if (type == "3") {
                for (side in sides) add(Maneuver.STRAIGHT, "ic_straight", type, side, listOf("6"))
                add(Maneuver.STRAIGHT, "ic_straight", type, "3", listOf("4"))
            } else {
                // Native on/off-ramp fallback is a straight arrow for an
                // unspecified side or subtype without a directional entry.
                for (side in sides) add(Maneuver.STRAIGHT, "ic_straight", type, side,
                    if (side == "3") subtypes else listOf("0", "5", "6", "7", "8"))
            }
        }
        for (type in listOf("3", "4")) {
            val variants = if (type == "3") listOf("5") else subtypes
            add(Maneuver.CLOCKWISE_U_TURN, "ic_u_turn", type, "2", variants, mirrored = true)
            for (side in listOf("1", "3")) add(Maneuver.COUNTERCLOCKWISE_U_TURN, "ic_u_turn", type, side, variants)
        }
        add(Maneuver.KEEP_LEFT, "ic_merge_slight_right", "7", "1", mirrored = true)
        add(Maneuver.KEEP_RIGHT, "ic_merge_slight_right", "7", "2")
        add(Maneuver.DESTINATION, "ic_place", "30", "3")
        add(Maneuver.DESTINATION, "ic_arrive_right", "30", "1", mirrored = true)
        add(Maneuver.DESTINATION, "ic_arrive_right", "30", "2")

        // Type 11 is a complete roundabout. rpw.h is the native turn_number;
        // rmn.f requires mirror == (drivingSide == bsws.b, serialized 1).
        // Unmirrored native SVGs circulate counterclockwise, mirrored clockwise.
        // Keep type 9 entry-only and type 10 exit-only unregistered: no exit count.
        for (drivingSide in listOf("1", "2")) for (exit in 1..9) {
            val mirrored = drivingSide == "1"
            val maneuver = Maneuver.valueOf("${if (mirrored) "CLOCKWISE" else "COUNTERCLOCKWISE"}_ROUNDABOUT_$exit")
            for ((suffix, subtype) in listOf("sharp_right" to "3", "right" to "2", "slight_right" to "1",
                "slight_left" to "1", "left" to "2", "sharp_left" to "3")) {
                val unmirroredRight = suffix.endsWith("right")
                val side = if (unmirroredRight != mirrored) "2" else "1"
                add(maneuver, "ic_roundabout_$suffix", "11", side, listOf(subtype), mirrored, exit, drivingSide)
            }
            for ((drawable, subtype) in listOf("ic_roundabout_straight" to "6", "ic_roundabout_u_turn" to "5", "ic_roundabout" to "0"))
                add(maneuver, drawable, "11", "3", listOf(subtype), mirrored, exit, drivingSide)
        }
    }
}
