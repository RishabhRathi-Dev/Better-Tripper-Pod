package dev.bettertripperpod.maps

import android.app.Notification
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import dev.bettertripperpod.core.maps.DistanceParser
import dev.bettertripperpod.core.maps.RecordedEmulatorMapsProfile
import dev.bettertripperpod.core.maps.GuidanceParser
import dev.bettertripperpod.core.model.GuidanceReading
import dev.bettertripperpod.core.model.GuidanceUnavailableReason
import java.util.Locale

internal object EmulatorMapsProfile {
    data class Cue(
        val reading: GuidanceReading,
        val verifiedPhoneFixture: Boolean = false,
        val bitmap: RecordedEmulatorMapsProfile.Bitmap? = null,
        val customMapping: MapsSymbolMapping? = null,
    )

    fun matchesDevice(context: Context): Boolean =
        device(context)?.let(RecordedEmulatorMapsProfile::matchesDevice) == true

    fun matchesVerifiedPhone(context: Context): Boolean =
        device(context)?.let(RecordedEmulatorMapsProfile::matchesVerifiedPhone) == true

    private fun device(context: Context): RecordedEmulatorMapsProfile.Device? {
        val configuration = context.resources.configuration
        val version = try {
            context.packageManager.getPackageInfo(MAPS_PACKAGE, 0).versionName
        } catch (_: PackageManager.NameNotFoundException) {
            return null
        }
        return RecordedEmulatorMapsProfile.Device(
            Build.HARDWARE == "ranchu" || Build.HARDWARE == "goldfish",
            Build.VERSION.SDK_INT, configuration.densityDpi, configuration.locales[0] ?: Locale.ROOT, version, Build.MODEL,
        )
    }

    fun isNavigation(notification: Notification): Boolean = notification.category == Notification.CATEGORY_NAVIGATION

    fun read(context: Context, notification: Notification, phoneCandidate: Boolean = false): GuidanceReading =
        readCue(context, notification, phoneCandidate).reading

    fun readCue(context: Context, notification: Notification, phoneCandidate: Boolean): Cue {
        if (!isNavigation(notification) || !phoneCandidate && !matchesDevice(context)) {
            return Cue(GuidanceReading.Unavailable(GuidanceUnavailableReason.UNSUPPORTED_LAYOUT))
        }
        return try {
            val locale = if (phoneCandidate) context.resources.configuration.locales[0] ?: Locale.ROOT else Locale.US
            val title = notification.extras?.getCharSequence(Notification.EXTRA_TITLE)
            if (title != null && title.length > DistanceParser.MAX_TOKEN_LENGTH) {
                return Cue(GuidanceReading.Unavailable(GuidanceUnavailableReason.INVALID_DISTANCE))
            }
            val bitmap = if (title.isNullOrBlank()) null else MapsBitmapProbe.inspect(context, notification.getLargeIcon())
                ?.let { RecordedEmulatorMapsProfile.Bitmap(it.width, it.height, it.fingerprint) }
            val correction = CustomMapsSymbols.find(context, bitmap)
            if (correction != null) {
                val reading = GuidanceParser.parse(correction.maneuver, title?.toString(), locale)
                if (reading is GuidanceReading.Available && reading.guidance.distanceMeters > 0) {
                    return Cue(reading, bitmap = bitmap, customMapping = correction)
                }
                return Cue(GuidanceReading.Unavailable(GuidanceUnavailableReason.INVALID_DISTANCE), bitmap = bitmap)
            }
            if (phoneCandidate) {
                val verified = device(context)?.let {
                    RecordedEmulatorMapsProfile.readVerifiedPhoneCue(it, true, title?.toString(), bitmap)
                }
                if (verified != null) Cue(verified, verifiedPhoneFixture = true, bitmap = bitmap)
                else Cue(RecordedEmulatorMapsProfile.readCandidate(true, title?.toString(), locale, bitmap), bitmap = bitmap)
            } else {
                Cue(RecordedEmulatorMapsProfile.readEmulatorCandidate(true, title?.toString(), bitmap), bitmap = bitmap)
            }
        } catch (_: RuntimeException) {
            Cue(GuidanceReading.Unavailable(GuidanceUnavailableReason.UNSUPPORTED_LAYOUT))
        }
    }
}
