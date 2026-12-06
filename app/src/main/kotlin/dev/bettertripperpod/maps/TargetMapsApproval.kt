package dev.bettertripperpod.maps

import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.os.SystemClock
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
        internal val observedAtMillis: Long,
    )

    fun review(context: Context, candidate: StatusBarNotification, observedAtMillis: Long): Review? {
        if (candidate.key.length !in 1..512 ||
            !freshMapsObservation(observedAtMillis, SystemClock.elapsedRealtime())
        ) return null
        val profile = profile(context) ?: return null
        val cue = EmulatorMapsProfile.readCue(context, candidate.notification, phoneCandidate = true)
        val guidance = fixedFixtureGuidance(cue) ?: return null
        return Review(guidance, profile, candidate.key, candidate.postTime, observedAtMillis)
    }

    /** Custom corrections authorize one image key; they must not grant maneuver-wide fixture approval. */
    internal fun fixedFixtureGuidance(cue: EmulatorMapsProfile.Cue): Guidance? {
        if (cue.customMapping != null) return null
        return (cue.reading as? GuidanceReading.Available)?.guidance?.takeIf { it.maneuver.isBaseline }
    }

    fun confirm(context: Context, current: Review, offered: Review): Boolean {
        val now = SystemClock.elapsedRealtime()
        if (!freshMapsObservation(current.observedAtMillis, now) || !freshMapsObservation(offered.observedAtMillis, now)) return false
        if (current.source != offered.source ||
            current.guidance != offered.guidance || current.profile != offered.profile
        ) return false
        val prefs = context.getSharedPreferences(dev.bettertripperpod.integration.PodEnvironment.storageName(PREFS), Context.MODE_PRIVATE)
        // Approval must report persistence failure; KTX edit(commit = true) discards that result.
        @SuppressLint("UseKtx")
        val edit = prefs.edit()
        if (prefs.getString(PROFILE, null) != current.profile) edit.clear()
        return edit.putString(PROFILE, current.profile)
            .putBoolean(current.guidance.maneuver.name, true).commit()
    }

    fun allows(context: Context, maneuver: Maneuver): Boolean =
        approvedPreferences(context)?.getBoolean(maneuver.name, false) == true

    private fun approvedPreferences(context: Context): android.content.SharedPreferences? {
        val fingerprint = profile(context) ?: return null
        val prefs = context.getSharedPreferences(dev.bettertripperpod.integration.PodEnvironment.storageName(PREFS), Context.MODE_PRIVATE)
        return prefs.takeIf { it.getString(PROFILE, null) == fingerprint }
    }

    internal fun profile(context: Context): String? {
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
