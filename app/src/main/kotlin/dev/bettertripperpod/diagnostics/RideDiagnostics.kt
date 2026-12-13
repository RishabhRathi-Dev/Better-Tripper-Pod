package dev.bettertripperpod.diagnostics

import android.annotation.SuppressLint
import android.content.Context
import android.content.SharedPreferences
import android.util.AtomicFile
import androidx.core.content.edit
import dev.bettertripperpod.ble.PodCompassStatus
import dev.bettertripperpod.ble.PodDisplayPreferences
import dev.bettertripperpod.ble.PodHardwareService
import dev.bettertripperpod.ble.PodTransportTimelineEntry
import dev.bettertripperpod.ble.PodWriteCategory
import dev.bettertripperpod.core.display.PodAppearancePreference
import dev.bettertripperpod.core.display.CompassMode
import dev.bettertripperpod.core.display.BearingQuality
import dev.bettertripperpod.core.maps.MapsTripPhase
import dev.bettertripperpod.core.model.Guidance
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
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlin.coroutines.resume

internal enum class PodOutputStatus {
    ARMED, ARM_REJECTED, WAITING_FOR_CUE, MAPS_APPROVAL_NEEDED, POD_APPROVAL_NEEDED, ELIGIBLE, DISARMED,
}

internal enum class FollowingPreviewStatus {
    AVAILABLE, MISSING_FROM_MAPS, UNREADABLE, NOT_AFTER_CURRENT, UNRECOGNIZED, WAITING_FOR_CURRENT,
}

internal enum class CompassSetupAction {
    START_REQUESTED, STOP_REQUESTED, CALIBRATION_SAVED, CALIBRATION_REUSED, CALIBRATION_RESET, CONFIRMATION_ACCEPTED, CONFIRMATION_DENIED,
}

/** Only fixed drawable tokens and bounded maneuver metadata can enter the local ride log. */
internal data class MapsArrowDiagnostic private constructor(
    val drawable: String, val mirrored: Boolean, val type: Int?, val side: Int?, val subtype: Int?,
    val exit: Int?, val drivingSide: Int?,
) {
    fun describe(): String = buildString {
        append(drawable)
        if (mirrored) append(" mirrored")
        append(" (type=${type ?: "?"}, side=${side ?: "?"}, subtype=${subtype ?: "?"}")
        exit?.let { append(", exit=$it") }
        drivingSide?.let { append(", driving side=$it") }
        append(")")
    }

    companion object {
        private val DRAWABLES = setOf(
            "da_turn_unknown", "ic_depart", "ic_arrive_right", "ic_place", "ic_straight", "ic_turn_right",
            "ic_turn_slight_right", "ic_turn_sharp_right", "ic_merge_slight_right", "ic_merge_right", "ic_merge",
            "ic_u_turn", "da_turn_ferry", "ic_roundabout", "ic_roundabout_exit", "ic_roundabout_left",
            "ic_roundabout_right", "ic_roundabout_sharp_left", "ic_roundabout_sharp_right", "ic_roundabout_slight_left",
            "ic_roundabout_slight_right", "ic_roundabout_straight", "ic_roundabout_u_turn",
        )

        fun from(drawable: String, mirrored: Boolean, type: String, side: String, subtype: String,
            exit: Int?, drivingSide: String?): MapsArrowDiagnostic = MapsArrowDiagnostic(
            drawable.takeIf { it in DRAWABLES } ?: "other artwork", mirrored,
            type.toIntOrNull()?.takeIf { it in 0..31 }, side.toIntOrNull()?.takeIf { it in 0..3 },
            subtype.toIntOrNull()?.takeIf { it in 0..8 }, exit?.takeIf { it in 1..9 },
            drivingSide?.toIntOrNull()?.takeIf { it in 1..2 },
        )
    }
}

/** The two selector bytes, never a raw frame or a route distance. */
internal data class PodArrowDiagnostic(val main: Maneuver, val following: Maneuver?, val mainSelector: Byte, val followingSelector: Byte) {
    fun describe(): String = "main=${main.arrowLabel()} (${mainSelector.hex()}) · " +
        "following=${following?.arrowLabel() ?: "blank"} (${followingSelector.hex()})"

    private fun Byte.hex(): String = (toInt() and 0xff).toString(16).padStart(2, '0').uppercase()
}

private fun Maneuver.arrowLabel(): String = name.lowercase().replace('_', ' ')

