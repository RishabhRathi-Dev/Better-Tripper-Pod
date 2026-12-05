package dev.bettertripperpod.core.session

import dev.bettertripperpod.core.protocol.PodCommand
import java.time.LocalTime

enum class PodLinkPhase { IDLE, UNAVAILABLE, STOPPED, SCANNING, CONNECTING, SETTING_UP, READY, RETRY_WAIT, FAILED }

enum class PodLinkFault { SCAN_TIMEOUT, CONNECT_TIMEOUT, LINK_LOST, UNSUPPORTED_PROFILE, WRITE_REJECTED, WRITE_TIMEOUT, WRITE_FAILED }

data class PodLinkState(
    val phase: PodLinkPhase,
    val attempt: Int,
    val nextElapsedAtMillis: Long?,
    val clockSyncPending: Boolean,
    val foregroundAutoConnect: Boolean,
    val presenceAutoConnect: Boolean,
    val rememberedPod: Boolean,
    val fault: PodLinkFault?,
)

/** These commands and callbacks belong to one serialized owner. The preview implements the sole transport. */
internal interface PodSessionTransport {
    fun scan(generation: Long, expectedPeer: String)
    fun connect(generation: Long, peer: String)
    fun close(generation: Long)
    fun write(generation: Long, writeId: Long, command: PodCommand): Boolean
}

