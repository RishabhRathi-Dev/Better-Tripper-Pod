package dev.bettertripperpod.ble

import dev.bettertripperpod.core.display.AutomaticPodAppearance
import dev.bettertripperpod.core.model.Guidance
import dev.bettertripperpod.core.model.Maneuver
import dev.bettertripperpod.core.protocol.CompassSector
import dev.bettertripperpod.core.protocol.ExpandedManeuver
import dev.bettertripperpod.core.protocol.PodAppearance
import dev.bettertripperpod.core.protocol.PodCodec
import dev.bettertripperpod.core.protocol.PodCommand
import dev.bettertripperpod.core.protocol.PodLaneCue
import dev.bettertripperpod.core.protocol.PodProfile
import dev.bettertripperpod.core.protocol.PodWriteGuard

/** One serialized write scope for a single bench connection. */
internal class PodBenchWriteScope<Operation : Any>(private val profile: PodProfile) {
    data class Pending<Operation>(val operation: Operation, val expiresAt: Long)

    enum class Submission { ACCEPTED, BLOCKED, INVALID_FRAME, DISPLAY_WITHDRAWN, PLATFORM_REJECTED }

    sealed interface Completion<out Operation> {
        data class Succeeded<Operation>(val operation: Operation) : Completion<Operation>

        enum class Failure : Completion<Nothing> { STOPPED, WRONG_TARGET, NO_PENDING, TIMED_OUT, FAILED }
    }

    var pending: Pending<Operation>? = null
        private set

    var lastCompletedAt = 0L
        private set

    val keepaliveAt: Long get() = lastCompletedAt + KEEPALIVE_INTERVAL_MS

    private var nextWriteAt = 0L
    private var stopped = false

    fun discovered(now: Long) {
        nextWriteAt = now + WRITE_GAP_MS
    }

    fun permittedAt(dueAt: Long): Long = maxOf(dueAt, nextWriteAt)

    fun submit(
        operation: Operation,
        command: PodCommand,
        frame: ByteArray,
        now: Long,
        dueAt: Long,
        stillEligible: () -> Boolean = { true },
        dispatch: (ByteArray) -> Boolean,
    ): Submission = submitChecked(operation, frame, now, dueAt, { PodWriteGuard.allows(command, frame, profile) }, stillEligible, dispatch)

    fun submitReferenceScreen(
        operation: Operation,
        command: PodCommand.Display,
        frame: ByteArray,
        now: Long,
        dueAt: Long,
        stillEligible: () -> Boolean,
        dispatch: (ByteArray) -> Boolean,
    ): Submission = submitChecked(operation, frame, now, dueAt, { PodBenchReferenceScreens.allows(command, frame) }, stillEligible, dispatch)

    /** A separate explicit experiment path keeps normal clock writes byte-for-byte unchanged. */
    fun submitClockAppearanceTest(
        operation: Operation,
        command: PodCommand.Clock,
        appearance: PodAppearance,
        frame: ByteArray,
        now: Long,
        dueAt: Long,
        stillEligible: () -> Boolean,
        dispatch: (ByteArray) -> Boolean,
    ): Submission = submitChecked(operation, frame, now, dueAt,
        { PodBenchClockAppearance.allows(command, appearance, frame) }, stillEligible, dispatch)

    private fun submitChecked(
        operation: Operation,
        frame: ByteArray,
        now: Long,
        dueAt: Long,
        frameAllowed: () -> Boolean,
        stillEligible: () -> Boolean,
        dispatch: (ByteArray) -> Boolean,
    ): Submission {
        if (stopped || pending != null || now < permittedAt(dueAt)) {
            stop()
            return Submission.BLOCKED
        }
        if (!frameAllowed()) {
            stop()
            return Submission.INVALID_FRAME
        }
        if (!stillEligible()) return Submission.DISPLAY_WITHDRAWN
        pending = Pending(operation, now + WRITE_TIMEOUT_MS)
        nextWriteAt = now + WRITE_GAP_MS
        var accepted = false
        try {
            accepted = dispatch(frame)
        } finally {
            if (!accepted) stop()
        }
        return if (accepted) Submission.ACCEPTED else Submission.PLATFORM_REJECTED
    }

