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

    var appearance: PodAppearancePreference
        get() = appearances.firstOrNull { it.name == preferences.getString("appearance", null) }
            ?: PodAppearancePreference.DAY
        set(value) {
            require(value in appearances)
            preferences.edit { putString("appearance", value.name) }
        }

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
        get() {
            val fields = preferences.getString("mount-calibration", null)?.split(',') ?: return null
            if (fields.size != 3) return null
            val values = fields.map { it.toDoubleOrNull() ?: return null }
            return runCatching { MountCalibration(values[0], values[1], values[2]) }.getOrNull()
        }
        set(value) {
            preferences.edit {
                if (value == null) remove("mount-calibration")
                else putString("mount-calibration", "${value.offsetDegrees},${value.pitchDegrees},${value.rollDegrees}")
            }
        }

    companion object {
        val appearances = listOf(PodAppearancePreference.DAY, PodAppearancePreference.NIGHT, PodAppearancePreference.BY_LOCAL_TIME)
        val compassModes = listOf(CompassMode.MOVING_GPS, CompassMode.FIXED_MOUNT)
    }
}

/** Carry-friendly GPS is the default; an explicit source choice remains authoritative. */
internal fun resolveCompassMode(savedMode: String?): CompassMode =
    CompassMode.entries.firstOrNull { it.name == savedMode } ?: CompassMode.MOVING_GPS
