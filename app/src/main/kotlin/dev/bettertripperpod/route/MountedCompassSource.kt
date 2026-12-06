package dev.bettertripperpod.route

import android.content.Context
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import dev.bettertripperpod.core.display.BearingQuality
import dev.bettertripperpod.core.display.MountCalibration
import dev.bettertripperpod.core.display.MountOrientation

/** Confirmation lasts only in this process and is revoked when the connection session ends. */
internal object MountConfirmation {
    private var confirmed: MountCalibration? = null
    fun allows(calibration: MountCalibration?) = calibration != null && confirmed == calibration
    fun confirm(calibration: MountCalibration) { confirmed = calibration }
    fun revoke() { confirmed = null }
}

/** Magnetic heading only. Hardware/format fallback never enables GPS or a drifting game vector. */
internal class MountedCompassSource(context: Context) {
    private val manager = context.applicationContext.getSystemService(SensorManager::class.java)
    private val handler = Handler(Looper.getMainLooper())
    private var active: Subscription? = null
    private var expiration: Runnable? = null
    private var generation = 0L

    fun available(): Boolean = candidates(manager).isNotEmpty()

    fun start(onSample: (MountOrientation?, CompassFailure?) -> Unit): CompassFailure? {
        stop()
        return if (registerNext(candidates(manager), generation, onSample)) null else CompassFailure.ORIENTATION_UNAVAILABLE
    }

    private data class Candidate(val kind: MagneticSensorKind, val sensors: List<Sensor>)

    private fun registerNext(
        remaining: List<Candidate>,
        owner: Long,
        onSample: (MountOrientation?, CompassFailure?) -> Unit,
    ): Boolean {
        for (index in remaining.indices) {
            if (generation != owner) return false
            val subscription = Subscription(remaining[index], remaining.drop(index + 1), owner, onSample)
            active = subscription
            val registered = try {
                subscription.candidate.sensors.all { sensor ->
                    active === subscription && manager?.registerListener(subscription, sensor, 200_000, handler) == true
                }
            } catch (_: RuntimeException) {
                false
            }
            if (registered && active === subscription && generation == owner) return true
            release(subscription)
        }
        return false
    }