    fun expireIfDue(now: Long): Boolean {
        val current = pending ?: return false
        if (now < current.expiresAt) return false
        stop()
        return true
    }

    fun complete(now: Long, matchesTarget: Boolean, succeeded: Boolean): Completion<Operation> {
        if (stopped) return Completion.Failure.STOPPED
        if (!matchesTarget) return failCompletion(Completion.Failure.WRONG_TARGET)
        val current = pending ?: return failCompletion(Completion.Failure.NO_PENDING)
        if (now >= current.expiresAt) return failCompletion(Completion.Failure.TIMED_OUT)
        if (!succeeded) return failCompletion(Completion.Failure.FAILED)

        pending = null
        lastCompletedAt = now
        nextWriteAt = now + WRITE_GAP_MS
        return Completion.Succeeded(current.operation)
    }

    fun stop() {
        stopped = true
        pending = null
    }

    private fun failCompletion(failure: Completion.Failure): Completion.Failure = failure.also { stop() }

    private companion object {
        const val WRITE_GAP_MS = 200L
        const val WRITE_TIMEOUT_MS = 2_500L
        const val KEEPALIVE_INTERVAL_MS = 2_000L
    }
}

/** Active displays have their own refresh deadline, independent of keepalive completions. */
internal class PodDisplayRefresh {
    var dueAt = 0L
        private set

    fun reset() {
        dueAt = 0L
    }

    fun submitted(now: Long) = submitted(now, 2_000L)

    fun submitted(now: Long, intervalMillis: Long) {
        dueAt = now + intervalMillis.coerceIn(200L, 2_000L)
    }
}

/** Changed eligible Compass frames are prompt; equal fixes retain the watchdog refresh cadence. */
internal class PodCompassRefresh(private val refresh: PodDisplayRefresh) {
    private var selected: PodCommand.Compass? = null

    fun select(command: PodCommand.Compass?, navigationActive: Boolean = false): PodCommand.Compass? {
        val eligible = command.takeUnless { navigationActive }
        if (eligible != null && eligible != selected) refresh.reset()
        selected = eligible
        return eligible
    }
}

/** A parked sample remains selectable only for the current visible request. */
internal class PodBenchDisplay {
    var command: PodCommand.Display? = null
        private set
    var expiresAt: Long? = null
        private set
    val refresh = PodDisplayRefresh()
    private var submitted: PodCommand.Display? = null
    var confirmable: Maneuver? = null
        private set
    var followingConfirmable: PodBenchFollowingConfirmation? = null
        private set
    private var recorded = false
    var automaticAppearance = false
        private set
    var referenceScreen = false
        private set

    fun select(command: PodCommand.Display?, expiresAt: Long? = null) =
        select(command, expiresAt, automaticAppearance = false, referenceScreen = false)

    fun select(command: PodCommand.Display?, expiresAt: Long?, automaticAppearance: Boolean, referenceScreen: Boolean) {
        this.command = command
        this.expiresAt = expiresAt
        this.automaticAppearance = automaticAppearance
        this.referenceScreen = referenceScreen
        submitted = null
        confirmable = null
        followingConfirmable = null
        recorded = false
        refresh.reset()
    }

    fun isCurrent(command: PodCommand.Display, now: Long): Boolean =
        this.command == command && (expiresAt?.let { now < it } ?: true)

    fun commandAt(appearance: PodAppearance): PodCommand.Display? = command?.let {
        if (automaticAppearance) AutomaticPodAppearance.withAppearance(it, appearance) else it
    }

    fun isCurrent(command: PodCommand.Display, now: Long, appearance: PodAppearance): Boolean =
        commandAt(appearance) == command && (expiresAt?.let { now < it } ?: true)

    fun expireIfDue(now: Long): Boolean {
        val deadline = expiresAt ?: return false
        if (now < deadline) return false
        select(null)
        return true
    }

    fun submitted(command: PodCommand.Display) {
        submitted = command
    }

