package dev.bettertripperpod.ble

import kotlin.math.floor

/** Optional motion from the same native Maps publication as the current maneuver. */
internal data class PodDistanceMotion @JvmOverloads constructor(
    val speedMetersPerSecond: Double,
    val speedAccuracyMetersPerSecond: Double,
    val observedAtMillis: Long,
    val anchorIdentity: String? = null,
)

/** Short, bounded interpolation between native distances. A native sample always replaces this anchor. */
internal class PodDistanceProjection private constructor(
    private val meters: Int,
    private val observedAt: Long,
    private val speed: Double,
) {
    fun distanceAt(now: Long): Int {
        val age = (now - observedAt).coerceIn(0, HORIZON_MILLIS)
        val traveled = floor(speed * age / 1_000.0).toInt().coerceAtMost(MAX_CORRECTION_METERS)
        // Only Maps may announce zero or change the maneuver. At the horizon, hold the
        // capped estimate rather than continuing to count down without a new observation.
        return (meters - traveled).coerceAtLeast(1)
    }

    fun refreshIntervalAt(now: Long): Long? {
        if (now < observedAt || now - observedAt >= HORIZON_MILLIS || distanceAt(now) <= 1 ||
            meters - distanceAt(now) >= MAX_CORRECTION_METERS
        ) return null
        return if (distanceAt(now) <= NEAR_TURN_METERS) NEAR_REFRESH_MILLIS else APPROACH_REFRESH_MILLIS
    }

    companion object {
        private const val HORIZON_MILLIS = 1_500L
        private const val MAX_MOTION_AGE_MILLIS = 1_000L
        private const val MAX_CORRECTION_METERS = 30
        private const val MAX_DISTANCE_METERS = 1_000
        private const val NEAR_TURN_METERS = 200
        private const val NEAR_REFRESH_MILLIS = 250L
        private const val APPROACH_REFRESH_MILLIS = 500L

        fun create(meters: Int, observedAt: Long, motion: PodDistanceMotion?, now: Long): PodDistanceProjection? {
            if (motion == null || meters !in 2..MAX_DISTANCE_METERS || observedAt < 0 ||
                now < observedAt || now - observedAt > HORIZON_MILLIS ||
                motion.observedAtMillis !in 0..observedAt || observedAt - motion.observedAtMillis > MAX_MOTION_AGE_MILLIS ||
                !motion.speedMetersPerSecond.isFinite() || motion.speedMetersPerSecond !in 1.0..55.0 ||
                !motion.speedAccuracyMetersPerSecond.isFinite() || motion.speedAccuracyMetersPerSecond !in 0.0..2.0 ||
                motion.speedAccuracyMetersPerSecond > motion.speedMetersPerSecond * 0.25
            ) return null
            return PodDistanceProjection(meters, observedAt, motion.speedMetersPerSecond)
        }
    }
}
