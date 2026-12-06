package dev.bettertripperpod.core.display

import dev.bettertripperpod.core.protocol.CompassSector
import dev.bettertripperpod.core.protocol.PodAppearance
import dev.bettertripperpod.core.protocol.PodCommand
import kotlin.test.Test
import kotlin.test.assertEquals

class CarriedCompassTest {
    @Test
    fun leavingTheMountWithdrawsItsHeadingAndCarriedGpsNeedsPermissionAndMovement() {
        val policy = PodDisplayPolicy()
        val orientation = MountOrientation(20.0, -20.0, 0.0, 5.0, true, 1_000)
        val alignment = MountCalibration.capture(orientation, 90.0, 1_000)!!
        val mounted = MountedBearing(orientation, alignment, mountConfirmed = true)
        fun display(bearing: CompassBearing?, now: Long, authorized: Boolean = true) = policy.select(
            ready = true, route = DisplayRoute.Idle, compassEnabled = true, locationAuthorized = authorized,
            bearing = bearing, appearance = PodAppearance.DAY, nowMillis = now,
        )
        assertEquals(PodDisplayState.Active(PodCommand.Compass(CompassSector.EAST)), display(mounted, 1_000))
        assertEquals(PodDisplayState.NativeClock, display(null, 1_100)) // Mode change first withdraws the old source.
        assertEquals(PodDisplayState.NativeClock, display(mounted.copy(
            sample = orientation.copy(observedAtMillis = 1_101), mountConfirmed = false,
        ), 1_101))

        val travel = MovingBearing(180.0, 8.0, 5.0, 1_200)
        assertEquals(PodDisplayState.NativeClock, display(travel, 1_200, authorized = false))
        // The old magnetic offset cannot rotate a carried phone's measured travel direction.
        assertEquals(PodDisplayState.Active(PodCommand.Compass(CompassSector.SOUTH)),
            display(travel.copy(observedAtMillis = 1_300), 1_300))
        assertEquals(PodDisplayState.NativeClock,
            display(travel.copy(speedMetersPerSecond = 0.0, observedAtMillis = 1_400), 1_400))
    }
}