internal sealed interface RideDiagnosticEvent {
    data object Marker : RideDiagnosticEvent
    data class Transport(val entry: PodTransportTimelineEntry) : RideDiagnosticEvent
    data class MapsState(val phase: MapsTripPhase, val reason: GuidanceUnavailableReason?) : RideDiagnosticEvent
    /** Fixed categories only: no route identifiers, distance values or exception text. */
    data class EmbeddedMapsFeed private constructor(
        val mode: String, val rerouting: Boolean, val requested: Boolean, val onRoute: Boolean,
        val locationPending: Boolean, val routePresent: Boolean, val completed: Boolean, val arrival: Boolean,
        val distance: String, val extraction: String,
    ) : RideDiagnosticEvent {
        companion object {
            fun from(mode: Int, rerouting: Boolean, requested: Boolean, onRoute: Boolean,
                locationPending: Boolean, routePresent: Boolean, completed: Boolean, arrival: Boolean,
                meters: Double?, error: String?): EmbeddedMapsFeed = EmbeddedMapsFeed(
                when (mode) { 0 -> "unavailable"; 1 -> "off"; 2 -> "navigation"; else -> "unknown" },
                rerouting, requested, onRoute, locationPending, routePresent, completed, arrival,
                when {
                    meters == null -> "missing"
                    !meters.isFinite() -> "nonfinite"
                    meters < 0 -> "negative"
                    meters > Guidance.MAX_DISTANCE_METERS -> "out of range"
                    else -> "valid"
                },
                when (error) {
                    null -> "ok"
                    "missing-guided-state" -> "missing guided state"
                    "capture-error" -> "capture error"
                    "enqueue-rejected" -> "enqueue rejected"
                    "delivery-overflow" -> "delivery overflow"
                    else -> "other error"
                },
            )
        }
    }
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
    data class MapsArrows(
        val main: MapsArrowDiagnostic?, val following: MapsArrowDiagnostic?, val currentCue: Maneuver?,
        val preview: Maneuver?, val previewStatus: FollowingPreviewStatus,
    ) : RideDiagnosticEvent
    data class Compass(val status: PodCompassStatus, val reason: CompassFailure? = null) : RideDiagnosticEvent
    /** Setup evidence only; never stores heading, calibration angles or location. */
    data class CompassSetup(
        val action: CompassSetupAction, val mode: CompassMode, val enabled: Boolean,
        val calibrated: Boolean, val confirmed: Boolean,
    ) : RideDiagnosticEvent
    /** Whole-degree bike attitude requested for ride troubleshooting; no heading or location. */
    data class CompassAttitude(val tiltDegrees: Int, val leanDegrees: Int, val quality: BearingQuality) : RideDiagnosticEvent {
        init { require(tiltDegrees in -90..90 && leanDegrees in -180..180) }
    }
    data class Output(val status: PodOutputStatus, val maneuver: Maneuver? = null) : RideDiagnosticEvent
    data class Appearance(val preference: PodAppearancePreference) : RideDiagnosticEvent
    data class DisplaySubmitted(val category: PodWriteCategory, val appearance: PodAppearance, val arrows: PodArrowDiagnostic) : RideDiagnosticEvent
    data class DisplayCompleted(
        val category: PodWriteCategory, val appearance: PodAppearance, val arrows: PodArrowDiagnostic?,
    ) : RideDiagnosticEvent
    data class NavigationTiming(
        val samples: Int, val maxSourceAgeMillis: Long, val maxQueueWaitMillis: Long, val maxCallbackMillis: Long,
    ) : RideDiagnosticEvent

    fun describe(): String = when (this) {
        Marker -> "Rider marked a test moment"
        is Transport -> entry.displayLine()
        is MapsState -> "Maps · ${phase.label()}" + (reason?.let { " · ${it.label()}" } ?: "")
        is EmbeddedMapsFeed -> "Maps feed · mode=$mode · rerouting=$rerouting · requested=$requested · on route=$onRoute " +
            "· location pending=$locationPending · route present=$routePresent · complete=$completed · arrival=$arrival " +
            "· distance=$distance · extraction=$extraction"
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
        is MapsArrows -> "Maps arrows · main=${main?.describe() ?: "none"} → ${currentCue?.arrowLabel() ?: "unavailable"} · " +
            "following=${following?.describe() ?: "none"} → ${preview?.arrowLabel() ?: previewStatus.label()}"
        is Compass -> "Compass · ${status.label()}" + (reason?.let { " · ${it.label()}" } ?: "")
        is CompassSetup -> "Compass setup · ${action.label()} · mode=${mode.label()} · enabled=$enabled " +
            "· calibrated=$calibrated · confirmed=$confirmed"
        is CompassAttitude -> "Compass attitude · tilt=$tiltDegrees° · lean=$leanDegrees° · ${quality.name.lowercase()}"
        is Output -> "Pod guidance · ${status.label()}" + (maneuver?.let { " · ${it.label()}" } ?: "")
        is Appearance -> "Pod appearance preference · ${preference.label()}"
        is DisplaySubmitted -> "Submitted ${category.label} write · ${appearance.label()} · ${arrows.describe()}"
        is DisplayCompleted -> "Android completed ${category.label} write · ${appearance.label()}" +
            (arrows?.let { " · ${it.describe()}" } ?: "")
        is NavigationTiming -> "Maps delivery timing · samples=${samples.coerceIn(0, 10_000)}" +
            " · max source age=${maxSourceAgeMillis.coerceIn(0, 60_000)} ms" +
            " · max transport wait=${maxQueueWaitMillis.coerceIn(0, 60_000)} ms" +
            " · max Android callback=${maxCallbackMillis.coerceIn(0, 60_000)} ms"
    }