    fun completed() {
        val completed = submitted
        submitted = null
        val matchesSelection = completed != null && command != null &&
            (if (automaticAppearance) AutomaticPodAppearance.withAppearance(completed, checkNotNull(command).appearance) else completed) == command
        if (!recorded && !referenceScreen && expiresAt == null && matchesSelection) {
            val navigation = completed as? PodCommand.Navigation ?: return
            val following = navigation.following
            if (following == null) {
                confirmable = navigation.guidance.maneuver
            } else if (navigation == PodBenchFollowingSamples.command(following,
                    if (automaticAppearance) navigation.appearance else PodAppearance.DAY) && followingConfirmable == null) {
                followingConfirmable = PodBenchFollowingConfirmation(following)
            }
        }
    }

    fun recordConfirmedSample() {
        confirmable = null
        followingConfirmable = null
        recorded = true
    }

    fun recordConfirmedFollowingSample(review: PodBenchFollowingConfirmation): Boolean {
        if (followingConfirmable !== review) return false
        recordConfirmedSample()
        return true
    }
}

/** Identity, rather than structural equality, binds a rider review to this completed sample. */
internal class PodBenchFollowingConfirmation(val maneuver: Maneuver)

internal object PodBenchFollowingSamples {
    fun command(maneuver: Maneuver): PodCommand.Navigation = command(maneuver, PodAppearance.DAY)

    fun command(maneuver: Maneuver, appearance: PodAppearance): PodCommand.Navigation =
        PodCommand.Navigation(Guidance(Maneuver.STRAIGHT, 75), appearance, following = maneuver)
}

internal data class PodBenchSymbol(val label: String, val category: String, val command: PodCommand.Display)

/** Named templates with fixed distance and layout; normal library selection applies the clock theme. */
internal object PodBenchSymbols {
    val entries: List<PodBenchSymbol> = buildList {
        for (arrow in ExpandedManeuver.Arrow.entries) {
            add(PodBenchSymbol(arrow.name.symbolLabel(), "Maneuvers", PodCommand.ExpandedNavigation(arrow, 167, PodAppearance.DAY)))
        }
        for (icon in ExpandedManeuver.CatalogIcon.entries) {
            val label = when (icon) {
                ExpandedManeuver.CatalogIcon.REFERENCE_1E -> "Reference maneuver (1E)"
                ExpandedManeuver.CatalogIcon.REFERENCE_1F -> "Reference maneuver (1F)"
                else -> icon.name.symbolLabel()
            }
            add(PodBenchSymbol(label, "Maneuvers", PodCommand.ExpandedNavigation(icon, 167, PodAppearance.DAY)))
        }
        for (direction in ExpandedManeuver.RoundaboutDirection.entries) {
            val name = direction.name.symbolLabel()
            add(PodBenchSymbol("$name roundabout", "Roundabouts", PodCommand.ExpandedNavigation(direction, 167, PodAppearance.DAY)))
            for (exit in 1..9) {
                val maneuver = ExpandedManeuver.NumberedRoundabout(direction, exit)
                add(PodBenchSymbol("$name roundabout, exit $exit", "Roundabouts", PodCommand.ExpandedNavigation(maneuver, 167, PodAppearance.DAY)))
            }
        }
        for (cue in PodLaneCue.entries) {
            add(PodBenchSymbol("${cue.name.symbolLabel()} lane emphasis", "Lane cues", PodCommand.LanePreview(cue, PodAppearance.DAY)))
        }
        for (sector in CompassSector.entries) {
            add(PodBenchSymbol("Compass ${sector.name.lowercase()}", "Compass", PodCommand.Compass(sector, PodAppearance.DAY)))
        }
    }

    private fun String.symbolLabel() = lowercase().replace("u_turn", "U-turn")
        .replace('_', ' ').replaceFirstChar { it.uppercaseChar() }
}

/** Fixed reference frames for the visible bench. Live navigation uses the separate profile guard. */
internal object PodBenchReferenceScreens {
    val SOUTHEAST_NIGHT = PodCommand.Compass(CompassSector.SOUTHEAST, PodAppearance.NIGHT)
    val LEFT_167_NIGHT = PodCommand.Navigation(Guidance(Maneuver.LEFT, 167), PodAppearance.NIGHT)

