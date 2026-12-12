package dev.bettertripperpod.route

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import androidx.core.content.ContextCompat
import dev.bettertripperpod.ble.PodDisplayPreferences
import dev.bettertripperpod.core.display.CompassBearing
import dev.bettertripperpod.core.display.CompassMode
import dev.bettertripperpod.core.display.MountedBearing
import dev.bettertripperpod.core.display.MovingBearing

internal enum class CompassFailure {
    LOCATION_PERMISSION, LOCATION_DISABLED, PROVIDER_UNAVAILABLE, LOCATION_SERVICE_START_DENIED,
    NOTIFICATION_ACCESS, MAPS_ACTIVE, MAPS_STATUS_UNAVAILABLE, WAITING_FOR_FIX, STALE_FIX,
    MISSING_BEARING, MISSING_SPEED, MISSING_BEARING_ACCURACY, LOW_SPEED, INACCURATE_BEARING, INVALID_FIX,
    CALIBRATION_REQUIRED, MOUNT_CONFIRMATION_REQUIRED, MOUNT_CHANGED, MOUNT_TILTED, ORIENTATION_UNAVAILABLE,
    ORIENTATION_ACCURACY_UNKNOWN, MAGNETIC_INTERFERENCE,
}

/** The visible preview or location foreground service owns this subscription. */
internal class ForegroundCourse(context: Context, private val followCompassPreference: Boolean = true) {
    private val app = context.applicationContext
    private val manager = app.getSystemService(LocationManager::class.java)
    private val preferences = PodDisplayPreferences(app)
    private val mountedSource = MountedCompassSource(app)
    private val handler = Handler(Looper.getMainLooper())
    private var listener: LocationListener? = null
    private var expiration: Runnable? = null

    fun requiresLocation(): Boolean = !followCompassPreference || preferences.compassMode == CompassMode.MOVING_GPS

    fun authorized(): Boolean = authorizationFailure() == null

    fun authorizationFailure(): CompassFailure? = if (requiresLocation()) {
        if (gpsAuthorized()) null else CompassFailure.LOCATION_PERMISSION
    } else {
        when {
            preferences.mountCalibration == null -> CompassFailure.CALIBRATION_REQUIRED
            !MountConfirmation.allows(preferences.mountCalibration) -> CompassFailure.MOUNT_CONFIRMATION_REQUIRED
            else -> null
        }
    }

    fun confirmMount(): Boolean {
        val calibration = preferences.mountCalibration ?: return false
        MountConfirmation.confirm(calibration)
        return true
    }

    fun revokeMountConfirmation() = MountConfirmation.revoke()

    private fun gpsAuthorized() = ContextCompat.checkSelfPermission(app, Manifest.permission.ACCESS_FINE_LOCATION) ==
        PackageManager.PERMISSION_GRANTED

    fun availabilityFailure(): CompassFailure? {
        if (!requiresLocation()) return if (mountedSource.available()) null else CompassFailure.ORIENTATION_UNAVAILABLE
        val gps = manager ?: return CompassFailure.PROVIDER_UNAVAILABLE
        if (!gps.hasProvider(LocationManager.GPS_PROVIDER)) return CompassFailure.PROVIDER_UNAVAILABLE
        return if (gps.isProviderEnabled(LocationManager.GPS_PROVIDER)) null else CompassFailure.LOCATION_DISABLED
    }

    fun start(onSample: (MovingBearing?) -> Unit): Boolean =
        startGpsWithDiagnostics { bearing, _ -> onSample(bearing) } == null

