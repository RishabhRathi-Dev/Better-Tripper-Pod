package dev.bettertripperpod.maps

import android.app.Notification
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import dev.bettertripperpod.core.maps.DistanceParser
import dev.bettertripperpod.core.maps.GuidanceParser
import dev.bettertripperpod.core.model.GuidanceReading
import dev.bettertripperpod.core.model.GuidanceUnavailableReason
import dev.bettertripperpod.core.model.Maneuver
import java.util.Locale

/** Matches the redacted right and left captures from the automated driving profile. */
internal object EmulatorMapsProfile {
    private const val MAPS_VERSION = "11.129.0103"
    private const val DENSITY = 420
    private const val BITMAP_EDGE = 126
    private val maneuvers = mapOf(
        "039e11988b45ebb8b9bbb605997fedf4ceaa455d0c91a086d51623e6df8e4e4b" to Maneuver.RIGHT,
        "c8df6b7b1c832b58abb6e18409614b1937cd147d7c509c76208803311db59eb2" to Maneuver.LEFT,
    )

    fun matchesDevice(context: Context): Boolean {
        val configuration = context.resources.configuration
        if (Build.VERSION.SDK_INT != 35 || configuration.densityDpi != DENSITY ||
            configuration.locales[0] != Locale.US
        ) return false
        return try {
            context.packageManager.getPackageInfo(MAPS_PACKAGE, 0).versionName == MAPS_VERSION
        } catch (_: PackageManager.NameNotFoundException) {
            false
        }
    }

    fun isNavigation(notification: Notification): Boolean =
        notification.category == Notification.CATEGORY_NAVIGATION

    fun read(context: Context, notification: Notification): GuidanceReading {
        if (!isNavigation(notification)) return unavailable(GuidanceUnavailableReason.UNSUPPORTED_LAYOUT)
        return try {
            val title = notification.extras?.getCharSequence(Notification.EXTRA_TITLE)
            if (title != null && title.length > DistanceParser.MAX_TOKEN_LENGTH) {
                return unavailable(GuidanceUnavailableReason.INVALID_DISTANCE)
            }
            if (title.isNullOrBlank()) return unavailable(GuidanceUnavailableReason.MISSING_DISTANCE)
            val bitmap = MapsBitmapProbe.inspect(context, notification.getLargeIcon())
                ?: return unavailable(GuidanceUnavailableReason.UNKNOWN_MANEUVER)
            if (bitmap.width != BITMAP_EDGE || bitmap.height != BITMAP_EDGE) {
                return unavailable(GuidanceUnavailableReason.UNSUPPORTED_LAYOUT)
            }
            val reading = GuidanceParser.parse(maneuvers[bitmap.fingerprint], title.toString(), Locale.US)
            if (reading is GuidanceReading.Available && reading.guidance.distanceMeters == 0) {
                unavailable(GuidanceUnavailableReason.MISSING_DISTANCE)
            } else {
                reading
            }
        } catch (_: RuntimeException) {
            unavailable(GuidanceUnavailableReason.UNSUPPORTED_LAYOUT)
        }
    }

    private fun unavailable(reason: GuidanceUnavailableReason) = GuidanceReading.Unavailable(reason)
}
