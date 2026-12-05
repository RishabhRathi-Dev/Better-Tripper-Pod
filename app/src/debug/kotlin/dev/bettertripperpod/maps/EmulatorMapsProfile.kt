package dev.bettertripperpod.maps

import android.app.Notification
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import dev.bettertripperpod.core.maps.DistanceParser
import dev.bettertripperpod.core.maps.RecordedEmulatorMapsProfile
import dev.bettertripperpod.core.model.GuidanceReading
import dev.bettertripperpod.core.model.GuidanceUnavailableReason
import java.util.Locale

internal object EmulatorMapsProfile {
    fun matchesDevice(context: Context): Boolean {
        val configuration = context.resources.configuration
        val version = try {
            context.packageManager.getPackageInfo(MAPS_PACKAGE, 0).versionName
        } catch (_: PackageManager.NameNotFoundException) {
            return false
        }
        return RecordedEmulatorMapsProfile.matchesDevice(RecordedEmulatorMapsProfile.Device(
            Build.HARDWARE == "ranchu" || Build.HARDWARE == "goldfish",
            Build.VERSION.SDK_INT, configuration.densityDpi, configuration.locales[0] ?: Locale.ROOT, version,
        ))
    }

    fun isNavigation(notification: Notification): Boolean = notification.category == Notification.CATEGORY_NAVIGATION

    fun read(context: Context, notification: Notification, phoneCandidate: Boolean = false): GuidanceReading {
        if (!isNavigation(notification) || !phoneCandidate && !matchesDevice(context)) {
            return GuidanceReading.Unavailable(GuidanceUnavailableReason.UNSUPPORTED_LAYOUT)
        }
        return try {
            val locale = if (phoneCandidate) context.resources.configuration.locales[0] ?: Locale.ROOT else Locale.US
            val title = notification.extras?.getCharSequence(Notification.EXTRA_TITLE)
            if (title != null && title.length > DistanceParser.MAX_TOKEN_LENGTH) {
                return GuidanceReading.Unavailable(GuidanceUnavailableReason.INVALID_DISTANCE)
            }
            val bitmap = if (title.isNullOrBlank()) null else MapsBitmapProbe.inspect(context, notification.getLargeIcon())
                ?.let { RecordedEmulatorMapsProfile.Bitmap(it.width, it.height, it.fingerprint) }
            if (phoneCandidate) {
                RecordedEmulatorMapsProfile.readCandidate(true, title?.toString(), locale, bitmap)
            } else {
                RecordedEmulatorMapsProfile.readEmulatorCandidate(true, title?.toString(), bitmap)
            }
        } catch (_: RuntimeException) {
            GuidanceReading.Unavailable(GuidanceUnavailableReason.UNSUPPORTED_LAYOUT)
        }
    }
}
