package dev.bettertripperpod.diagnostics

import android.content.Context
import android.util.AtomicFile
import dev.bettertripperpod.ble.PodCompassStatus
import dev.bettertripperpod.ble.PodDisplayPreferences
import dev.bettertripperpod.ble.PodHardwareService
import dev.bettertripperpod.ble.PodTransportTimelineEntry
import dev.bettertripperpod.ble.PodWriteCategory
import dev.bettertripperpod.core.display.PodAppearancePreference
import dev.bettertripperpod.core.maps.MapsTripPhase
import dev.bettertripperpod.core.model.GuidanceUnavailableReason
import dev.bettertripperpod.core.model.Maneuver
import dev.bettertripperpod.core.protocol.PodAppearance
import dev.bettertripperpod.maps.MapsAttachment
import dev.bettertripperpod.route.CompassFailure
import java.io.File
import java.io.IOException
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow

internal enum class PodOutputStatus {
    ARMED, ARM_REJECTED, WAITING_FOR_CUE, MAPS_APPROVAL_NEEDED, POD_APPROVAL_NEEDED, ELIGIBLE, DISARMED,
}

internal sealed interface RideDiagnosticEvent {
    data object Marker : RideDiagnosticEvent
    data class Transport(val entry: PodTransportTimelineEntry) : RideDiagnosticEvent
    data class MapsState(val phase: MapsTripPhase, val reason: GuidanceUnavailableReason?) : RideDiagnosticEvent
    data class MapsSnapshot(
        val access: Boolean, val listener: Boolean, val mapsCards: Int?, val navigationCards: Int?, val overLimit: Boolean,
    ) : RideDiagnosticEvent
    data class MapsCue(
        val fresh: Boolean,
        val reason: GuidanceUnavailableReason?,
        val verifiedFixture: Boolean,
        val bitmapWidth: Int?,
        val bitmapHeight: Int?,
        val bitmapDigest: String?,
    ) : RideDiagnosticEvent
    data class Compass(val status: PodCompassStatus, val reason: CompassFailure? = null) : RideDiagnosticEvent
    data class Output(val status: PodOutputStatus, val maneuver: Maneuver? = null) : RideDiagnosticEvent
    data class Appearance(val preference: PodAppearancePreference) : RideDiagnosticEvent
    data class DisplayCompleted(
        val category: PodWriteCategory, val appearance: PodAppearance, val maneuver: Maneuver?,
    ) : RideDiagnosticEvent

    fun describe(): String = when (this) {
        Marker -> "Rider marked a test moment"
        is Transport -> entry.displayLine()
        is MapsState -> "Maps · ${phase.label()}" + (reason?.let { " · ${it.label()}" } ?: "")
        is MapsSnapshot -> "Maps snapshot · access=$access · listener=$listener · cards=${mapsCards.countLabel()} " +
            "· navigation=${navigationCards.countLabel()} · over limit=$overLimit"
        is MapsCue -> buildString {
            append("Maps cue · ${if (fresh) "fresh" else "old or unknown age"} · ${reason?.label() ?: "recognized"}")
            if (verifiedFixture) append(" · verified phone fixture")
            if (bitmapWidth != null && bitmapWidth in 1..512 && bitmapHeight != null &&
                bitmapHeight in 1..512 && bitmapDigest?.matches(SHA256) == true
            ) {
                append(" · ${bitmapWidth}×${bitmapHeight} · SHA-256 $bitmapDigest")
            }
        }
        is Compass -> "Compass · ${status.label()}" + (reason?.let { " · ${it.label()}" } ?: "")
        is Output -> "Pod guidance · ${status.label()}" + (maneuver?.let { " · ${it.label()}" } ?: "")
        is Appearance -> "Pod appearance preference · ${preference.label()}"
        is DisplayCompleted -> "Android completed ${category.label} write · ${appearance.label()}" +
            (maneuver?.let { " · ${it.label()}" } ?: "")
    }

    private fun Enum<*>.label(): String = name.lowercase().replace('_', ' ')
    private fun Int?.countLabel(): String = this?.coerceIn(0, 5)?.toString() ?: "unavailable"

    companion object {
        private val SHA256 = Regex("[a-f0-9]{64}")
    }
}

/** Local report shared by both variants. Disk writes run off BLE and notification callback threads. */
internal object RideDiagnostics {
    private const val MAX_LINES = 400
    private const val MAX_LINE_LENGTH = 320
    private const val MAX_FILE_BYTES = MAX_LINES * MAX_LINE_LENGTH * 4L
    private const val FILE_NAME = "pod-ride-diagnostics.log"
    private val timestamp = DateTimeFormatter.ofPattern("uuuu-MM-dd HH:mm:ss")
    private val worker = Executors.newSingleThreadScheduledExecutor()
    private val updates = MutableStateFlow<List<String>>(emptyList())
    val lines = updates.asStateFlow()

    // These fields are owned by the worker.
    private var target: AtomicFile? = null
    private var flushScheduled = false

    fun start(context: Context) {
        val app = context.applicationContext
        worker.execute { open(app) }
    }

    fun mark(context: Context) {
        record(context, RideDiagnosticEvent.Marker)
        val maps = MapsAttachment.state.value
        record(context, RideDiagnosticEvent.MapsState(maps.phase, maps.unavailableReason))
        record(context, RideDiagnosticEvent.Appearance(PodDisplayPreferences(context).appearance))
        PodHardwareService.recordCompassStatus(context)
    }

    fun record(context: Context, event: RideDiagnosticEvent) {
        val app = context.applicationContext
        val row = "${timestamp.format(LocalDateTime.now())} · ${event.describe()}".take(MAX_LINE_LENGTH)
        worker.execute {
            open(app)
            updates.value = (updates.value + row).takeLast(MAX_LINES)
            if (!flushScheduled) {
                flushScheduled = true
                worker.schedule({
                    flushScheduled = false
                    flush()
                }, 500, TimeUnit.MILLISECONDS)
            }
        }
    }

    fun clear(context: Context) {
        val app = context.applicationContext
        worker.execute {
            open(app)
            updates.value = emptyList()
            flush()
        }
    }

    private fun open(app: Context) {
        val file = File(app.noBackupFilesDir, dev.bettertripperpod.integration.PodEnvironment.storageName(FILE_NAME))
        if (target?.baseFile == file) return
        val store = AtomicFile(file)
        target = store
        updates.value = try {
            store.openRead().use { input ->
                if (input.channel.size() > MAX_FILE_BYTES) emptyList()
                else input.bufferedReader().readLines().takeLast(MAX_LINES).filter { it.length <= MAX_LINE_LENGTH }
            }
        } catch (_: IOException) {
            emptyList()
        }
    }

    private fun flush() {
        val store = target ?: return
        val output = try {
            store.startWrite()
        } catch (_: IOException) {
            return
        }
        try {
            output.write(updates.value.joinToString("\n").toByteArray(Charsets.UTF_8))
            store.finishWrite(output)
        } catch (_: IOException) {
            store.failWrite(output)
        }
    }
}
