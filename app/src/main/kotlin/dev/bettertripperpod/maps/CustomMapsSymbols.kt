package dev.bettertripperpod.maps

import android.app.Notification
import android.annotation.SuppressLint
import android.content.Context
import android.os.SystemClock
import android.service.notification.StatusBarNotification
import androidx.core.content.edit
import dev.bettertripperpod.core.maps.DistanceParser
import dev.bettertripperpod.core.maps.RecordedEmulatorMapsProfile
import dev.bettertripperpod.core.model.Maneuver
import java.util.Locale

internal object CustomMapsSymbols {
    private const val PREFS = "custom-maps-symbols"
    private const val PROFILE = "profile"
    private const val MAX_MAPPINGS = 64

    class Review internal constructor(
        val image: MapsBitmapObservation,
        val distanceMeters: Int,
        internal val profile: String,
        internal val source: String,
        internal val observedAtMillis: Long,
    ) {
        val key = MapsSymbolKey(image.width, image.height, image.fingerprint)
    }

    fun review(context: Context, source: StatusBarNotification, observedAtMillis: Long): Review? {
        if (source.key.length !in 1..512 || !EmulatorMapsProfile.isNavigation(source.notification) ||
            !freshMapsObservation(observedAtMillis, SystemClock.elapsedRealtime())
        ) return null
        return try {
            val title = source.notification.extras?.getCharSequence(Notification.EXTRA_TITLE) ?: return null
            if (title.length !in 1..DistanceParser.MAX_TOKEN_LENGTH) return null
            val locale = context.resources.configuration.locales[0] ?: Locale.ROOT
            val meters = DistanceParser.parseMeters(title.toString(), locale)?.takeIf { it > 0 } ?: return null
            val image = MapsBitmapProbe.inspect(context, source.notification.getLargeIcon()) ?: return null
            Review(image, meters, TargetMapsApproval.profile(context) ?: return null, source.key, observedAtMillis)
        } catch (_: RuntimeException) {
            null
        }
    }

    fun save(context: Context, current: Review, offered: Review, maneuver: Maneuver): Boolean {
        val now = SystemClock.elapsedRealtime()
        if (!freshMapsObservation(current.observedAtMillis, now) || !freshMapsObservation(offered.observedAtMillis, now)) return false
        if (current.source != offered.source || current.profile != offered.profile ||
            current.key != offered.key || current.distanceMeters != offered.distanceMeters
        ) return false
        val items = mappings(context)
        if (items.size >= MAX_MAPPINGS && items.none { it.key == current.key }) return false
        val prefs = context.getSharedPreferences(dev.bettertripperpod.integration.PodEnvironment.storageName(PREFS), Context.MODE_PRIVATE)
        // Approval must report persistence failure; KTX edit(commit = true) discards that result.
        @SuppressLint("UseKtx")
        val edit = prefs.edit()
        if (prefs.getString(PROFILE, null) != current.profile) edit.clear()
        return edit.putString(PROFILE, current.profile)
            .putString(current.key.encode(), MapsSymbolMapping(current.key, maneuver).encode()).commit()
    }

    fun mappings(context: Context): List<MapsSymbolMapping> {
        val profile = TargetMapsApproval.profile(context) ?: return emptyList()
        val prefs = context.getSharedPreferences(dev.bettertripperpod.integration.PodEnvironment.storageName(PREFS), Context.MODE_PRIVATE)
        return MapsSymbolMapping.forProfile(profile, prefs.getString(PROFILE, null), prefs.all)
    }

    fun find(context: Context, bitmap: RecordedEmulatorMapsProfile.Bitmap?): MapsSymbolMapping? {
        bitmap ?: return null
        return mappings(context).firstOrNull {
            it.enabled && it.key.width == bitmap.width && it.key.height == bitmap.height && it.key.digest == bitmap.fingerprint
        }
    }

    fun setEnabled(context: Context, key: MapsSymbolKey, enabled: Boolean) {
        val updated = MapsSymbolMapping.enabledUpdate(mappings(context), key, enabled) ?: return
        context.getSharedPreferences(dev.bettertripperpod.integration.PodEnvironment.storageName(PREFS), Context.MODE_PRIVATE).edit {
            putString(key.encode(), updated.encode())
        }
        MapsAttachment.symbolsChanged(context)
    }

    fun remove(context: Context, key: MapsSymbolKey) {
        context.getSharedPreferences(dev.bettertripperpod.integration.PodEnvironment.storageName(PREFS), Context.MODE_PRIVATE).edit { remove(key.encode()) }
        MapsAttachment.symbolsChanged(context)
    }

    fun reset(context: Context) {
        context.getSharedPreferences(dev.bettertripperpod.integration.PodEnvironment.storageName(PREFS), Context.MODE_PRIVATE).edit { clear() }
        MapsAttachment.symbolsChanged(context)
    }
}
