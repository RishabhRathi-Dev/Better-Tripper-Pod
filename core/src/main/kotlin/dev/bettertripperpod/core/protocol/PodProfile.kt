package dev.bettertripperpod.core.protocol

import java.util.UUID

class PodProfile internal constructor(val pinLength: Int, private val parkedDisplay: Boolean = false) {
    init {
        require(pinLength in 1..6)
    }

    val serviceUuid: UUID = UUID.fromString("01FF0100-BA5E-F4EE-5CA1-EB1E5E4B1CE0")
    val characteristicUuid: UUID = UUID.fromString("01FF0101-BA5E-F4EE-5CA1-EB1E5E4B1CE0")

    internal fun allowsDisplay(command: PodCommand.Display): Boolean = when (command) {
        is PodCommand.Navigation -> parkedDisplay ||
            command.guidance.maneuver.isBaseline && command.appearance == PodAppearance.DAY && command.following == null
        is PodCommand.Compass -> parkedDisplay
        is PodCommand.ExpandedNavigation, is PodCommand.LanePreview -> false
    }

    companion object {
        // Candidate for the parked bench probe. Hardware compatibility is still unverified.
        val INITIAL = PodProfile(pinLength = 6)

        /** Typed display candidates; the transport must separately enforce peer, slot and glyph approval. */
        val PARKED_DISPLAY = PodProfile(pinLength = 6, parkedDisplay = true)
    }
}
