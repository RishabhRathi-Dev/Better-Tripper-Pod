package dev.bettertripperpod.ble

import android.util.Log
import dev.bettertripperpod.core.protocol.PodAppearance
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

internal enum class PodTransportEvent(val label: String) {
    STARTED("Session started"),
    PHASE("Phase changed"),
    BENCH_LINK("Bench setup started with a time limit"),
    BENCH_RECONNECT_REQUESTED("Remembered bench reconnection requested"),
    MODE_HANDOFF("Changed controls on the same Pod link"),
    CONNECTED("Android reported the link connected"),
    DISCONNECTED("Android reported the link disconnected"),
    LINK_ERROR("Android reported a connection error"),
    GATT_SERVICE_FAILED("GATT service check failed"),
    WRITE_SUBMITTED("GATT write submitted"),
    WRITE_FAILED("GATT write failed"),
    UNEXPECTED_WRITE_CALLBACK("Unexpected GATT write callback"),
    WRITE_REJECTED("Android rejected a GATT write"),
    WRITE_TIMEOUT("GATT write callback timed out"),
    WAKE_UNAVAILABLE("Android could not keep active Pod deadlines awake"),
    SCAN_FAILED("Bluetooth scan failed"),
    SCAN_TIMEOUT("Scan window ended without finding the Pod"),
    PHASE_TIMEOUT("Setup phase reached its time limit"),
    BENCH_LIMIT("Bench closed after its planned time limit"),
    BENCH_PAUSED("Bench setup closed when the screen was left"),
    SAMPLE_STARTED("Display sample selected"),
    SAMPLE_ENDED("Sample ended. Display refresh stopped"),
    SAMPLE_PAUSED("Leaving the bench stopped sample refresh"),
    MAPS_DISPLAY_WITHDRAWN("Maps display guidance withdrawn"),
    RETRY("Retry scheduled"),
    MANUAL_RETRY("Requested an immediate remembered-Pod scan"),
    RETRIES_EXHAUSTED("No retry attempts remain"),
    BLUETOOTH_UNAVAILABLE("Bluetooth or Nearby access unavailable"),
    STOPPED("App closed the session"),
    TERMINATED("App closed the session after an error"),
}

internal enum class PodWriteCategory(val label: String) {
    SETUP("setup"),
    KEEPALIVE("keepalive"),
    TEST_DISPLAY("test display"),
    TEST_CLOCK("test clock"),
    CLOCK_TEST_DAY("native clock day test"),
    CLOCK_TEST_NIGHT("native clock night test"),
    CLOCK("clock sync"),
    MAPS_DISPLAY("Maps display"),
    COMPASS_DISPLAY("Compass display"),
}

internal data class PodWriteAge(val category: PodWriteCategory, val millisAgo: Long) {
    fun describe(): String = "${category.label} (${millisAgo.secondsWithMillis()} s ago)"
}

internal data class PodWriteAges(val latest: PodWriteAge?, val display: PodWriteAge?)

/** Tracks only the successful Android callbacks for one GATT link. */
internal class PodWriteHistory {
    private data class Confirmed(val category: PodWriteCategory, val completedAt: Long) {
        fun ageAt(now: Long) = PodWriteAge(category, (now - completedAt).coerceAtLeast(0L))
    }

    private var latest: Confirmed? = null
    private var latestDisplay: Confirmed? = null

    fun confirmed(category: PodWriteCategory, atMillis: Long) {
        val write = Confirmed(category, atMillis)
        latest = write
        if (category == PodWriteCategory.TEST_DISPLAY || category == PodWriteCategory.MAPS_DISPLAY ||
            category == PodWriteCategory.COMPASS_DISPLAY
        ) {
            latestDisplay = write
        }
    }

    fun agesAt(now: Long) = PodWriteAges(latest?.ageAt(now), latestDisplay?.ageAt(now))
}

internal data class PodTransportTimelineEntry(
    val elapsedMillis: Long,
    val mode: PodBenchTransport.Mode,
    val phase: PodBenchTransport.Phase,
    val event: PodTransportEvent,
    val code: Int? = null,
    val durationMillis: Long? = null,
    val lastSubmittedWrite: PodWriteCategory? = null,
    val writeAttempt: PodWriteCategory? = null,
    val confirmedWrites: PodWriteAges? = null,
    val displayAppearance: PodAppearance? = null,
) {
    fun displayLine(): String = buildString {
        append("+${elapsedMillis.secondsWithMillis()} s · ")
        append(if (mode == PodBenchTransport.Mode.BENCH) "Setup and tests" else "Pod navigation")
        append(" · ")
        append(phase.name.lowercase().replace('_', ' '))
        append(" · ")
        append(event.label)
        code?.let { append(" · Android status $it") }
        durationMillis?.let { append(" · ${it / 1_000} s") }
        lastSubmittedWrite?.let { append(" · Last submitted write: ${it.label}") }
        writeAttempt?.let { append(" · Write: ${it.label}") }
        displayAppearance?.let { append(" · Appearance: ${it.name.lowercase()}") }
        confirmedWrites?.let {
            append(" · Last Android-confirmed write: ${it.latest?.describe() ?: "none"}")
            append(" · Last Android-confirmed display: ${it.display?.describe() ?: "none"}")
        }
    }
}

private fun Long.secondsWithMillis(): String = "${this / 1_000}.${(this % 1_000).toString().padStart(3, '0')}"

/** Only typed phase and event metadata can enter this buffer. */
internal class PodTransportTimelineBuffer(private val capacity: Int = 96) {
    private val updates = MutableStateFlow<List<PodTransportTimelineEntry>>(emptyList())
    val entries: StateFlow<List<PodTransportTimelineEntry>> = updates.asStateFlow()

    @Synchronized
    fun append(entry: PodTransportTimelineEntry) {
        updates.value = (updates.value + entry).takeLast(capacity)
    }

    @Synchronized
    fun clear() {
        updates.value = emptyList()
    }
}

internal object PodTransportTimeline {
    private val buffer = PodTransportTimelineBuffer()
    val entries = buffer.entries

    fun record(entry: PodTransportTimelineEntry) {
        buffer.append(entry)
        Log.d("PodConnection", entry.displayLine())
    }

    fun clear() = buffer.clear()
}
