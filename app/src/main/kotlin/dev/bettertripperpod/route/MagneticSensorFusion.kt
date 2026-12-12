package dev.bettertripperpod.route

import dev.bettertripperpod.core.display.MagneticAccuracyEvidence
import dev.bettertripperpod.core.display.MountOrientation
import kotlin.math.sqrt

internal enum class MagneticSensorKind { ROTATION, GEOMAGNETIC_ROTATION, MAGNETOMETER }

internal fun magneticSensorOrder(rotation: Boolean, geomagnetic: Boolean, rawPair: Boolean): List<MagneticSensorKind> =
    buildList {
        if (rotation) add(MagneticSensorKind.ROTATION)
        if (geomagnetic) add(MagneticSensorKind.GEOMAGNETIC_ROTATION)
        if (rawPair) add(MagneticSensorKind.MAGNETOMETER)
    }

internal data class MagneticVector(val x: Double, val y: Double, val z: Double, val at: Long, val highAccuracy: Boolean) {
    val magnitude: Double get() = sqrt(x * x + y * y + z * z)
    fun finite(): Boolean = x.isFinite() && y.isFinite() && z.isFinite()
}

internal sealed interface MagneticReading {
    data class Ready(val sample: MountOrientation) : MagneticReading
    data class Rejected(val reason: CompassFailure) : MagneticReading
}

/** One subscription's latest pair. Rejected new evidence invalidates both cached components. */
internal class MagneticSensorSamples(private val sensorQuarterTurns: Int = 0) {
    private var gravity: MagneticVector? = null
    private var magnetic: MagneticVector? = null
    private var gravityAt: Long? = null
    private var magneticAt: Long? = null

    fun clear() {
        gravity = null
        magnetic = null
    }

    /** Null means an obsolete callback, which must not replace newer evidence. */
    fun update(isGravity: Boolean, sample: MagneticVector?, now: Long): MagneticReading? {
        val latest = if (isGravity) gravityAt else magneticAt
        if (sample != null && latest?.let { sample.at <= it } == true) return null
        // A newer low-quality/invalid value still supersedes earlier data from that sensor.
        // Future timestamps alone cannot fence off the next valid physical sample.
        if (sample != null && sample.at in 0..now) {
            if (isGravity) gravityAt = sample.at else magneticAt = sample.at
        }
        val rejection = when {
            sample == null -> CompassFailure.INVALID_FIX
            sample.at !in 0..now || now - sample.at >= MountOrientation.MAX_AGE_MS -> CompassFailure.STALE_FIX
            !sample.finite() -> CompassFailure.INVALID_FIX
            !sample.highAccuracy -> CompassFailure.MAGNETIC_INTERFERENCE
            else -> null
        }
        if (rejection != null) {
            clear()
            return MagneticReading.Rejected(rejection)
        }
        val current = checkNotNull(sample)
        if (isGravity) {
            gravity = current
        } else {
            magnetic = current
        }
        val result = MagneticSensorFusion.read(gravity, magnetic, now, sensorQuarterTurns)
        if (result is MagneticReading.Rejected && result.reason in setOf(CompassFailure.INVALID_FIX, CompassFailure.MAGNETIC_INTERFERENCE)) {
            clear()
        }
        return result
    }
}

/** Tilt compensation in Android's fixed sensor axes; validity checks are qualitative, not degrees. */
internal object MagneticSensorFusion {
    const val MAX_PAIR_SKEW_MS = 250L

    fun read(gravity: MagneticVector?, magnetic: MagneticVector?, now: Long, sensorQuarterTurns: Int = 0): MagneticReading {
        if (gravity == null || magnetic == null) return reject(CompassFailure.WAITING_FOR_FIX)
        if (listOf(gravity, magnetic).any { it.at !in 0..now || now - it.at >= MountOrientation.MAX_AGE_MS } ||
            maxOf(gravity.at, magnetic.at) - minOf(gravity.at, magnetic.at) > MAX_PAIR_SKEW_MS
        ) return reject(CompassFailure.STALE_FIX)
        if (!gravity.finite() || !magnetic.finite()) return reject(CompassFailure.INVALID_FIX)
        if (!gravity.highAccuracy || !magnetic.highAccuracy) return reject(CompassFailure.MAGNETIC_INTERFERENCE)
        val g = gravity.magnitude
        val field = magnetic.magnitude
        // Broad physical plausibility bounds also reject strong acceleration and nearby magnets.
        // They do not prove absolute heading accuracy or detect every static field distortion.
        if (g !in 8.3..11.3 || field !in 20.0..80.0) return reject(CompassFailure.MAGNETIC_INTERFERENCE)
        val ax = gravity.x / g
        val ay = gravity.y / g
        val az = gravity.z / g
        var hx = magnetic.y * az - magnetic.z * ay
        var hy = magnetic.z * ax - magnetic.x * az
        var hz = magnetic.x * ay - magnetic.y * ax
        val horizontal = sqrt(hx * hx + hy * hy + hz * hz)
        if (horizontal < 5.0 || horizontal / field < 0.1) return reject(CompassFailure.MAGNETIC_INTERFERENCE)
        hx /= horizontal
        hy /= horizontal
        hz /= horizontal
        val mx = ay * hz - az * hy
        val my = az * hx - ax * hz
        val mz = ax * hy - ay * hx
        val sample = MountOrientation.fromRotationMatrix(
            matrix = doubleArrayOf(hx, hy, hz, mx, my, mz, ax, ay, az),
            sensorQuarterTurns = sensorQuarterTurns,
            accuracyDegrees = null,
            sensorReliable = true,
            observedAtMillis = minOf(gravity.at, magnetic.at),
            accuracyEvidence = MagneticAccuracyEvidence.CHECKED_SENSOR_STATUS,
        ) ?: return reject(CompassFailure.INVALID_FIX)
        return MagneticReading.Ready(sample)
    }

    private fun reject(reason: CompassFailure) = MagneticReading.Rejected(reason)
}
