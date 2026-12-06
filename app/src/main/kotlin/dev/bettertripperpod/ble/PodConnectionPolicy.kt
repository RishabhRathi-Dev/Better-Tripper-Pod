package dev.bettertripperpod.ble

import dev.bettertripperpod.core.protocol.PodAppearance
import dev.bettertripperpod.core.protocol.PodCommand

/** Platform failures invalidate a GATT instance, but do not revoke an eligible user session. */
internal class PodConnectionFailures(
    private val mayRecover: () -> Boolean,
    private val recover: (String) -> Unit,
    private val stop: (String) -> Unit,
) {
    enum class Cause { PLATFORM, TIMEOUT, POLICY, PERMISSION }

    fun handle(cause: Cause, message: String) {
        if ((cause == Cause.PLATFORM || cause == Cause.TIMEOUT) && mayRecover()) recover(message)
        else stop(message)
    }
}

internal enum class PodDeadline { NONE, WRITE, PHASE }

/** A delayed owner tick must retain the recovery semantics of the accepted write's first deadline. */
internal fun expiredPodDeadline(now: Long, writeExpiresAt: Long?, phaseExpiresAt: Long): PodDeadline = when {
    writeExpiresAt != null && now >= writeExpiresAt -> PodDeadline.WRITE
    now >= phaseExpiresAt -> PodDeadline.PHASE
    else -> PodDeadline.NONE
}

/** One coalesced request survives link recovery; only a fresh native-clock link may consume it. */
internal class PodClockSync {
    var dueAt: Long? = null
        private set
    var displaySubmittedOnLink = false
        private set

    fun request(now: Long, phoneTimeChanged: Boolean = false) {
        val due = now + if (phoneTimeChanged) 250L else 0L
        dueAt = minOf(dueAt ?: due, due)
    }

    fun newLink() { displaySubmittedOnLink = false }

    fun displaySubmitted() { displaySubmittedOnLink = true }

    fun eligible(rememberedReady: Boolean, displayDesired: Boolean): Boolean =
        dueAt != null && rememberedReady && !displayDesired && !displaySubmittedOnLink

    /** The setup clock also satisfies requests made before its accepted submission. */
    fun clockSubmitted() { dueAt = null }

    fun stop() {
        dueAt = null
        displaySubmittedOnLink = false
    }
}

/** Invalidating this token makes delayed picker callbacks harmless. All calls use the owner thread. */
internal class PodAssociationRequestScope {
    private var generation = 0L
    private var active: Long? = null

    fun begin(beforeRequest: () -> Unit, request: (Long) -> Unit): Boolean {
        if (active != null) return false
        val token = ++generation
        active = token
        beforeRequest()
        if (active == token) request(token)
        return true
    }

    fun isCurrent(token: Long): Boolean = active == token

    fun complete(token: Long, result: () -> Unit): Boolean {
        if (!isCurrent(token)) return false
        active = null
        result()
        return true
    }

    fun cancel() { active = null }
}

internal fun rememberedReferenceAllowed(readyConfirmed: Boolean, rememberedSetup: Boolean, samePeer: Boolean): Boolean =
    readyConfirmed && rememberedSetup && samePeer

/** Only the four original daytime evidence samples may run immediately after first-use confirmation. */
internal fun samplePhaseAllowed(command: PodCommand.Display, rememberedSetup: Boolean): Boolean = rememberedSetup ||
    command is PodCommand.Navigation && command.guidance.maneuver.isBaseline && command.appearance == PodAppearance.DAY &&
        command.following == null

/** Withdrawing a source may synchronously drive queued work, so revoke transport ownership first. */
internal fun endPodSession(closeTransport: () -> Unit, stopCompass: () -> Unit, clearGuidance: () -> Unit) {
    closeTransport()
    stopCompass()
    clearGuidance()
}