    private inner class Subscription(
        val candidate: Candidate,
        val remaining: List<Candidate>,
        val owner: Long,
        val onSample: (MountOrientation?, CompassFailure?) -> Unit,
    ) : SensorEventListener {
        private val accuracy = mutableMapOf<Int, Int>()
        private val lastAt = mutableMapOf<Int, Long>()
        private val rawSamples = MagneticSensorSamples()
        private var deliveredAt = Long.MIN_VALUE
        private val matrix = FloatArray(9)
        private val angles = FloatArray(3)

        override fun onAccuracyChanged(sensor: Sensor?, newAccuracy: Int) {
            if (active !== this || sensor !in candidate.sensors) return
            accuracy[checkNotNull(sensor).type] = newAccuracy
            if (newAccuracy != SensorManager.SENSOR_STATUS_ACCURACY_HIGH) {
                rawSamples.clear()
                reject(CompassFailure.MAGNETIC_INTERFERENCE)
            }
        }

        override fun onSensorChanged(event: SensorEvent) {
            if (active !== this || event.sensor !in candidate.sensors) return
            val now = SystemClock.elapsedRealtime()
            val at = event.timestamp / 1_000_000L
            val type = event.sensor.type
            val highAccuracy = event.accuracy == SensorManager.SENSOR_STATUS_ACCURACY_HIGH &&
                (accuracy[type] ?: event.accuracy) == SensorManager.SENSOR_STATUS_ACCURACY_HIGH
            if (candidate.kind == MagneticSensorKind.MAGNETOMETER) {
                val vector = MagneticVector(
                    event.values.getOrNull(0)?.toDouble() ?: Double.NaN,
                    event.values.getOrNull(1)?.toDouble() ?: Double.NaN,
                    event.values.getOrNull(2)?.toDouble() ?: Double.NaN,
                    at, highAccuracy,
                )
                when (val reading = rawSamples.update(type == Sensor.TYPE_ACCELEROMETER, vector, now)) {
                    is MagneticReading.Ready -> deliver(reading.sample, now)
                    is MagneticReading.Rejected -> reject(reading.reason)
                    null -> Unit
                }
                return
            }
            if (lastAt[type]?.let { at <= it } == true) return
            // A future/malformed timestamp must not become an ordering fence for the sensor.
            if (at !in 0..now || now - at >= MountOrientation.MAX_AGE_MS) {
                reject(CompassFailure.STALE_FIX)
                return
            }
            lastAt[type] = at
            if (!highAccuracy) {
                reject(CompassFailure.MAGNETIC_INTERFERENCE)
                return
            }
            val uncertainty = event.values.getOrNull(4)?.toDouble()
            if (uncertainty == null || !uncertainty.isFinite() || uncertainty < 0.0) {
                // Missing angular evidence is a format/capability failure, not permission to
                // label an inaccurate vector reliable. Try another magnetic backend once.
                if (remaining.isEmpty()) {
                    reject(CompassFailure.ORIENTATION_ACCURACY_UNKNOWN)
                    return
                }
                release(this)
                val replaced = registerNext(remaining, owner, onSample)
                if (generation == owner) onSample(null,
                    if (replaced) CompassFailure.WAITING_FOR_FIX else CompassFailure.ORIENTATION_UNAVAILABLE)
                return
            }
            if (event.values.size < 4 || event.values.take(4).any { !it.isFinite() }) {
                reject(CompassFailure.INVALID_FIX)
                return
            }
            val norm = event.values.take(4).sumOf { it.toDouble() * it }
            if (norm !in 0.95..1.05) {
                reject(CompassFailure.INVALID_FIX)
                return
            }
            SensorManager.getRotationMatrixFromVector(matrix, event.values)
            SensorManager.getOrientation(matrix, angles)
            deliver(MountOrientation(
                (Math.toDegrees(angles[0].toDouble()) + 360.0) % 360.0,
                Math.toDegrees(angles[1].toDouble()), Math.toDegrees(angles[2].toDouble()),
                Math.toDegrees(checkNotNull(uncertainty)), true, at,
            ), now)
        }

        private fun deliver(sample: MountOrientation, now: Long) {
            val failure = when (sample.qualityAt(now)) {
                BearingQuality.RELIABLE -> null
                BearingQuality.STALE -> CompassFailure.STALE_FIX
                BearingQuality.INACCURATE -> CompassFailure.MAGNETIC_INTERFERENCE
                else -> CompassFailure.INVALID_FIX
            }
            if (failure != null) return reject(failure)
            // Only valid emissions are throttled; a bad field/status always withdraws promptly.
            if (deliveredAt != Long.MIN_VALUE && now - deliveredAt < 250L) return
            deliveredAt = now
            expiration?.let(handler::removeCallbacks)
            expiration = Runnable {
                if (active === this) reject(CompassFailure.STALE_FIX)
            }.also { handler.postDelayed(it, MountOrientation.MAX_AGE_MS - (now - sample.observedAtMillis)) }
            onSample(sample, null)
        }

        private fun reject(reason: CompassFailure) {
            expiration?.let(handler::removeCallbacks)
            expiration = null
            deliveredAt = Long.MIN_VALUE
            onSample(null, reason)
        }
    }

    private fun release(subscription: Subscription) {
        if (active === subscription) {
            active = null
            expiration?.let(handler::removeCallbacks)
            expiration = null
        }
        runCatching { manager?.unregisterListener(subscription) }
    }

    fun stop() {
        generation++
        val previous = active
        active = null
        expiration?.let(handler::removeCallbacks)
        expiration = null
        previous?.let { runCatching { manager?.unregisterListener(it) } }
    }

    companion object {
        fun available(context: Context): Boolean = candidates(
            context.applicationContext.getSystemService(SensorManager::class.java),
        ).isNotEmpty()

        private fun candidates(manager: SensorManager?): List<Candidate> {
            manager ?: return emptyList()
            val rotation = manager.getDefaultSensor(Sensor.TYPE_ROTATION_VECTOR)
            val geomagnetic = manager.getDefaultSensor(Sensor.TYPE_GEOMAGNETIC_ROTATION_VECTOR)
            val magnetic = manager.getDefaultSensor(Sensor.TYPE_MAGNETIC_FIELD)
            val acceleration = manager.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)
            return magneticSensorOrder(rotation != null, geomagnetic != null, magnetic != null && acceleration != null).map { kind ->
                Candidate(kind, when (kind) {
                    MagneticSensorKind.ROTATION -> listOf(checkNotNull(rotation))
                    MagneticSensorKind.GEOMAGNETIC_ROTATION -> listOf(checkNotNull(geomagnetic))
                    MagneticSensorKind.MAGNETOMETER -> listOf(checkNotNull(magnetic), checkNotNull(acceleration))
                })
            }
        }
    }
}
