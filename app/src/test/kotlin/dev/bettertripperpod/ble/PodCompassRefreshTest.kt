package dev.bettertripperpod.ble

import dev.bettertripperpod.core.display.DisplayRoute
import dev.bettertripperpod.core.display.MovingBearing
import dev.bettertripperpod.core.display.PodDisplayPolicy
import dev.bettertripperpod.core.display.PodDisplayState
import dev.bettertripperpod.core.protocol.CompassSector
import dev.bettertripperpod.core.protocol.PodAppearance
import dev.bettertripperpod.core.protocol.PodCodec
import dev.bettertripperpod.core.protocol.PodCommand
import dev.bettertripperpod.core.protocol.PodProfile
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class PodCompassRefreshTest {
    @Test
    fun newSectorsCoalesceBehindTheWriteFloorWhileEqualSectorsKeepTwoSecondRefresh() {
        val refresh = PodDisplayRefresh()
        val compass = PodCompassRefresh(refresh)
        val policy = PodDisplayPolicy()
        val writes = PodBenchWriteScope<PodCommand>(PodProfile.PARKED_DISPLAY)
        val sent = mutableListOf<PodCommand>()
        fun sample(degrees: Double, now: Long): PodCommand.Compass? {
            val selected = policy.select(true, DisplayRoute.Idle, true, true, MovingBearing(degrees, 4.0, 5.0, now), PodAppearance.DAY, now)
            return compass.select((selected as? PodDisplayState.Active)?.command as? PodCommand.Compass)
        }
        fun send(command: PodCommand.Compass, now: Long) = writes.submit(
            command, command, PodCodec.encode(command, PodProfile.PARKED_DISPLAY), now, refresh.dueAt,
        ) { sent += command; refresh.submitted(now); true }

        val north = checkNotNull(sample(0.0, 1_000))
        assertEquals(PodBenchWriteScope.Submission.ACCEPTED, send(north, 1_000))
        assertEquals(PodBenchWriteScope.Completion.Succeeded(north), writes.complete(1_010, true, true))
        assertEquals(north, sample(5.0, 1_050))
        assertEquals(3_000L, refresh.dueAt)
        assertEquals(north, sample(25.0, 1_100)) // Sector hysteresis rejects boundary jitter.
        assertEquals(3_000L, refresh.dueAt)

        assertEquals(CompassSector.EAST, sample(90.0, 1_150)?.sector)
        assertEquals(1_210L, writes.permittedAt(refresh.dueAt))
        val south = checkNotNull(sample(180.0, 1_200))
        assertEquals(1_210L, writes.permittedAt(refresh.dueAt))
        assertEquals(PodBenchWriteScope.Submission.ACCEPTED, send(south, 1_210))
        assertEquals(listOf(north, south), sent)
        assertEquals(3_210L, refresh.dueAt)
    }

    @Test
    fun withdrawalAndNavigationResetComparisonWithoutMovingTheNavigationDeadline() {
        val refresh = PodDisplayRefresh()
        val compass = PodCompassRefresh(refresh)
        val east = PodCommand.Compass(CompassSector.EAST)
        compass.select(east)
        refresh.submitted(1_000)
        assertNull(compass.select(null))
        assertEquals(3_000L, refresh.dueAt)
        assertEquals(east, compass.select(east))
        assertEquals(0L, refresh.dueAt)

        refresh.submitted(1_500) // A Maps frame now owns the shared refresh schedule.
        assertNull(compass.select(east, navigationActive = true))
        assertEquals(3_500L, refresh.dueAt)
        assertEquals(east, compass.select(east, navigationActive = false))
        assertEquals(0L, refresh.dueAt)
    }

    @Test
    fun appearanceChangesArePromptAndIdenticalFramesDoNotIncreaseTraffic() {
        val refresh = PodDisplayRefresh()
        val compass = PodCompassRefresh(refresh)
        val day = PodCommand.Compass(CompassSector.NORTHWEST)
        compass.select(day)
        refresh.submitted(1_000)
        repeat(20) { compass.select(day) }
        assertEquals(3_000L, refresh.dueAt)
        compass.select(day.copy(appearance = PodAppearance.NIGHT))
        assertEquals(0L, refresh.dueAt)
    }
}
