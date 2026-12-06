package dev.bettertripperpod.ble

import android.content.Context
import dev.bettertripperpod.core.display.PodAppearancePreference

internal class PodDisplayPreferences(context: Context) {
    private val preferences = context.applicationContext.getSharedPreferences("pod-display", Context.MODE_PRIVATE)

    var appearance: PodAppearancePreference
        get() = appearances.firstOrNull { it.name == preferences.getString("appearance", null) }
            ?: PodAppearancePreference.DAY
        set(value) {
            require(value in appearances)
            preferences.edit().putString("appearance", value.name).apply()
        }

    var idleCompass: Boolean
        get() = preferences.getBoolean("idle-compass", false)
        set(value) {
            preferences.edit().putBoolean("idle-compass", value).apply()
        }

    companion object {
        val appearances = listOf(PodAppearancePreference.DAY, PodAppearancePreference.NIGHT, PodAppearancePreference.BY_LOCAL_TIME)
    }
}
