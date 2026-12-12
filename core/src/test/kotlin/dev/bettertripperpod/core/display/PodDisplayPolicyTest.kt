package dev.bettertripperpod.core.display

import dev.bettertripperpod.core.model.Guidance
import dev.bettertripperpod.core.model.Maneuver
import dev.bettertripperpod.core.protocol.CompassSector
import dev.bettertripperpod.core.protocol.PodAppearance
import dev.bettertripperpod.core.protocol.PodCommand
import java.time.LocalTime
import kotlin.test.Test
import kotlin.test.assertEquals

class PodDisplayPolicyTest {
    @Test
    fun mapsAllEightSectorsAndWrapsAtNorth() {
        for ((index, sector) in CompassSector.entries.withIndex()) {
            assertEquals(compass(sector), display(bearing = heading(45.0 * index)))
        }
        assertEquals(compass(CompassSector.NORTH), display(bearing = heading(359.99)))
        assertEquals(compass(CompassSector.NORTHWEST), display(bearing = heading(337.49)))
        assertEquals(compass(CompassSector.NORTH), display(bearing = heading(337.5)))
        assertEquals(compass(CompassSector.NORTH), display(bearing = heading(22.49)))
        assertEquals(compass(CompassSector.NORTHEAST), display(bearing = heading(22.5)))
    }

    @Test
    fun hysteresisHoldsNearTheBoundaryOnBothSidesOfNorth() {
        val policy = PodDisplayPolicy()
        assertEquals(compass(CompassSector.NORTH), policy.display(heading(0.0)))
        assertEquals(compass(CompassSector.NORTH), policy.display(heading(333.0)))
        assertEquals(compass(CompassSector.NORTHWEST), policy.display(heading(332.0)))
        assertEquals(compass(CompassSector.NORTHWEST), policy.display(heading(342.0)))
        assertEquals(compass(CompassSector.NORTH), policy.display(heading(343.0)))
        assertEquals(compass(CompassSector.NORTH), policy.display(heading(27.5)))
        assertEquals(compass(CompassSector.NORTHEAST), policy.display(heading(27.51)))
    }

    @Test
    fun requiresMovingReliableRecentAndAuthorizedBearing() {
        val north = heading(0.0)
        val invalid = listOf(
            null,
            north.copy(degrees = Double.NaN),
            north.copy(degrees = 360.0),
            north.copy(degrees = -0.1),
            north.copy(speedMetersPerSecond = 1.99),
            north.copy(speedMetersPerSecond = Double.POSITIVE_INFINITY),
            north.copy(accuracyDegrees = -1.0),
            north.copy(accuracyDegrees = 25.1),
            north.copy(observedAtMillis = 0),
            north.copy(observedAtMillis = 4_001),
        )
        for (value in invalid) assertEquals(PodDisplayState.NativeClock, display(bearing = value))
        assertEquals(PodDisplayState.NativeClock, display(bearing = north, enabled = false))
        assertEquals(PodDisplayState.NativeClock, display(bearing = north, authorized = false))
        assertEquals(PodDisplayState.Disconnected, display(bearing = north, ready = false))
        assertEquals(
            compass(CompassSector.NORTH),
            display(bearing = north.copy(speedMetersPerSecond = 2.0, accuracyDegrees = 25.0, observedAtMillis = 1_001)),
        )
    }

    @Test
    fun separatesMovingBearingFailureCategoriesAtTheOutputBoundaries() {
        val sample = heading(0.0, at = 1_001)
        assertEquals(BearingQuality.RELIABLE, sample.qualityAt(4_000))
        assertEquals(BearingQuality.STALE, sample.qualityAt(4_001))
        assertEquals(BearingQuality.LOW_SPEED, sample.copy(speedMetersPerSecond = 1.99).qualityAt(4_000))
        assertEquals(BearingQuality.INACCURATE, sample.copy(accuracyDegrees = 25.01).qualityAt(4_000))
        assertEquals(BearingQuality.INVALID, sample.copy(degrees = Double.NaN).qualityAt(4_000))
    }