    private val frames = PodBenchSymbols.entries.flatMap { symbol ->
        PodAppearance.entries.map { AutomaticPodAppearance.withAppearance(symbol.command, it) }
    }.associateWith(PodCodec::encodeDisplayPreview) + mapOf(
        SOUTHEAST_NIGHT to "10114100000001ff000000ffffff70000000ced1".hexToByteArray(),
        LEFT_167_NIGHT to "10111400a70101ffffff41ffffff00000000a49e".hexToByteArray(),
    )

    fun supports(command: PodCommand.Display): Boolean = frames.containsKey(command)

    fun allows(command: PodCommand.Display, frame: ByteArray): Boolean =
        frames[command]?.contentEquals(frame) == true && PodCodec.hasValidChecksum(frame)
}

/** One manual clock write can be consumed before any display frame on this link. */
internal class PodBenchReferenceClock {
    private enum class State { AVAILABLE, REQUESTED, UNAVAILABLE }

    private var state = State.AVAILABLE
    val available: Boolean get() = state == State.AVAILABLE
    val requested: Boolean get() = state == State.REQUESTED

    fun request(): Boolean {
        if (!available) return false
        state = State.REQUESTED
        return true
    }

    fun cancelRequest() {
        if (requested) state = State.AVAILABLE
    }

    fun consume() {
        state = State.UNAVAILABLE
    }
}