    fun startWithDiagnostics(onSample: (CompassBearing?, CompassFailure?) -> Unit): CompassFailure? {
        if (requiresLocation()) return startGpsWithDiagnostics(onSample)
        stop()
        authorizationFailure()?.let { return it }
        val calibration = preferences.mountCalibration ?: return CompassFailure.CALIBRATION_REQUIRED
        return mountedSource.start(calibration.sensorQuarterTurns) { sample, failure ->
            val denial = authorizationFailure()
            when {
                denial != null -> { stop(); onSample(null, denial) }
                preferences.compassMode != CompassMode.FIXED_MOUNT || preferences.mountCalibration != calibration -> {
                    stop()
                    onSample(null, CompassFailure.CALIBRATION_REQUIRED)
                }
                sample == null -> onSample(null, failure)
                else -> {
                    val mountFailure = MountConfirmation.sampleFailure(calibration, sample)
                    if (mountFailure == CompassFailure.MOUNT_CHANGED || mountFailure == CompassFailure.MOUNT_CONFIRMATION_REQUIRED) stop()
                    if (mountFailure == null) onSample(MountedBearing(sample, calibration, mountConfirmed = true), null)
                    else onSample(null, mountFailure)
                }
            }
        }
    }

    @SuppressLint("MissingPermission")
    private fun startGpsWithDiagnostics(onSample: (MovingBearing?, CompassFailure?) -> Unit): CompassFailure? {
        stop()
        if (!gpsAuthorized()) return CompassFailure.LOCATION_PERMISSION
        val gps = manager ?: return CompassFailure.PROVIDER_UNAVAILABLE
        if (!gps.hasProvider(LocationManager.GPS_PROVIDER)) return CompassFailure.PROVIDER_UNAVAILABLE
        val active = object : LocationListener {
            override fun onLocationChanged(location: Location) {
                if (listener !== this) return
                expiration?.let(handler::removeCallbacks)
                expiration = null
                if (!gpsAuthorized()) {
                    stop()
                    onSample(null, CompassFailure.LOCATION_PERMISSION)
                    return
                }
                val now = SystemClock.elapsedRealtime()
                val observedAt = location.elapsedRealtimeNanos / 1_000_000
                val age = now - observedAt
                val failure = when {
                    observedAt <= 0 || age !in 0 until SAMPLE_AGE_MILLIS -> CompassFailure.STALE_FIX
                    !location.hasBearing() -> CompassFailure.MISSING_BEARING
                    !location.hasSpeed() -> CompassFailure.MISSING_SPEED
                    !location.hasBearingAccuracy() -> CompassFailure.MISSING_BEARING_ACCURACY
                    else -> null
                }
                if (failure != null) {
                    onSample(null, failure)
                    return
                }
                val sample = MovingBearing(
                    location.bearing.toDouble(), location.speed.toDouble(),
                    location.bearingAccuracyDegrees.toDouble(), observedAt,
                )
                expiration = Runnable { if (listener === this) onSample(null, CompassFailure.STALE_FIX) }.also {
                    handler.postDelayed(it, SAMPLE_AGE_MILLIS - age)
                }
                onSample(sample, null)
            }

            override fun onProviderDisabled(provider: String) {
                if (listener === this) {
                    expiration?.let(handler::removeCallbacks)
                    expiration = null
                    onSample(null, CompassFailure.LOCATION_DISABLED)
                }
            }

            override fun onProviderEnabled(provider: String) {
                if (listener === this) onSample(null, CompassFailure.WAITING_FOR_FIX)
            }
        }
        listener = active
        return try {
            gps.requestLocationUpdates(LocationManager.GPS_PROVIDER, 1_000L, 0f, active, Looper.getMainLooper())
            null
        } catch (_: SecurityException) {
            stop()
            CompassFailure.LOCATION_PERMISSION
        } catch (_: IllegalArgumentException) {
            stop()
            CompassFailure.PROVIDER_UNAVAILABLE
        }
    }

    fun stop() {
        mountedSource.stop()
        expiration?.let(handler::removeCallbacks)
        expiration = null
        val active = listener ?: return
        listener = null
        manager?.removeUpdates(active)
    }

    private companion object {
        const val SAMPLE_AGE_MILLIS = 3_000L
    }
}