    @Test
    fun prioritizesFreshTurnsAndRequiresFreshBearingAfterStopoverOrGuidanceLoss() {
        val policy = PodDisplayPolicy()
        val north = heading(0.0)
        val turn = Guidance(Maneuver.RIGHT, 420)
        assertEquals(compass(CompassSector.NORTH), policy.display(north))
        assertEquals(
            PodDisplayState.Active(PodCommand.Navigation(turn)),
            policy.display(north, DisplayRoute.Navigating(turn, 4_000), now = 4_100, authorized = false),
        )
        assertEquals(PodDisplayState.NativeClock, policy.display(north, DisplayRoute.Pending, now = 4_200))
        assertEquals(PodDisplayState.NativeClock, policy.display(north, DisplayRoute.Navigating(turn, 0), now = 30_000))
        assertEquals(PodDisplayState.NativeClock, policy.display(heading(0.0, 29_999), now = 30_100))
        assertEquals(compass(CompassSector.SOUTH), policy.display(heading(180.0, 30_101), now = 30_101))
        assertEquals(PodDisplayState.NativeClock, policy.display(heading(180.0, 30_101), now = 33_101))
    }

    @Test
    fun appearanceAffectsOnlyActiveScreens() {
        val policy = PodDisplayPolicy()
        val bearing = heading(135.0)
        val preference = PodAppearancePreference.FOLLOW_APP
        assertEquals(PodAppearance.DAY, PodAppearancePreference.DAY.resolve(appDark = true))
        assertEquals(PodAppearance.NIGHT, PodAppearancePreference.NIGHT.resolve(appDark = false))
        assertEquals(compass(CompassSector.SOUTHEAST), policy.display(bearing, appearance = preference.resolve(false)))
        val night = preference.resolve(true)
        assertEquals(compass(CompassSector.SOUTHEAST, night), policy.display(bearing, appearance = night))
        assertEquals(PodDisplayState.NativeClock, policy.display(null, appearance = night))
        assertEquals(PodDisplayState.Disconnected, policy.display(null, ready = false, appearance = night))
        val turn = Guidance(Maneuver.LEFT, 70)
        assertEquals(
            PodDisplayState.Active(PodCommand.Navigation(turn, night)),
            policy.display(null, DisplayRoute.Navigating(turn, 4_000), appearance = night),
        )
    }

    @Test
    fun timeBasedAppearanceUsesTheLocalDayAndNightBoundaries() {
        val byTime = PodAppearancePreference.BY_LOCAL_TIME
        assertEquals(PodAppearance.NIGHT, byTime.resolve(false, LocalTime.of(6, 59, 59)))
        assertEquals(PodAppearance.DAY, byTime.resolve(true, LocalTime.of(7, 0)))
        assertEquals(PodAppearance.DAY, byTime.resolve(true, LocalTime.of(18, 59, 59)))
        assertEquals(PodAppearance.NIGHT, byTime.resolve(false, LocalTime.of(19, 0)))
        assertEquals(PodAppearance.NIGHT, byTime.resolve(false, LocalTime.MIDNIGHT))
    }

    @Test
    fun automaticAppearanceIsIndependentOfPhoneThemeAcrossTheWholeDay() {
        for (minute in 0 until 24 * 60) {
            val localTime = LocalTime.of(minute / 60, minute % 60)
            val expected = if (minute in 420 until 1140) PodAppearance.DAY else PodAppearance.NIGHT
            assertEquals(expected, AutomaticPodAppearance.resolve(localTime))
            for (appDark in listOf(false, true)) {
                assertEquals(expected, PodAppearancePreference.BY_LOCAL_TIME.resolve(appDark, localTime))
            }
        }
    }

    private fun display(
        bearing: MovingBearing?,
        enabled: Boolean = true,
        authorized: Boolean = true,
        ready: Boolean = true,
    ) = PodDisplayPolicy().display(bearing, enabled = enabled, authorized = authorized, ready = ready)

    private fun PodDisplayPolicy.display(
        bearing: MovingBearing?,
        route: DisplayRoute = DisplayRoute.Idle,
        enabled: Boolean = true,
        authorized: Boolean = true,
        ready: Boolean = true,
        appearance: PodAppearance = PodAppearance.DAY,
        now: Long = 4_000,
    ) = select(ready, route, enabled, authorized, bearing, appearance, now)

    private fun heading(bearing: Double, at: Long = 4_000) = MovingBearing(bearing, 8.0, 5.0, at)

    private fun compass(sector: CompassSector, appearance: PodAppearance = PodAppearance.DAY) =
        PodDisplayState.Active(PodCommand.Compass(sector, appearance))
}
