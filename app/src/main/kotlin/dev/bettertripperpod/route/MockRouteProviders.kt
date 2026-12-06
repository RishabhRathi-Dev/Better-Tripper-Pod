package dev.bettertripperpod.route

import android.annotation.SuppressLint
import android.content.Context
import android.location.Location
import android.location.LocationManager
import android.location.provider.ProviderProperties
import android.os.SystemClock

internal class MockRouteProviders(private val context: Context) {
    private val locationManager = checkNotNull(context.getSystemService(LocationManager::class.java))
    private val owned = preferences(context).getStringSet(PROVIDERS, emptySet()).orEmpty().toMutableSet()
    private val active = linkedSetOf<String>()

    val locationEnabled: Boolean get() = locationManager.isLocationEnabled
    val activeProviders: Set<String> get() = active.toSet()

    fun enable() {
        check(cleanup())
        add(LocationManager.GPS_PROVIDER)
        try {
            add(LocationManager.FUSED_PROVIDER)
        } catch (_: RuntimeException) {
            remove(LocationManager.FUSED_PROVIDER)
        }
    }

    fun inject(sample: MockRouteSample, speed: Float) {
        val wallTime = System.currentTimeMillis()
        val elapsedNanos = SystemClock.elapsedRealtimeNanos()
        for (provider in active.toList()) {
            val fix = Location(provider).apply {
                latitude = sample.point.latitude
                longitude = sample.point.longitude
                accuracy = 3f
                time = wallTime
                elapsedRealtimeNanos = elapsedNanos
                this.speed = speed
                speedAccuracyMetersPerSecond = 1f
                if (speed > 0f) {
                    bearing = sample.bearing
                    bearingAccuracyDegrees = 5f
                }
            }
            try {
                locationManager.setTestProviderLocation(provider, fix)
            } catch (failure: RuntimeException) {
                if (provider != LocationManager.FUSED_PROVIDER || !remove(provider)) throw failure
            }
        }
    }

    fun cleanup(): Boolean {
        for (provider in owned.toList().asReversed()) remove(provider)
        return owned.isEmpty()
    }

    private fun add(provider: String) {
        owned.add(provider)
        storeOwned()
        val properties = ProviderProperties.Builder()
            .setHasSatelliteRequirement(provider == LocationManager.GPS_PROVIDER)
            .setHasBearingSupport(true)
            .setHasSpeedSupport(true)
            .setAccuracy(ProviderProperties.ACCURACY_FINE)
            .setPowerUsage(ProviderProperties.POWER_USAGE_LOW)
            .build()
        locationManager.addTestProvider(provider, properties)
        locationManager.setTestProviderEnabled(provider, true)
        active.add(provider)
    }

    private fun remove(provider: String): Boolean {
        active.remove(provider)
        if (provider !in owned) return true
        if (!MockRouteReplay.hasMockAccess(context)) return false
        return try {
            locationManager.removeTestProvider(provider)
            if (!MockRouteReplay.hasMockAccess(context)) return false
            owned.remove(provider)
            storeOwned()
            true
        } catch (_: RuntimeException) {
            owned.add(provider)
            false
        }
    }

    // KTX edit(commit = true) discards the result; cleanup ownership must reach disk before provider changes.
    @SuppressLint("UseKtx")
    private fun storeOwned() {
        check(preferences(context).edit().putStringSet(PROVIDERS, owned.toSet()).commit())
    }

    companion object {
        private const val PROVIDERS = "providers"

        fun hasPendingCleanup(context: Context): Boolean =
            !preferences(context).getStringSet(PROVIDERS, emptySet()).isNullOrEmpty()

        private fun preferences(context: Context) =
            context.getSharedPreferences(dev.bettertripperpod.integration.PodEnvironment.storageName("debugMockRoute"), Context.MODE_PRIVATE)
    }
}
