package dev.bettertripperpod.core.maps

import dev.bettertripperpod.core.model.GuidanceReading
import dev.bettertripperpod.core.model.GuidanceUnavailableReason
import dev.bettertripperpod.core.model.Maneuver
import java.util.Locale

/** The recorded emulator layout and the captured turn signatures available for parked comparison. */
object RecordedEmulatorMapsProfile {
    private const val MAPS_VERSION = "11.129.0103"
    private const val ANDROID_SDK = 35
    private const val DENSITY_DPI = 420
    private const val BITMAP_EDGE = 126
    private const val PHONE_BITMAP_EDGE = 90
    private const val PHONE_MODEL = "CPH2401"
    private const val PHONE_ANDROID_SDK = 34
    private const val PHONE_DENSITY_DPI = 480
    private const val PHONE_MAPS_VERSION = "26.48.00.1027729593"
    private const val RIGHT_BITMAP = "039e11988b45ebb8b9bbb605997fedf4ceaa455d0c91a086d51623e6df8e4e4b"
    private const val LEFT_BITMAP = "c8df6b7b1c832b58abb6e18409614b1937cd147d7c509c76208803311db59eb2"
    private const val PHONE_LEFT_BITMAP = "087647aa5beb0f7f6a84a147174c6305a99444e235de7a28d08991985fdd7ad5"

    data class Device(
        val isEmulator: Boolean,
        val androidSdk: Int,
        val densityDpi: Int,
        val locale: Locale,
        val mapsVersion: String?,
        val model: String? = null,
    )

    data class Bitmap(val width: Int, val height: Int, val fingerprint: String)

    fun matchesDevice(device: Device): Boolean =
        device.isEmulator && device.androidSdk == ANDROID_SDK && device.densityDpi == DENSITY_DPI &&
            device.locale == Locale.US && device.mapsVersion == MAPS_VERSION

    fun matchesVerifiedPhone(device: Device): Boolean =
        !device.isEmulator && device.model == PHONE_MODEL && device.androidSdk == PHONE_ANDROID_SDK &&
            device.densityDpi == PHONE_DENSITY_DPI && device.locale == Locale.US && device.mapsVersion == PHONE_MAPS_VERSION

    /** This exact phone turn was compared with the rider's Maps banner while parked. */
    fun readVerifiedPhoneCue(
        device: Device,
        isNavigation: Boolean,
        title: String?,
        bitmap: Bitmap?,
    ): GuidanceReading.Available? {
        if (!matchesVerifiedPhone(device) || bitmap != Bitmap(PHONE_BITMAP_EDGE, PHONE_BITMAP_EDGE, PHONE_LEFT_BITMAP)) {
            return null
        }
        return readCandidate(isNavigation, title, device.locale, bitmap) as? GuidanceReading.Available
    }

    fun read(device: Device, isNavigation: Boolean, title: String?, bitmap: Bitmap?): GuidanceReading {
        if (!matchesDevice(device)) return unavailable(GuidanceUnavailableReason.UNSUPPORTED_LAYOUT)
        return readEmulatorCandidate(isNavigation, title, bitmap)
    }

    /** Parse after checking the exact emulator configuration with [matchesDevice]. */
    fun readEmulatorCandidate(isNavigation: Boolean, title: String?, bitmap: Bitmap?): GuidanceReading =
        readTurn(isNavigation, title, Locale.US, bitmap, allowPhoneFixture = false)

    /** A match for comparison with Maps on a parked phone. Compatibility needs separate approval. */
    fun readCandidate(isNavigation: Boolean, title: String?, locale: Locale, bitmap: Bitmap?): GuidanceReading =
        readTurn(isNavigation, title, locale, bitmap, allowPhoneFixture = true)

    private fun readTurn(
        isNavigation: Boolean,
        title: String?,
        locale: Locale,
        bitmap: Bitmap?,
        allowPhoneFixture: Boolean,
    ): GuidanceReading {
        if (!isNavigation) return unavailable(GuidanceUnavailableReason.UNSUPPORTED_LAYOUT)
        if (title != null && title.length > DistanceParser.MAX_TOKEN_LENGTH) {
            return unavailable(GuidanceUnavailableReason.INVALID_DISTANCE)
        }
        if (title.isNullOrBlank()) return unavailable(GuidanceUnavailableReason.MISSING_DISTANCE)
        if (bitmap == null) return unavailable(GuidanceUnavailableReason.UNKNOWN_MANEUVER)
        val emulatorSize = bitmap.width == BITMAP_EDGE && bitmap.height == BITMAP_EDGE
        val phoneSize = allowPhoneFixture && locale == Locale.US &&
            bitmap.width == PHONE_BITMAP_EDGE && bitmap.height == PHONE_BITMAP_EDGE
        if (!emulatorSize && !phoneSize) {
            return unavailable(GuidanceUnavailableReason.UNSUPPORTED_LAYOUT)
        }
        val maneuver = when {
            emulatorSize && bitmap.fingerprint == LEFT_BITMAP -> Maneuver.LEFT
            emulatorSize && bitmap.fingerprint == RIGHT_BITMAP -> Maneuver.RIGHT
            phoneSize && bitmap.fingerprint == PHONE_LEFT_BITMAP -> Maneuver.LEFT
            else -> null
        }
        val reading = GuidanceParser.parse(maneuver, title, locale)
        return if (reading is GuidanceReading.Available && reading.guidance.distanceMeters == 0) {
            unavailable(GuidanceUnavailableReason.MISSING_DISTANCE)
        } else {
            reading
        }
    }

    private fun unavailable(reason: GuidanceUnavailableReason) = GuidanceReading.Unavailable(reason)
}
