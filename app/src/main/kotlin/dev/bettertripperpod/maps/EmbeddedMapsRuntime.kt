package dev.bettertripperpod.maps

import android.app.Application
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.AtomicFile
import dev.bettertripperpod.core.model.Maneuver
import java.io.File
import java.io.IOException
import java.util.Properties

internal data class EmbeddedSymbolMapping(val symbolKey: String, val maneuver: Maneuver, val enabled: Boolean = true)

/** Android owner for the pure reducer. The host calls it only through the private loaded façade. */
internal object EmbeddedMapsRuntime {
    private val main = Handler(Looper.getMainLooper())
    private val queue = ArrayDeque<Pair<String, Long>>()
    private val queueLock = Any()
    private var drainPosted = false
    private var overflow = false
    private val mappingsByKey = linkedMapOf<String, EmbeddedSymbolMapping>()
    val source = EmbeddedMapsSource(approved = { step -> mappingsByKey[step.symbolKey]?.takeIf { it.enabled }?.maneuver })
    @Volatile var installed = false
        private set
    var diagnosticsContext: Application? = null
        private set
    private var profile = ""
    private var mappingFile: AtomicFile? = null

    fun install(app: Application) {
        if (installed) return
        val info = app.packageManager.getPackageInfo(app.packageName, 0)
        if (info.longVersionCode != 1067529190L || info.versionName != EmbeddedMapsSource.PROFILE ||
            app.packageName !in setOf("app.bettertripper.android.apps.maps", "app.morphe.android.apps.maps")
        ) return
        diagnosticsContext = app
        profile = "${app.packageName}|${info.longVersionCode}|${info.lastUpdateTime}|${Build.FINGERPRINT}"
        mappingFile = AtomicFile(File(app.noBackupFilesDir, "embedded-pod-symbols.properties"))
        loadMappings()
        installed = true
        MapsAttachment.embeddedChanged()
    }

    /** At most one drain task and 64 bounded publications; overflow cannot conceal a route end. */
    fun onSnapshot(json: String, receivedNanos: Long) {
        if (!installed) return
        synchronized(queueLock) {
            if (json.length > 16_384 || queue.size >= 64) { queue.clear(); overflow = true }
            else queue.addLast(json to receivedNanos)
            if (!drainPosted) { drainPosted = true; main.post(::drain) }
        }
    }

    private fun drain() {
        val batch: List<Pair<String, Long>>
        val lost: Boolean
        synchronized(queueLock) {
            lost = overflow; overflow = false
            batch = queue.toList(); queue.clear(); drainPosted = false
        }
        if (lost) {
            source.unavailable(SystemClock.elapsedRealtime())
            MapsProbe.embeddedPublication("DELIVERY_OVERFLOW")
        }
        for ((json, received) in batch) {
            val now = SystemClock.elapsedRealtime()
            val input = EmbeddedMapsSnapshotParser.parse(json)
            val reason = if (input == null) {
                source.malformed(now); "MALFORMED"
            } else source.accept(input, received / 1_000_000, now, received)
            MapsProbe.embeddedPublication(reason)
        }
        MapsAttachment.embeddedChanged()
    }

    fun mappings(): List<EmbeddedSymbolMapping> = mappingsByKey.values.sortedBy { it.symbolKey }
    fun review(): EmbeddedTurnReview? = source.review(SystemClock.elapsedRealtime())
    fun confirm(review: EmbeddedTurnReview, maneuver: Maneuver): Boolean {
        if (!source.matchesReview(review, SystemClock.elapsedRealtime()) || !review.step.permitsMapping(maneuver)) return false
        val changed = mappingsByKey.toMutableMap()
        if (review.step.symbolKey !in changed && changed.size >= 64) return false
        changed[review.step.symbolKey] = EmbeddedSymbolMapping(review.step.symbolKey, maneuver)
        return saveMappings(changed)
    }
    fun setEnabled(key: String, enabled: Boolean): Boolean {
        val current = mappingsByKey[key] ?: return false
        return saveMappings(mappingsByKey.toMutableMap().apply { put(key, current.copy(enabled = enabled)) })
    }
    fun remove(key: String): Boolean = key in mappingsByKey && saveMappings(mappingsByKey.toMutableMap().apply { remove(key) })
    fun reset(): Boolean = saveMappings(emptyMap())

    private fun saveMappings(values: Map<String, EmbeddedSymbolMapping>): Boolean {
        val file = mappingFile ?: return false
        val properties = Properties().apply {
            setProperty("profile", profile)
            values.forEach { (key, value) -> setProperty("symbol.$key", "${value.maneuver.name}:${value.enabled}") }
        }
        val output = try { file.startWrite() } catch (_: IOException) { return false }
        try {
            properties.store(output, null)
            file.finishWrite(output)
        } catch (_: IOException) { file.failWrite(output); return false }
        mappingsByKey.clear(); mappingsByKey.putAll(values)
        source.approvalChanged(SystemClock.elapsedRealtime())
        MapsAttachment.embeddedChanged()
        return true
    }

    private fun loadMappings() {
        val file = mappingFile ?: return
        if (file.baseFile.length() > 65_536) return
        val properties = Properties()
        try { file.openRead().use(properties::load) } catch (_: IOException) { return } catch (_: IllegalArgumentException) { return }
        if (properties.getProperty("profile") != profile) return
        properties.stringPropertyNames().filter { it.startsWith("symbol.") }.take(64).forEach { name ->
            val key = name.removePrefix("symbol.")
            val value = properties.getProperty(name).split(':')
            if (key.length in 1..512 && value.size == 2 && value[1] in setOf("true", "false")) {
                val maneuver = runCatching { Maneuver.valueOf(value[0]) }.getOrNull()
                if (maneuver != null) mappingsByKey[key] = EmbeddedSymbolMapping(key, maneuver, value[1] == "true")
            }
        }
    }

    fun summary(): String {
        val state = source.state
        return "In-process Maps source: ${if (source.sourceAvailable) "available" else "waiting"}\n" +
            "Trip: ${state.phase}\nGuidance: ${state.unavailableReason ?: state.guidance?.maneuver ?: "none"}\n" +
            "Following: ${source.following?.maneuver ?: "unavailable"}\n" +
            "Maps idle: ${source.idleCompassAllowed}\n" +
            "Observation sequence: ${source.latest?.sequence ?: 0}"
    }
}
