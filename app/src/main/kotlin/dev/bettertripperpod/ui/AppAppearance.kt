package dev.bettertripperpod.ui

import android.app.UiModeManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.SharedPreferences
import androidx.annotation.StringRes
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.State
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.repeatOnLifecycle
import androidx.core.content.ContextCompat
import androidx.core.content.edit
import dev.bettertripperpod.R
import dev.bettertripperpod.core.display.AutomaticPodAppearance
import dev.bettertripperpod.core.protocol.PodAppearance
import dev.bettertripperpod.integration.PodEnvironment
import java.time.LocalTime
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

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
    val theme: AppPalette = AppPalette.DEFAULT,
) {
    companion object {
        /** Legacy manual brightness is deliberately ignored; retain only the selected palette. */
        fun fromSaved(stored: Map<String, *>) = AppAppearance(
            AppPalette.entries.firstOrNull { it.id == stored["palette"] } ?: AppPalette.DEFAULT,
        )
    }
}

/** Shared by activities in this process. Only the color palette is saved. */
internal object AppAppearancePreferences {
    private const val MODE = "mode"
    private const val PALETTE = "palette"
    private lateinit var preferences: SharedPreferences
    private val settings = MutableStateFlow(AppAppearance())

    fun observe(context: Context): StateFlow<AppAppearance> {
        if (!::preferences.isInitialized) {
            preferences = context.applicationContext.getSharedPreferences(PodEnvironment.storageName("appearance"), Context.MODE_PRIVATE)
            val stored = preferences.all
            settings.value = AppAppearance.fromSaved(stored)
            if (MODE in stored) preferences.edit { remove(MODE) }
        }
        return settings
    }

    fun save(context: Context, appearance: AppAppearance) {
        val previous = observe(context).value
        if (previous == appearance) return
        preferences.edit {
            putString(PALETTE, appearance.theme.id)
        }
        settings.value = appearance
    }
}

@Composable
internal fun appAppearance(): State<AppAppearance> {
    val context = LocalContext.current
    return remember(context) { AppAppearancePreferences.observe(context) }.collectAsStateWithLifecycle()
}

internal val LocalAppDarkMode = staticCompositionLocalOf { false }

/** Visible UI shares the Pod's clock schedule; resume and wall-clock edits resample immediately. */
@Composable
internal fun automaticAppDarkMode(): Boolean {
    val context = LocalContext.current
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val dark by produceState(
        initialValue = AutomaticPodAppearance.resolve(LocalTime.now()) == PodAppearance.NIGHT,
        context, lifecycle,
    ) {
        var appliedDark: Boolean? = null
        fun refresh() {
            val current = AutomaticPodAppearance.resolve(LocalTime.now()) == PodAppearance.NIGHT
            value = current
            if (appliedDark != current && !PodEnvironment.isEmbedded()) {
                // Replace any older persisted application override using the shared schedule.
                context.getSystemService(UiModeManager::class.java)?.setApplicationNightMode(
                    if (current) UiModeManager.MODE_NIGHT_YES else UiModeManager.MODE_NIGHT_NO,
                )
                appliedDark = current
            }
        }
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            val receiver = object : BroadcastReceiver() {
                override fun onReceive(context: Context, intent: Intent) = refresh()
            }
            ContextCompat.registerReceiver(context, receiver, IntentFilter().apply {
                addAction(Intent.ACTION_TIME_CHANGED)
                addAction(Intent.ACTION_TIMEZONE_CHANGED)
                addAction(Intent.ACTION_DATE_CHANGED)
            }, ContextCompat.RECEIVER_NOT_EXPORTED)
            try {
                while (true) {
                    refresh()
                    delay(60_000L - System.currentTimeMillis().mod(60_000L))
                }
            } finally {
                context.unregisterReceiver(receiver)
            }
        }
    }
    return dark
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
