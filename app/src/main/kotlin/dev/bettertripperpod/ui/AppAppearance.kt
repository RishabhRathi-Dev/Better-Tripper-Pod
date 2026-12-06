package dev.bettertripperpod.ui

import android.app.UiModeManager
import android.content.Context
import android.content.SharedPreferences
import androidx.annotation.StringRes
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.core.content.edit
import dev.bettertripperpod.R
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

internal enum class AppearanceMode(val id: String, @param:StringRes val label: Int, val platformMode: Int) {
    SYSTEM("system", R.string.appearance_system, UiModeManager.MODE_NIGHT_AUTO),
    LIGHT("light", R.string.appearance_light, UiModeManager.MODE_NIGHT_NO),
    DARK("dark", R.string.appearance_dark, UiModeManager.MODE_NIGHT_YES);

    fun isDark(systemDark: Boolean): Boolean = when (this) {
        SYSTEM -> systemDark
        LIGHT -> false
        DARK -> true
    }
}

internal enum class AppPalette(
    val id: String,
    @param:StringRes val label: Int,
    private val light: ColorScheme,
    private val dark: ColorScheme,
) {
    DEFAULT(
        "default", R.string.appearance_default,
        lightPalette(0xFF246446, 0xFFF7FAF7, 0xFF171D19, 0xFFE1EAE2, 0xFF414942, 0xFF98D8B1),
        darkPalette(0xFF98D8B1, 0xFF073923, 0xFF131A16, 0xFFE0E9E1, 0xFF2C382F, 0xFFC0CEC3),
    ),
    SLATE(
        "slate", R.string.appearance_slate,
        lightPalette(0xFF355578, 0xFFF5F8FF, 0xFF172233, 0xFFE3E9F4, 0xFF3A4A60, 0xFFADC9F1),
        darkPalette(0xFFADC9F1, 0xFF18324E, 0xFF111924, 0xFFE0E9FA, 0xFF2D3C51, 0xFFC0CDE3),
    ),
    AMBER(
        "amber", R.string.appearance_amber,
        lightPalette(0xFF775000, 0xFFFFFBF1, 0xFF251D0F, 0xFFF4E7CD, 0xFF594415, 0xFFFFC45B),
        darkPalette(0xFFFFC45B, 0xFF412D00, 0xFF1E180D, 0xFFF3E7CF, 0xFF45371C, 0xFFDED1B7),
    ),
    HIGH_CONTRAST(
        "high-contrast", R.string.appearance_high_contrast,
        lightPalette(0xFF002B5C, 0xFFFFFFFF, 0xFF000000, 0xFFD8E3F4, 0xFF0F1B2C, 0xFFE9F4FF),
        darkPalette(0xFFE9F4FF, 0xFF000000, 0xFF000000, 0xFFFFFFFF, 0xFF182536, 0xFFF0F5FF),
    );

    fun colors(darkMode: Boolean): ColorScheme = if (darkMode) dark else light
}

internal data class AppAppearance(
    val mode: AppearanceMode = AppearanceMode.SYSTEM,
    val theme: AppPalette = AppPalette.DEFAULT,
) {
    companion object {
        fun fromIds(mode: String?, palette: String?) = AppAppearance(
            AppearanceMode.entries.firstOrNull { it.id == mode } ?: AppearanceMode.SYSTEM,
            AppPalette.entries.firstOrNull { it.id == palette } ?: AppPalette.DEFAULT,
        )
    }
}

/** Shared by activities in this process. Only the two appearance choices are saved. */
internal object AppAppearancePreferences {
    private const val MODE = "mode"
    private const val PALETTE = "palette"
    private lateinit var preferences: SharedPreferences
    private val settings = MutableStateFlow(AppAppearance())

    fun observe(context: Context): StateFlow<AppAppearance> {
        if (!::preferences.isInitialized) {
            preferences = context.applicationContext.getSharedPreferences(dev.bettertripperpod.integration.PodEnvironment.storageName("appearance"), Context.MODE_PRIVATE)
            val stored = preferences.all
            settings.value = AppAppearance.fromIds(stored[MODE] as? String, stored[PALETTE] as? String)
        }
        return settings
    }

    fun save(context: Context, appearance: AppAppearance) {
        val previous = observe(context).value
        if (previous == appearance) return
        preferences.edit {
            putString(MODE, appearance.mode.id)
            putString(PALETTE, appearance.theme.id)
        }
        settings.value = appearance
        if (previous.mode != appearance.mode && !dev.bettertripperpod.integration.PodEnvironment.isEmbedded()) {
            context.getSystemService(UiModeManager::class.java)?.setApplicationNightMode(appearance.mode.platformMode)
        }
    }
}

@Composable
internal fun appAppearance(): State<AppAppearance> {
    val context = LocalContext.current
    return remember(context) { AppAppearancePreferences.observe(context) }.collectAsStateWithLifecycle()
}

private fun lightPalette(primary: Long, surface: Long, onSurface: Long, variant: Long, onVariant: Long, inversePrimary: Long) =
    lightColorScheme(
        primary = Color(primary), onPrimary = Color.White,
        primaryContainer = Color(variant), onPrimaryContainer = Color(onSurface),
        secondary = Color(onVariant), onSecondary = Color.White,
        secondaryContainer = Color(variant), onSecondaryContainer = Color(onSurface),
        tertiary = Color(primary), onTertiary = Color.White,
        background = Color(surface), onBackground = Color(onSurface),
        surface = Color(surface), onSurface = Color(onSurface),
        inverseSurface = Color(onSurface), inverseOnSurface = Color(surface), inversePrimary = Color(inversePrimary),
        surfaceVariant = Color(variant), onSurfaceVariant = Color(onVariant),
        surfaceContainer = Color(variant), surfaceContainerHigh = Color(variant),
        outline = Color(onVariant),
    )

private fun darkPalette(primary: Long, onPrimary: Long, surface: Long, onSurface: Long, variant: Long, onVariant: Long) =
    darkColorScheme(
        primary = Color(primary), onPrimary = Color(onPrimary),
        primaryContainer = Color(variant), onPrimaryContainer = Color(onSurface),
        secondary = Color(onVariant), onSecondary = Color(surface),
        secondaryContainer = Color(variant), onSecondaryContainer = Color(onSurface),
        tertiary = Color(primary), onTertiary = Color(onPrimary),
        background = Color(surface), onBackground = Color(onSurface),
        surface = Color(surface), onSurface = Color(onSurface),
        surfaceVariant = Color(variant), onSurfaceVariant = Color(onVariant),
        surfaceContainer = Color(variant), surfaceContainerHigh = Color(variant),
        outline = Color(onVariant),
    )
