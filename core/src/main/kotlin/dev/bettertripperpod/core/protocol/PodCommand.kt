package dev.bettertripperpod.core.protocol

import dev.bettertripperpod.core.model.Guidance

sealed interface PodCommand {
    data object ShowPin : PodCommand
    class SubmitPin(internal val digits: String) : PodCommand
    data object Resume : PodCommand
    data class Clock(val hour: Int, val minute: Int) : PodCommand
    data object KeepAlive : PodCommand
    data class Navigation(val guidance: Guidance) : PodCommand
}