internal class PodSessionController(
    private val transport: PodSessionTransport,
    private val localTime: () -> LocalTime,
) {
    private data class RememberedPod(val peer: String, val associationId: Int?)
    private data class Display(val command: PodCommand.Display, val validUntil: Long)
    private data class PendingWrite(val id: Long, val command: PodCommand, val deadline: Long)

    private enum class Trigger { MANUAL, FOREGROUND, PRESENCE }

    private var now = 0L
    private var phase = PodLinkPhase.IDLE
    private var phaseDeadline: Long? = null
    private var fault: PodLinkFault? = null
    private var remembered: RememberedPod? = null
    private var available = true
    private var automaticDisarmed = false
    private var foregroundAutoConnect = false
    private var presenceAutoConnect = false
    private var isPresent = false
    private var trigger: Trigger? = null
    private var activeGeneration: Long? = null
    private var nextGeneration = 0L
    private var nextWriteId = 0L
    private var retriesUsed = 0
    private var attempt = 0
    private var setupStep = 0
    private var pending: PendingWrite? = null
    private var clockSyncAt: Long? = null
    private var display: Display? = null
    private var sentDisplay: PodCommand.Display? = null
    private var displayRefreshAt = 0L
    private var keepAliveAt = 0L
    private var nextWriteAt = 0L
    private var readySince: Long? = null

    val state: PodLinkState
        get() = PodLinkState(
            phase, attempt, deadline(), clockSyncAt != null, foregroundAutoConnect, presenceAutoConnect,
            remembered != null, fault,
        )

    val currentDisplay: PodCommand.Display?
        get() = sentDisplay?.takeIf { phase == PodLinkPhase.READY && display?.validUntil?.let { it > now } == true }

    fun remember(peer: String, associationId: Int?) {
        require(peer.isNotBlank() && peer.length <= 128)
        require(associationId == null || associationId > 0)
        val selected = RememberedPod(peer, associationId)
        if (remembered == selected) return
        reset(if (available) PodLinkPhase.IDLE else PodLinkPhase.UNAVAILABLE)
        remembered = selected
        isPresent = false
    }

    fun setAvailable(value: Boolean, nowMillis: Long) {
        setTime(nowMillis)
        if (available == value) return
        available = value
        if (value) {
            phase = PodLinkPhase.IDLE
        } else {
            automaticDisarmed = true
            isPresent = false
            reset(PodLinkPhase.UNAVAILABLE)
        }
    }

    fun setForegroundAutoConnect(enabled: Boolean, nowMillis: Long) {
        setTime(nowMillis)
        if (foregroundAutoConnect == enabled) return
        foregroundAutoConnect = enabled
        if (enabled) automaticDisarmed = false
        if (!enabled && trigger == Trigger.FOREGROUND) reset(PodLinkPhase.STOPPED)
    }

    fun setPresenceAutoConnect(enabled: Boolean, nowMillis: Long) {
        setTime(nowMillis)
        if (presenceAutoConnect == enabled) return
        presenceAutoConnect = enabled
        isPresent = false
        if (enabled) automaticDisarmed = false
        if (!enabled && trigger == Trigger.PRESENCE) reset(PodLinkPhase.STOPPED)
    }

    fun start(nowMillis: Long) {
        setTime(nowMillis)
        if (trigger == Trigger.PRESENCE && phase == PodLinkPhase.READY) {
            trigger = Trigger.MANUAL
            return
        }
        if (!canStart()) return
        automaticDisarmed = false
        begin(Trigger.MANUAL)
    }

    fun openApp(nowMillis: Long) {
        setTime(nowMillis)
        if (foregroundAutoConnect && !automaticDisarmed && phase != PodLinkPhase.FAILED && canStart()) {
            begin(Trigger.FOREGROUND)
        }
    }

    fun presenceChanged(associationId: Int, peer: String, present: Boolean, nowMillis: Long) {
        if (!presenceAutoConnect || automaticDisarmed || remembered != RememberedPod(peer, associationId)) return
        setTime(nowMillis)
        if (isPresent == present) return
        isPresent = present
        if (present && canStart()) begin(Trigger.PRESENCE)
    }

    fun stop() {
        automaticDisarmed = true
        reset(if (available) PodLinkPhase.STOPPED else PodLinkPhase.UNAVAILABLE)
    }

    fun forget() {
        stop()
        remembered = null
        isPresent = false
        foregroundAutoConnect = false
        presenceAutoConnect = false
    }

    fun advertised(generation: Long, peer: String, nowMillis: Long) {
        if (generation != activeGeneration || phase != PodLinkPhase.SCANNING || peer != remembered?.peer) return
        setTime(nowMillis)
        if (phaseExpired()) return fail(PodLinkFault.SCAN_TIMEOUT)
        connect(generation, peer)
    }

    fun discovered(generation: Long, peer: String, matchesProfile: Boolean, nowMillis: Long) {
        if (generation != activeGeneration || phase != PodLinkPhase.CONNECTING || peer != remembered?.peer) return
        setTime(nowMillis)
        if (phaseExpired()) return fail(PodLinkFault.CONNECT_TIMEOUT)
        if (!matchesProfile) return fail(PodLinkFault.UNSUPPORTED_PROFILE, recoverable = false)
        phase = PodLinkPhase.SETTING_UP
        phaseDeadline = null
        setupStep = 0
        nextWriteAt = after(WRITE_GAP_MS)
    }

    fun disconnected(generation: Long, nowMillis: Long) {
        if (generation != activeGeneration) return
        setTime(nowMillis)
        fail(PodLinkFault.LINK_LOST)
    }

    fun display(command: PodCommand.Display?, validUntilMillis: Long?, nowMillis: Long) {
        setTime(nowMillis)
        if (trigger == null || trigger == Trigger.PRESENCE) return
        display = if (command != null && validUntilMillis != null && validUntilMillis > now) {
            Display(command, validUntilMillis)
        } else {
            null
        }
        if (display == null) sentDisplay = null
        tick(now)
    }

    fun requestClockSync(nowMillis: Long) = requestClock(nowMillis, delayMillis = 0)

    fun phoneClockChanged(nowMillis: Long) = requestClock(nowMillis, delayMillis = CLOCK_EVENT_COALESCE_MS)

    fun completed(generation: Long, writeId: Long, succeeded: Boolean, nowMillis: Long) {
        val write = pending ?: return
        if (generation != activeGeneration || writeId != write.id) return
        setTime(nowMillis)
        if (now >= write.deadline) return fail(PodLinkFault.WRITE_TIMEOUT)
        if (!succeeded) return fail(PodLinkFault.WRITE_FAILED)
        pending = null
        nextWriteAt = after(WRITE_GAP_MS)
        if (phase == PodLinkPhase.SETTING_UP) {
            setupStep++
            if (setupStep == SETUP_STEPS) phaseDeadline = after(SETTLE_MS)
        } else if (write.command is PodCommand.Display && display?.command == write.command) {
            sentDisplay = write.command
        }
    }

    fun tick(nowMillis: Long) {
        setTime(nowMillis)
        if (display?.validUntil?.let { it <= now } == true) {
            display = null
            sentDisplay = null
        }
        if (phaseExpired()) {
            when (phase) {
                PodLinkPhase.SCANNING -> return fail(PodLinkFault.SCAN_TIMEOUT)
                PodLinkPhase.CONNECTING -> return fail(PodLinkFault.CONNECT_TIMEOUT)
                PodLinkPhase.RETRY_WAIT -> return beginAttempt()
                PodLinkPhase.SETTING_UP -> {
                    phase = PodLinkPhase.READY
                    phaseDeadline = null
                    readySince = now
                    fault = null
                }
                else -> Unit
            }
        }
        val awaitingWrite = pending
        if (awaitingWrite != null) {
            if (now >= awaitingWrite.deadline) fail(PodLinkFault.WRITE_TIMEOUT)
            return
        }
        if (now < nextWriteAt) return
        when (phase) {
            PodLinkPhase.SETTING_UP -> setupCommand()?.let(::send)
            PodLinkPhase.READY -> readyCommand()?.let(::send)
            else -> Unit
        }
    }

    private fun canStart(): Boolean = available && remembered != null && trigger == null

    private fun begin(cause: Trigger) {
        trigger = cause
        retriesUsed = 0
        fault = null
        beginAttempt()
    }

    private fun beginAttempt() {
        val selected = checkNotNull(remembered)
        val generation = ++nextGeneration
        activeGeneration = generation
        attempt = retriesUsed + 1
        if (trigger == Trigger.PRESENCE) {
            connect(generation, selected.peer)
        } else {
            phase = PodLinkPhase.SCANNING
            phaseDeadline = after(SCAN_TIMEOUT_MS)
            transport.scan(generation, selected.peer)
        }
    }

    private fun connect(generation: Long, peer: String) {
        phase = PodLinkPhase.CONNECTING
        phaseDeadline = after(CONNECT_TIMEOUT_MS)
        transport.connect(generation, peer)
    }

    private fun fail(reason: PodLinkFault, recoverable: Boolean = true) {
        if (readySince?.let { now - it >= STABLE_LINK_MS } == true) retriesUsed = 0
        closeLink()
        if (recoverable && trigger != Trigger.PRESENCE && retriesUsed < RETRY_DELAYS_MS.size) {
            phase = PodLinkPhase.RETRY_WAIT
            phaseDeadline = after(RETRY_DELAYS_MS[retriesUsed++])
        } else {
            reset(PodLinkPhase.FAILED)
        }
        fault = reason
    }

    private fun reset(nextPhase: PodLinkPhase) {
        closeLink()
        phase = nextPhase
        phaseDeadline = null
        trigger = null
        display = null
        clockSyncAt = null
        fault = null
    }

    private fun closeLink() {
        val generation = activeGeneration
        activeGeneration = null
        pending = null
        sentDisplay = null
        readySince = null
        if (generation != null) transport.close(generation)
    }

    private fun requestClock(nowMillis: Long, delayMillis: Long) {
        setTime(nowMillis)
        if (trigger == null) return
        val sendAt = after(delayMillis)
        clockSyncAt = minOf(clockSyncAt ?: sendAt, sendAt)
        tick(now)
    }

    private fun setupCommand(): PodCommand? = when (setupStep) {
        0 -> PodCommand.Resume
        1 -> clockCommand()
        2, 3 -> PodCommand.KeepAlive
        else -> null
    }

    private fun readyCommand(): PodCommand? {
        val desired = display?.command
        return when {
            desired != null && (sentDisplay != desired || now >= displayRefreshAt) -> desired
            desired == null && clockSyncAt?.let { it <= now } == true -> clockCommand()
            now >= keepAliveAt -> PodCommand.KeepAlive
            else -> null
        }
    }

    private fun clockCommand(): PodCommand.Clock {
        clockSyncAt = null
        return localTime().let { PodCommand.Clock(it.hour, it.minute) }
    }

    private fun send(command: PodCommand) {
        val generation = checkNotNull(activeGeneration)
        val writeId = ++nextWriteId
        val write = PendingWrite(writeId, command, after(WRITE_TIMEOUT_MS))
        pending = write
        keepAliveAt = after(REFRESH_MS)
        if (command is PodCommand.Display) displayRefreshAt = after(REFRESH_MS)
        if (!transport.write(generation, writeId, command)) fail(PodLinkFault.WRITE_REJECTED)
    }

    private fun deadline(): Long? {
        val linkDeadline = pending?.deadline ?: when (phase) {
            PodLinkPhase.SETTING_UP -> phaseDeadline ?: nextWriteAt
            PodLinkPhase.READY -> {
                val desired = display?.command
                val displayDue = desired?.let { if (sentDisplay == it) displayRefreshAt else now }
                val clockDue = clockSyncAt.takeIf { desired == null }
                maxOf(nextWriteAt, minOf(keepAliveAt, displayDue ?: Long.MAX_VALUE, clockDue ?: Long.MAX_VALUE))
            }
            else -> phaseDeadline
        }
        return listOfNotNull(display?.validUntil, linkDeadline).minOrNull()
    }

    private fun phaseExpired(): Boolean = phaseDeadline?.let { now >= it } == true

    private fun setTime(nowMillis: Long) {
        require(nowMillis >= now) { "Use a monotonic elapsed clock" }
        now = nowMillis
    }

    private fun after(delayMillis: Long): Long = now.coerceAtMost(Long.MAX_VALUE - delayMillis) + delayMillis

    private companion object {
        const val SCAN_TIMEOUT_MS = 15_000L
        const val CONNECT_TIMEOUT_MS = 10_000L
        const val STABLE_LINK_MS = 15_000L
        const val WRITE_GAP_MS = 200L
        const val WRITE_TIMEOUT_MS = 2_500L
        const val REFRESH_MS = 2_000L
        const val SETTLE_MS = 300L
        const val SETUP_STEPS = 4
        const val CLOCK_EVENT_COALESCE_MS = 250L
        val RETRY_DELAYS_MS = listOf(1_000L, 3_000L, 8_000L)
    }
}
