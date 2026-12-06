package dev.bettertripperpod.core.display

import dev.bettertripperpod.core.model.Guidance
import dev.bettertripperpod.core.protocol.CompassSector
import dev.bettertripperpod.core.protocol.PodAppearance
import dev.bettertripperpod.core.protocol.PodCommand
import java.time.LocalTime
import kotlin.math.abs

sealed interface DisplayRoute {
    data object Idle : DisplayRoute

    /** Includes waiting for guidance, a reroute, loss of the source, or a stopover. */
    data object Pending : DisplayRoute

    data class Navigating(val guidance: Guidance, val observedAtMillis: Long) : DisplayRoute
}

data class MovingBearing(
    val degrees: Double,
    val speedMetersPerSecond: Double,
    val accuracyDegrees: Double,
    val observedAtMillis: Long,
)

sealed interface PodDisplayState {
    data object Disconnected : PodDisplayState
    data object NativeClock : PodDisplayState
    data class Active(val command: PodCommand.Display) : PodDisplayState
}

enum class PodAppearancePreference {
    FOLLOW_APP,
    DAY,
    NIGHT,
    BY_LOCAL_TIME;

    fun resolve(appDark: Boolean, localTime: LocalTime = LocalTime.now()): PodAppearance = when (this) {
        FOLLOW_APP -> if (appDark) PodAppearance.NIGHT else PodAppearance.DAY
        DAY -> PodAppearance.DAY
        NIGHT -> PodAppearance.NIGHT
        BY_LOCAL_TIME -> if (localTime.hour in 6 until 18) PodAppearance.DAY else PodAppearance.NIGHT
    }
}

/** Call on a serialized owner with timestamps from its monotonic clock. */
class PodDisplayPolicy {
    private var previousSector: CompassSector? = null
    private var earliestBearingAt = 0L

    fun select(
        ready: Boolean,
        route: DisplayRoute,
        compassEnabled: Boolean,
        locationAuthorized: Boolean,
        bearing: MovingBearing?,
        appearance: PodAppearance,
        nowMillis: Long,
    ): PodDisplayState {
        if (!ready || route != DisplayRoute.Idle || !compassEnabled || !locationAuthorized) {
            clearCompass(nowMillis)
            return when {
                !ready -> PodDisplayState.Disconnected
                route is DisplayRoute.Navigating && isFresh(route.observedAtMillis, nowMillis, MAX_GUIDANCE_AGE_MS) ->
                    PodDisplayState.Active(PodCommand.Navigation(route.guidance, appearance))
                else -> PodDisplayState.NativeClock
            }
        }

        if (bearing == null || !isReliable(bearing, nowMillis)) {
            clearCompass(nowMillis)
            return PodDisplayState.NativeClock
        }

        val degrees = bearing.degrees
        val sector = previousSector?.takeIf { sectorDistance(degrees, it) <= HALF_SECTOR + HYSTERESIS_DEGREES }
            ?: CompassSector.entries[((degrees + HALF_SECTOR) / SECTOR_DEGREES).toInt() % CompassSector.entries.size]
        previousSector = sector
        earliestBearingAt = bearing.observedAtMillis
        return PodDisplayState.Active(PodCommand.Compass(sector, appearance))
    }

    private fun isReliable(bearing: MovingBearing, nowMillis: Long): Boolean =
        bearing.observedAtMillis >= earliestBearingAt && isFresh(bearing.observedAtMillis, nowMillis, MAX_BEARING_AGE_MS) &&
            bearing.degrees in 0.0..<360.0 && bearing.speedMetersPerSecond.isFinite() &&
            bearing.speedMetersPerSecond >= MIN_SPEED_METERS_PER_SECOND && bearing.accuracyDegrees in 0.0..MAX_ACCURACY_DEGREES

    private fun clearCompass(nowMillis: Long) {
        previousSector = null
        earliestBearingAt = maxOf(earliestBearingAt, nowMillis)
    }

    private fun sectorDistance(degrees: Double, sector: CompassSector): Double {
        val distance = abs(degrees - sector.ordinal * SECTOR_DEGREES)
        return minOf(distance, 360.0 - distance)
    }

    private fun isFresh(observedAt: Long, now: Long, limit: Long): Boolean =
        observedAt in 0..now && now - observedAt < limit

    private companion object {
        const val SECTOR_DEGREES = 45.0
        const val HALF_SECTOR = SECTOR_DEGREES / 2
        const val HYSTERESIS_DEGREES = 5.0
        const val MIN_SPEED_METERS_PER_SECOND = 2.0
        const val MAX_ACCURACY_DEGREES = 25.0
        const val MAX_BEARING_AGE_MS = 3_000L
        const val MAX_GUIDANCE_AGE_MS = 30_000L
    }
}