/** Mirrors one authorized trip across fresh, individually verified GATT connections. */
internal class PodMirrorWriteState(
    val generation: Long,
    val peer: String,
    val allowScanRetry: Boolean = true,
    private val mayMirrorFollowing: (String, Maneuver) -> Boolean = { _, _ -> false },
    private val mayMirror: (String, Maneuver) -> Boolean,
) {
    private data class Display(
        val command: PodCommand.Navigation,
        val validUntil: Long,
        val followingValidUntil: Long?,
        val stillCurrent: () -> Boolean,
        val frame: ByteArray,
        val queuedAt: Long,
        val projection: PodDistanceProjection?,
        val motion: PodDistanceMotion?,
    )

    private var display: Display? = null
    private var retries = 0
    var timingRevision = 0L
        private set

    val displayDeadline: Long? get() = display?.validUntil
    val followingDeadline: Long? get() = display?.followingValidUntil

    fun replace(
        generation: Long,
        guidance: Guidance?,
        validUntil: Long?,
        now: Long,
        appearance: PodAppearance = PodAppearance.DAY,
        following: Maneuver? = null,
        followingValidUntil: Long? = null,
        stillCurrent: () -> Boolean = { true },
    ): Boolean = replace(generation, guidance, validUntil, now, appearance, following, followingValidUntil, stillCurrent, null)

    fun replace(
        generation: Long,
        guidance: Guidance?,
        validUntil: Long?,
        now: Long,
        appearance: PodAppearance = PodAppearance.DAY,
        following: Maneuver? = null,
        followingValidUntil: Long? = null,
        stillCurrent: () -> Boolean = { true },
        motion: PodDistanceMotion?,
    ): Boolean {
        if (generation != this.generation) return false
        val previous = display
        display = if (guidance != null && validUntil != null && validUntil > now &&
            validUntil - now <= MAX_GUIDANCE_AGE_MS && approved(guidance) && sourceCurrent(stillCurrent)
        ) {
            val next = following?.takeIf {
                followingValidUntil != null && followingValidUntil > now && followingValidUntil <= validUntil &&
                    followingValidUntil - now <= MAX_GUIDANCE_AGE_MS && approvedFollowing(it)
            }
            val command = PodCommand.Navigation(guidance, appearance, next)
            // Keep the newest raw cue and its expiry even when distance quantization produces
            // the same Pod screen. Only a wire-visible change needs an early watchdog refresh.
            val frame = if (previous != null && previous.command == command) previous.frame
                else PodCodec.encode(command, PodProfile.PARKED_DISPLAY)
            val queuedAt = previous?.takeIf { it.frame.contentEquals(frame) }?.queuedAt ?: now
            val proposed = PodDistanceProjection.create(guidance.distanceMeters, validUntil - MAX_GUIDANCE_AGE_MS, motion, now)
            // A repeated heartbeat from the exact same route/step, distance and speed fix
            // is not a new measurement. Keep its first interpolation anchor. An actually
            // new native distance/fix, changed identity or invalid motion always replaces it.
            val projection = previous?.projection?.takeIf {
                motion?.anchorIdentity != null && previous.motion == motion && previous.command.guidance == guidance &&
                    (previous.validUntil == validUntil || proposed != null)
            } ?: proposed
            Display(command, validUntil, followingValidUntil.takeIf { next != null }, stillCurrent, frame, queuedAt,
                projection, motion)
        } else null
        val current = display
        val rawChanged = previous?.frame?.contentEquals(current?.frame) != true
        if (rawChanged) timingRevision++
        return when {
            previous == null -> current != null
            current == null -> true
            else -> rawChanged || (previous.projection != null || current.projection != null) &&
                (projected(previous, now) != projected(current, now) ||
                    previous.projection?.refreshIntervalAt(now) != current.projection?.refreshIntervalAt(now))
        }
    }

    fun navigationAt(now: Long): Guidance? = commandAt(now)?.guidance

    fun refreshIntervalAt(now: Long): Long = display?.projection?.refreshIntervalAt(now) ?: 2_000L

    /** Recheck authorization and both slots at dispatch without rejecting a millisecond of interpolation. */
    fun permitsPrepared(command: PodCommand.Navigation, preparedAt: Long, now: Long, appearance: PodAppearance): Boolean {
        if (now < preparedAt || now - preparedAt > 200L) return false
        val prepared = commandAt(preparedAt, appearance) ?: return false
        val current = commandAt(now, appearance) ?: return false
        return prepared == command && current.copy(guidance = current.guidance.copy(distanceMeters = command.guidance.distanceMeters)) == command
    }

    /** Production guidance deadlines retain the original observation plus the fixed 30-second age. */
    fun timingAt(now: Long): PodNavigationTiming.Input? {
        val current = display ?: return null
        val observedAt = current.validUntil - MAX_GUIDANCE_AGE_MS
        if (observedAt !in 0..now || current.queuedAt !in 0..now || now >= current.validUntil) return null
        return PodNavigationTiming.Input(now - observedAt, now - current.queuedAt)
    }

    /** Rechecks both slots at dispatch. Withdrawing the small arrow preserves an eligible main arrow. */
    fun commandAt(now: Long, appearance: PodAppearance? = null): PodCommand.Navigation? {
        val current = display ?: return null
        if (now >= current.validUntil || !approved(current.command.guidance) || !sourceCurrent(current.stillCurrent)) {
            display = null
            return null
        }
        val following = current.command.following?.takeIf {
            current.followingValidUntil?.let { deadline -> now < deadline } == true && approvedFollowing(it)
        }
        val command = current.command.copy(following = following)
        if (command != current.command) {
            // Revoked or expired evidence never silently returns without another source update.
            display = current.copy(command = command, followingValidUntil = null,
                frame = PodCodec.encode(command, PodProfile.PARKED_DISPLAY), queuedAt = now)
            timingRevision++
        }
        val output = command.copy(guidance = command.guidance.copy(distanceMeters =
            current.projection?.distanceAt(now) ?: command.guidance.distanceMeters))
        return if (appearance == null) output else output.copy(appearance = appearance)
    }

    private fun projected(display: Display, now: Long): Int =
        display.projection?.distanceAt(now) ?: display.command.guidance.distanceMeters

    fun nextRetryDelay(): Long? {
        if (!allowScanRetry) return null
        return RETRY_DELAYS_MS.getOrNull(retries)?.also { retries++ }
    }

    private fun approved(guidance: Guidance): Boolean = runCatching { mayMirror(peer, guidance.maneuver) }.getOrDefault(false)
    private fun approvedFollowing(maneuver: Maneuver): Boolean = runCatching { mayMirrorFollowing(peer, maneuver) }.getOrDefault(false)
    private fun sourceCurrent(check: () -> Boolean): Boolean = runCatching(check).getOrDefault(false)

    private companion object {
        const val MAX_GUIDANCE_AGE_MS = 30_000L
        val RETRY_DELAYS_MS = listOf(1_000L, 3_000L, 8_000L)
    }
}
