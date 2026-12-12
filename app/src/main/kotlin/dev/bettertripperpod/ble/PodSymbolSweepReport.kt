package dev.bettertripperpod.ble

import android.content.Context
import android.util.AtomicFile
import dev.bettertripperpod.core.protocol.PodCodec
import java.io.File
import java.io.IOException
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import java.util.concurrent.Executors

/** Fixed test labels only; the export contains no peer address, PIN, route or location. */
internal object PodSymbolSweepReport {
    private const val TITLE = "Better Tripper Pod — parked symbol sweep"
    private const val HEADER = "BTP_SYMBOL_SWEEP_REPORT_V1\n"
    private const val RUNNING = "Status: In progress"
    private const val PENDING = "Android write: submitted, awaiting callback"
    internal const val MAX_BYTES = 32_768

    fun text(state: PodSymbolSweep.State, startedAt: String? = null): String = buildString {
        appendLine(TITLE)
        appendLine(when (state.phase) {
            PodSymbolSweep.Phase.RUNNING -> RUNNING
            PodSymbolSweep.Phase.COMPLETED -> "Status: Sequence completed"
            PodSymbolSweep.Phase.STOPPED -> "Status: Stopped — ${state.stopReason?.name?.label() ?: "interrupted"}"
        })
        startedAt?.takeIf { it.length <= 40 && it.none(Char::isISOControl) }?.let { appendLine("Started: $it (phone local time)") }
        appendLine("Appearance: ${state.appearance.name.label()}")
        val counts = state.results.groupingBy { it.sample.slot }.eachCount()
        appendLine("${state.results.size} cases: ${counts[PodSymbolSweep.Slot.CURRENT] ?: 0} main arrows, " +
            "${counts[PodSymbolSweep.Slot.FOLLOWING] ?: 0} following arrows, " +
            "${counts[PodSymbolSweep.Slot.COMPASS] ?: 0} compass sectors.")
        appendLine("Numbered roundabouts are tested in the main slot only; the following slot has no exit number.")
        appendLine("Each case stays for 3 seconds after its first successful Android write callback.")
        appendLine("Android callbacks do not confirm physical rendering. Unflagged cases are not physical passes.")
        appendLine("No hardware approvals are granted by this report.")
        appendLine()
        for (result in state.results) {
            val sample = result.sample
            val frame = PodCodec.encodeDisplayPreview(sample.command)
            val name = sample.maneuver?.name?.label() ?: sample.sector?.name?.label() ?: "unknown"
            val selector = when (sample.slot) {
                PodSymbolSweep.Slot.CURRENT -> "main=${frame[2].hex()}, following=${frame[7].hex()}"
                PodSymbolSweep.Slot.FOLLOWING -> "main=${frame[2].hex()}, following=${frame[7].hex()}"
                PodSymbolSweep.Slot.COMPASS -> "sector=${frame[14].hex()}"
            }
            appendLine("${sample.index + 1}/${state.results.size} · ${sample.slot.name.label()} · $name · $selector")
            append("  ")
            append(when (result.writeOutcome) {
                PodSymbolSweep.WriteOutcome.NOT_ATTEMPTED -> "Android write: not attempted"
                PodSymbolSweep.WriteOutcome.SUBMITTED -> PENDING
                PodSymbolSweep.WriteOutcome.COMPLETED -> "Android write: callback completed"
                PodSymbolSweep.WriteOutcome.FAILED -> if (result.completedAtMillis != null)
                    "Android write: refresh failed after an earlier completed callback" else "Android write: failed"
                PodSymbolSweep.WriteOutcome.INTERRUPTED -> "Android write: interrupted"
            })
            appendLine(if (result.visualOutcome == PodSymbolSweep.VisualOutcome.MISSING_OR_WRONG)
                " · Visual: rider marked missing or wrong" else " · Visual: not reviewed")
        }
    }

    /** A bounded private checkpoint, not a resumable controller or hardware-evidence record. */
    fun checkpoint(state: PodSymbolSweep.State, text: String): String {
        val content = HEADER + state.phase.name + "\n" + text
        require(content.toByteArray(Charsets.UTF_8).size <= MAX_BYTES)
        return content
    }

    fun restore(content: String): String? {
        if (content.toByteArray(Charsets.UTF_8).size > MAX_BYTES || !content.startsWith(HEADER) || '\u0000' in content) return null
        val payload = content.removePrefix(HEADER)
        val phase = payload.substringBefore('\n')
        val body = payload.substringAfter('\n', "")
        if (phase !in PodSymbolSweep.Phase.entries.map { it.name } || !body.startsWith("$TITLE\nStatus: ")) return null
        if (body.lines().size > 160 || body.lineSequence().any { it.length > 320 }) return null
        if (phase != PodSymbolSweep.Phase.RUNNING.name) return body
        if (!body.startsWith("$TITLE\n$RUNNING\n")) return null
        return body.replaceFirst(RUNNING,
            "Status: Interrupted — the app closed before this run finished; remaining cases were not completed")
            .replace(PENDING, "Android write: interrupted before a callback was recorded")
    }

    private fun String.label(): String = lowercase().replace('_', ' ')
    private fun Byte.hex(): String = (toInt() and 0xff).toString(16).padStart(2, '0').uppercase()
}

/** At most one pending checkpoint and one saved run; filesystem work stays off the BLE owner. */
internal class PodSymbolSweepReports(context: Context) {
    private val file = AtomicFile(File(context.applicationContext.noBackupFilesDir,
        dev.bettertripperpod.integration.PodEnvironment.storageName("pod-symbol-sweep-report.txt")))
    private var runIdentity: Pair<Long, Long>? = null
    private var startedAt: String? = null
    private var pending: String? = null
    private var scheduled = false

    fun format(state: PodSymbolSweep.State): String {
        val identity = state.runId to state.startedAtMillis
        if (runIdentity != identity) {
            runIdentity = identity
            startedAt = DateTimeFormatter.ISO_LOCAL_DATE_TIME.format(LocalDateTime.now()).substringBefore('.')
        }
        return PodSymbolSweepReport.text(state, startedAt)
    }

    fun save(state: PodSymbolSweep.State) {
        val content = PodSymbolSweepReport.checkpoint(state, format(state))
        synchronized(this) {
            pending = content
            if (scheduled) return
            scheduled = true
        }
        worker.execute {
            while (true) {
                val next = synchronized(this) {
                    pending?.also { pending = null } ?: run { scheduled = false; null }
                } ?: break
                synchronized(ioLock) { write(next) }
            }
        }
    }

    fun load(): String? = synchronized(ioLock) {
        try {
            file.openRead().use { input ->
                if (input.channel.size() > PodSymbolSweepReport.MAX_BYTES) null
                else PodSymbolSweepReport.restore(input.bufferedReader(Charsets.UTF_8).readText())
            }
        } catch (_: IOException) { null } catch (_: SecurityException) { null }
    }

    private fun write(content: String) {
        val output = try { file.startWrite() } catch (_: IOException) { return } catch (_: SecurityException) { return }
        try {
            output.write(content.toByteArray(Charsets.UTF_8))
            file.finishWrite(output)
        } catch (_: IOException) { file.failWrite(output) } catch (_: SecurityException) { file.failWrite(output) }
    }

    private companion object {
        val worker = Executors.newSingleThreadExecutor()
        val ioLock = Any()
    }
}
