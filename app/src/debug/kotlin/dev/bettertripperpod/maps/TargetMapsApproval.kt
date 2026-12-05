package dev.bettertripperpod.maps

import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.service.notification.StatusBarNotification
import dev.bettertripperpod.core.model.Guidance
import dev.bettertripperpod.core.model.GuidanceReading
import dev.bettertripperpod.core.model.Maneuver

/** Allows only arrows already present in the fixed Maps fixtures. */
internal object TargetMapsApproval {
    const val FRESH_MILLIS = 30_000L
    private const val PREFS = "target-maps-observations"
    private const val PROFILE = "profile"

    class Review internal constructor(
        val guidance: Guidance,
        internal val profile: String,
        internal val source: String,
        internal val postedAt: Long,
    )

    fun review(context: Context, candidate: StatusBarNotification): Review? {
        if (candidate.key.length !in 1..512 ||
            System.currentTimeMillis() - candidate.postTime !in 0 until FRESH_MILLIS
        ) return null
        val profile = profile(context) ?: return null
        val reading = EmulatorMapsProfile.read(context, candidate.notification, phoneCandidate = true)
            as? GuidanceReading.Available ?: return null
        return Review(reading.guidance, profile, candidate.key, candidate.postTime)
    }

    fun confirm(context: Context, current: Review, offered: Review): Boolean {
        if (current.source != offered.source || current.postedAt < offered.postedAt ||
            current.guidance != offered.guidance || current.profile != offered.profile
        ) return false
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val edit = prefs.edit()
        if (prefs.getString(PROFILE, null) != current.profile) edit.clear()
        return edit.putString(PROFILE, current.profile)
            .putBoolean(current.guidance.maneuver.name, true).commit()
    }

    fun hasAnyApproval(context: Context): Boolean {
        val approved = approvedPreferences(context) ?: return false
        return Maneuver.entries.any { approved.getBoolean(it.name, false) }
    }

    fun allows(context: Context, maneuver: Maneuver): Boolean =
        approvedPreferences(context)?.getBoolean(maneuver.name, false) == true

    private fun approvedPreferences(context: Context): android.content.SharedPreferences? {
        val fingerprint = profile(context) ?: return null
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        return prefs.takeIf { it.getString(PROFILE, null) == fingerprint }
    }

    private fun profile(context: Context): String? {
        val pkg = try {
            context.packageManager.getPackageInfo(MAPS_PACKAGE, 0)
        } catch (_: PackageManager.NameNotFoundException) {
            return null
        }
        val configuration = context.resources.configuration
        return listOf(
            Build.FINGERPRINT, pkg.longVersionCode, pkg.lastUpdateTime,
            configuration.densityDpi, configuration.locales.toLanguageTags(),
        ).joinToString("|")
    }
}
