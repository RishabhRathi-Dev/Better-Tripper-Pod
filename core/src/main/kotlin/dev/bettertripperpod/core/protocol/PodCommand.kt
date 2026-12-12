package dev.bettertripperpod.core.protocol

import dev.bettertripperpod.core.model.Guidance
import dev.bettertripperpod.core.model.Maneuver

sealed interface PodCommand {
    data object ShowPin : PodCommand
    class SubmitPin(internal val digits: String) : PodCommand
    data object Resume : PodCommand
    data class Clock(val hour: Int, val minute: Int) : PodCommand
    data object KeepAlive : PodCommand

    sealed interface Display : PodCommand {
        val appearance: PodAppearance
    }

    data class Navigation(
        val guidance: Guidance,
        override val appearance: PodAppearance = PodAppearance.DAY,
        /** Following-slot candidate; live output needs separate approval. Null leaves the slot blank. */
        val following: Maneuver? = null,
    ) : Display

    data class Compass(
        val sector: CompassSector,
        override val appearance: PodAppearance = PodAppearance.DAY,
    ) : Display

    /** Fixed parked reference showing a small lane cue alongside straight guidance. */
    data class LanePreview @JvmOverloads constructor(
        val cue: PodLaneCue,
        override val appearance: PodAppearance = PodAppearance.DAY,
    ) : Display

    data class ExpandedNavigation(
        val maneuver: ExpandedManeuver,
        val distanceMeters: Int,
        override val appearance: PodAppearance = PodAppearance.DAY,
    ) : Display {
        init {
            require(distanceMeters in 0..Guidance.MAX_DISTANCE_METERS)
        }
    }
}
