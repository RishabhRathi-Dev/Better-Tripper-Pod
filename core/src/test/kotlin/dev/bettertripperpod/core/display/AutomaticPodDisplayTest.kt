package dev.bettertripperpod.core.display

import dev.bettertripperpod.core.model.Guidance
import dev.bettertripperpod.core.model.Maneuver
import dev.bettertripperpod.core.protocol.CompassSector
import dev.bettertripperpod.core.protocol.ExpandedManeuver
import dev.bettertripperpod.core.protocol.PodAppearance
import dev.bettertripperpod.core.protocol.PodCodec
import dev.bettertripperpod.core.protocol.PodCommand
import dev.bettertripperpod.core.protocol.PodLaneCue
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class AutomaticPodDisplayTest {
    @Test
    fun themeChangesPreserveEveryOtherPayloadFieldForAllDisplayFamilies() {
        val commands = listOf(
            PodCommand.Navigation(Guidance(Maneuver.CLOCKWISE_ROUNDABOUT_3, 157), following = Maneuver.EXIT_LEFT),
            PodCommand.Compass(CompassSector.SOUTHWEST),
            PodCommand.ExpandedNavigation(ExpandedManeuver.Arrow.SHARP_LEFT, 167),
            PodCommand.LanePreview(PodLaneCue.entries.first()),
        )
        for (command in commands) {
            val day = PodCodec.encodeDisplayPreview(command)
            val nightCommand = AutomaticPodAppearance.withAppearance(command, PodAppearance.NIGHT)
            val night = PodCodec.encodeDisplayPreview(nightCommand)
            assertEquals(0.toByte(), day[6])
            assertEquals(1.toByte(), night[6])
            assertTrue(PodCodec.hasValidChecksum(night))
            for (index in 0 until 18) if (index != 6) assertEquals(day[index], night[index])
            assertEquals(command, AutomaticPodAppearance.withAppearance(nightCommand, PodAppearance.DAY))
        }
    }
}