    private fun Enum<*>.label(): String = name.lowercase().replace('_', ' ')
    private fun Int?.countLabel(): String = this?.coerceIn(0, 5)?.toString() ?: "unavailable"

    companion object {
        private val SHA256 = Regex("[a-f0-9]{64}")
    }
}

/** Local report shared by both variants. Disk writes run off BLE and notification callback threads. */
internal object RideDiagnostics {
    private const val FILE_NAME = "pod-ride-diagnostics.log"
    private const val PREFERENCES_NAME = "ride-diagnostics"
    private const val RECORDING_KEY = "recording_enabled"
    // The larger history is batched to avoid rewriting five times as much data
    // at the old cadence. Abrupt process death can lose this pending batch;
    // slow storage or write failures can extend the normal 2.5-second window.
    private const val FLUSH_INTERVAL_MILLIS = 2_500L
    private val timestamp = DateTimeFormatter.ofPattern("uuuu-MM-dd HH:mm:ss")
    private val worker = Executors.newSingleThreadScheduledExecutor()
    private val updates = MutableStateFlow<List<String>>(emptyList())
    val lines = updates.asStateFlow()
    private val recordingUpdates = MutableStateFlow(true)
    val recordingEnabled = recordingUpdates.asStateFlow()

    // These fields are owned by the worker.
    private var target: AtomicFile? = null
    private var preferences: SharedPreferences? = null
    private var buffer: RideDiagnosticBuffer? = null
    private var flushScheduled = false
    private var dirty = false

    fun start(context: Context) {
        val app = context.applicationContext
        worker.execute { open(app) }
    }

    suspend fun snapshot(context: Context): List<String> = suspendCancellableCoroutine { continuation ->
        val app = context.applicationContext
        worker.execute {
            open(app)
            continuation.resume(updates.value)
        }
    }

    fun mark(context: Context) {
        record(context, RideDiagnosticEvent.Marker)
        val maps = MapsAttachment.state.value
        record(context, RideDiagnosticEvent.MapsState(maps.phase, maps.unavailableReason))
        record(context, RideDiagnosticEvent.Appearance(PodDisplayPreferences(context).appearance))
        PodHardwareService.recordCompassStatus(context)
    }

    @SuppressLint("ApplySharedPref") // The worker persists this choice before processing later events.
    fun setRecording(context: Context, enabled: Boolean) {
        val app = context.applicationContext
        worker.execute {
            open(app)
            val current = checkNotNull(buffer)
            current.setRecording(enabled)
            recordingUpdates.value = enabled
            // Persist off the UI/BLE threads. History and the setting are separate.
            checkNotNull(preferences).edit(commit = true) { putBoolean(RECORDING_KEY, enabled) }
            if (!enabled) flush()
        }
    }

    fun record(context: Context, event: RideDiagnosticEvent) {
        val app = context.applicationContext
        val row = "${timestamp.format(LocalDateTime.now())} · ${event.describe()}".take(RideDiagnosticReport.MAX_LINE_LENGTH)
        worker.execute {
            open(app)
            val current = checkNotNull(buffer)
            if (!current.record(row)) return@execute
            updates.value = current.rows
            dirty = true
            if (!flushScheduled) {
                flushScheduled = true
                worker.schedule({
                    flushScheduled = false
                    flush()
                }, FLUSH_INTERVAL_MILLIS, TimeUnit.MILLISECONDS)
            }
        }
    }

    fun clear(context: Context) {
        val app = context.applicationContext
        worker.execute {
            open(app)
            checkNotNull(buffer).clear()
            updates.value = checkNotNull(buffer).rows
            dirty = true
            flush()
        }
    }

    private fun open(app: Context) {
        val file = File(app.noBackupFilesDir, dev.bettertripperpod.integration.PodEnvironment.storageName(FILE_NAME))
        if (target?.baseFile == file) return
        val store = AtomicFile(file)
        target = store
        val settings = app.getSharedPreferences(
            dev.bettertripperpod.integration.PodEnvironment.storageName(PREFERENCES_NAME), Context.MODE_PRIVATE,
        )
        preferences = settings
        val rows = try {
            store.openRead().use { input ->
                if (input.channel.size() > RideDiagnosticReport.MAX_FILE_BYTES) emptyList()
                else RideDiagnosticReport.retain(input.bufferedReader().readLines())
            }
        } catch (_: IOException) {
            emptyList()
        }
        buffer = RideDiagnosticBuffer(rows, settings.getBoolean(RECORDING_KEY, true)).also {
            updates.value = it.rows
            recordingUpdates.value = it.recordingEnabled
        }
        dirty = false
    }

    private fun flush() {
        if (!dirty) return
        val store = target ?: return
        val output = try {
            store.startWrite()
        } catch (_: IOException) {
            return
        }
        try {
            output.write(updates.value.joinToString("\n").toByteArray(Charsets.UTF_8))
            store.finishWrite(output)
            dirty = false
        } catch (_: IOException) {
            store.failWrite(output)
        }
    }
}
