package dev.bettertripperpod.core.protocol

import java.util.UUID

class PodProfile internal constructor(val pinLength: Int) {
    init {
        require(pinLength in 1..6)
    }

    val serviceUuid: UUID = UUID.fromString("01FF0100-BA5E-F4EE-5CA1-EB1E5E4B1CE0")
    val characteristicUuid: UUID = UUID.fromString("01FF0101-BA5E-F4EE-5CA1-EB1E5E4B1CE0")

    internal fun allowsDisplay(command: PodCommand.Display): Boolean =
        command is PodCommand.Navigation && command.appearance == PodAppearance.DAY

    companion object {
        // Candidate for the parked bench probe. Hardware compatibility is still unverified.
        val INITIAL = PodProfile(pinLength = 6)
    }
}
