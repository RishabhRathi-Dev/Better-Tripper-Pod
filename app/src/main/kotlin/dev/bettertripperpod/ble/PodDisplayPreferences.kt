package dev.bettertripperpod.ble

import android.content.Context
import androidx.core.content.edit
import dev.bettertripperpod.core.display.CompassMode
import dev.bettertripperpod.core.display.MountCalibration
import dev.bettertripperpod.core.display.PodAppearancePreference
import dev.bettertripperpod.route.MountedCompassSource

internal class PodDisplayPreferences(context: Context) {
    private val preferences = context.applicationContext.getSharedPreferences(dev.bettertripperpod.integration.PodEnvironment.storageName("pod-display"), Context.MODE_PRIVATE)
    val hasMagneticCompass: Boolean = MountedCompassSource.available(context)

    init {
        // Retire old manual overrides while preserving Compass and mount settings.
        if (preferences.contains("appearance")) preferences.edit { remove("appearance") }
    }

    val appearance: PodAppearancePreference get() = PodAppearancePreference.BY_LOCAL_TIME

    var idleCompass: Boolean
        get() = preferences.getBoolean("idle-compass", false)
        set(value) {
            preferences.edit { putBoolean("idle-compass", value) }
        }

    var compassMode: CompassMode
        get() = resolveCompassMode(preferences.getString("compass-mode", null))
        set(value) {
            preferences.edit { putString("compass-mode", value.name) }
        }

    var mountCalibration: MountCalibration?
        get() = MountCalibration.decode(preferences.getString("mount-calibration", null))
        set(value) {
            preferences.edit {
                if (value == null) remove("mount-calibration")
                else putString("mount-calibration", value.encode())
            }
        }

    companion object {
        val compassModes = listOf(CompassMode.MOVING_GPS, CompassMode.FIXED_MOUNT)
    }
}

/** Carry-friendly GPS is the default; an explicit source choice remains authoritative. */
internal fun resolveCompassMode(savedMode: String?): CompassMode =
    CompassMode.entries.firstOrNull { it.name == savedMode } ?: CompassMode.MOVING_GPS
