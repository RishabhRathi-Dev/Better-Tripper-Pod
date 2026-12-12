package dev.bettertripperpod.core.display

import dev.bettertripperpod.core.protocol.PodAppearance
import dev.bettertripperpod.core.protocol.PodCommand
import java.time.LocalTime

/** One local-clock schedule for the companion screens, navigation and Compass. */
object AutomaticPodAppearance {
    fun resolve(localTime: LocalTime = LocalTime.now()): PodAppearance =
        if (localTime.hour in 7 until 19) PodAppearance.DAY else PodAppearance.NIGHT

    /** Re-theme a typed display without changing its glyphs, distance or following slot. */
    fun withAppearance(command: PodCommand.Display, appearance: PodAppearance): PodCommand.Display = when (command) {
        is PodCommand.Navigation -> command.copy(appearance = appearance)
        is PodCommand.Compass -> command.copy(appearance = appearance)
        is PodCommand.ExpandedNavigation -> command.copy(appearance = appearance)
        is PodCommand.LanePreview -> command.copy(appearance = appearance)
    }
}
