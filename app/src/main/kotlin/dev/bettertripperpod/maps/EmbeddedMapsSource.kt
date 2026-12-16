package dev.bettertripperpod.maps

import dev.bettertripperpod.ble.PodDistanceMotion

import dev.bettertripperpod.core.maps.MapsTripCandidate
import dev.bettertripperpod.core.maps.MapsTripPhase
import dev.bettertripperpod.core.maps.MapsTripSession
import dev.bettertripperpod.core.maps.MapsTripState
import dev.bettertripperpod.core.model.Guidance
import dev.bettertripperpod.core.model.GuidanceReading
import dev.bettertripperpod.core.model.GuidanceUnavailableReason
import dev.bettertripperpod.core.model.Maneuver
import dev.bettertripperpod.diagnostics.FollowingPreviewStatus
import dev.bettertripperpod.diagnostics.MapsArrowDiagnostic
import dev.bettertripperpod.diagnostics.RideDiagnosticEvent
import kotlin.math.roundToInt

/** The symbol identity includes semantic discriminators; route text and location are never retained. */
internal data class EmbeddedMapsStep(
    val index: Int,
    val drawable: String,
    val mirrored: Boolean,
    val type: String,
    val side: String,
    val subtype: String,
    val roundaboutExit: Int? = null,
    val drivingSide: String? = null,
) {
    val symbolKey: String get() = listOf(drawable, mirrored, type, side, subtype, roundaboutExit ?: "", drivingSide ?: "").joinToString("|")
    val suggestedManeuver: Maneuver? get() = EmbeddedMapsSymbolRecognizer.recognize(this)

    fun permitsMapping(maneuver: Maneuver): Boolean {
        if (drawable == "da_turn_unknown") return false
        if (maneuver.name.substringAfter("ROUNDABOUT_", "").toIntOrNull() == null) return true
        return EmbeddedMapsSymbolRecognizer.roundaboutManeuver(this) == maneuver
    }
}

internal data class EmbeddedMapsPublication(
    val profile: String,
    val sourceSession: String,
    val sequence: Long,
    val observedAtMillis: Long,
    val mode: Int,
    val routeGeneration: Long? = null,
    val routeId: Long? = null,
    val metersToCurrent: Double? = null,
    val current: EmbeddedMapsStep? = null,
    val following: EmbeddedMapsStep? = null,
    val rerouting: Boolean = false,
    val newRouteRequested: Boolean = false,
    val destinationReached: Boolean = false,
    val completed: Boolean = false,
    val onRoute: Boolean = false,
    val locationPending: Boolean = false,
    val error: String? = null,
    val observedAtNanos: Long = observedAtMillis * 1_000_000,
    val followingUnreadable: Boolean = false,
    val nativeGuidanceVisible: Boolean? = null,
    val motion: PodDistanceMotion? = null,
)

internal data class EmbeddedFollowing(val maneuver: Maneuver, val step: EmbeddedMapsStep, val observedAtMillis: Long)

internal data class EmbeddedMotion(val value: PodDistanceMotion, val cueObservedAtMillis: Long)

internal data class EmbeddedTurnReview(
    val sourceSession: String,
    val sequence: Long,
    val observedAtMillis: Long,
    val profile: String,
    val step: EmbeddedMapsStep,
    val distanceMeters: Int,
    val attachmentGeneration: Long?,
    val revision: Long,
) {
    val suggestedManeuver: Maneuver? get() = step.suggestedManeuver
}

internal data class EmbeddedContinuationReview(
    val generation: Long,
    val sourceSession: String,
    val sequence: Long,
    val observedAtMillis: Long,
    val guidance: Guidance,
    val symbolKey: String,
    val revision: Long,
)

/** Serialized, monotonic reducer. Source availability never grants attachment or hardware output. */
internal class EmbeddedMapsSource(
    private val approved: (EmbeddedMapsStep) -> Maneuver? = { null },
    private val maxAgeMillis: Long = 30_000,
) {
    private val session = MapsTripSession(maxGuidanceAgeMillis = maxAgeMillis)
    private val retiredSessions = mutableSetOf<String>()
    private var currentSession: String? = null
    private var sequence = 0L
    private var observed = -1L
    private var observedNanos = -1L
    private var withdrawalBarrier = -1L
    private var captureOrder = 0L
    private var trackedSource: String? = null
    private var attachmentAdmittedAtMillis: Long? = null
    private var watchAfter: Long? = null
    private var pausedAtMillis = -1L
    private var lastNow = -1L
    private var blocked = false
    private var latestUsable = false
    private var reviewRevision = 0L
    private var continuationRevision = 0L
    var latest: EmbeddedMapsPublication? = null
        private set

    // Confirming a review preserves its original deadline across heartbeats.
    // Only pair a preview or motion sample with the same observation.
    private fun matchesCurrentCue(input: EmbeddedMapsPublication): Boolean =
        latestUsable && state.guidance != null && state.deadlineMillis == input.observedAtMillis + maxAgeMillis

    fun distanceMotion(): EmbeddedMotion? {
        val input = latest ?: return null
        if (!matchesCurrentCue(input) || state.generation == null ||
            !validNavigation(input) || !input.onRoute || input.rerouting || input.newRouteRequested ||
            input.error != null || input.locationPending) return null
        val step = input.current ?: return null
        val anchorIdentity = listOf(input.sourceSession, input.routeId, input.routeGeneration,
            step.index, step.symbolKey).joinToString(":")
        return input.motion?.let { EmbeddedMotion(it.copy(anchorIdentity = anchorIdentity), input.observedAtMillis) }
    }
    var sourceAvailable = false
        private set
    var idleCompassAllowed = false
        private set
    var following: EmbeddedFollowing? = null
        private set
    val state: MapsTripState get() = session.state
    val watchingNextTrip: Boolean get() = watchAfter != null

    fun accept(input: EmbeddedMapsPublication, receivedAtMillis: Long, nowMillis: Long,
        receivedAtNanos: Long = receivedAtMillis * 1_000_000): String {
        advanceTime(nowMillis)
        if (blocked) return "BLOCKED"
        if (input.profile != PROFILE || input.sourceSession.length !in 1..80 ||
            !input.sourceSession.all { it.isLetterOrDigit() || it == '-' || it == '_' } ||
            input.sequence < 1 || input.observedAtMillis < 0 || receivedAtMillis !in 0..nowMillis ||
            input.observedAtNanos < 0 || input.observedAtNanos / 1_000_000 != input.observedAtMillis ||
            receivedAtNanos < 0 || receivedAtNanos / 1_000_000 != receivedAtMillis
        ) { unavailable(nowMillis); return "MALFORMED" }
        if (input.sourceSession in retiredSessions) return "RETIRED_SESSION"
        if (input.sourceSession == currentSession && input.sequence <= sequence) {
            return if (input.sequence == sequence) "DUPLICATE" else "REORDERED"
        }
        if (input.sourceSession != currentSession) {
            if (input.observedAtNanos <= observedNanos) return "OLD_SESSION"
            if (retiredSessions.size >= 15) { blocked = true; unavailable(nowMillis); return "SESSION_LIMIT" }
            currentSession?.let {
                retiredSessions += it
                endAttachment()
                watchAfter = null
            }
            currentSession = input.sourceSession
            sequence = 0
        }
        sequence = input.sequence
        if (input.observedAtNanos > receivedAtNanos) {
            withdraw(nowMillis, GuidanceUnavailableReason.STALE)
            return "FUTURE"
        }
        if (input.observedAtNanos < observedNanos) {
            withdraw(nowMillis, GuidanceUnavailableReason.STALE)
            return "TIME_REORDERED"
        }
        if (latest?.let { sameReviewMeaning(it, input) } != true) invalidateReviews()
        else if (latest?.metersToCurrent != input.metersToCurrent) continuationRevision++
        observed = input.observedAtMillis
        observedNanos = input.observedAtNanos
        latest = input
        sourceAvailable = true
        // Millisecond owner events cannot distinguish publications earlier within
        // that same tick. Conservatively wait for a strictly later observation.
        latestUsable = fresh(observed, nowMillis) && observed > withdrawalBarrier
        idleCompassAllowed = latestUsable && knownIdle(input)
        // A failed capture can hide a whole trip. Never carry a one-shot watch
        // across that gap or consume it on a mode-2 error envelope.
        if (!latestUsable || input.error != null) watchAfter = null
        if (input.error == "delivery-overflow") {
            endAttachment()
            withdraw(nowMillis, GuidanceUnavailableReason.SOURCE_LOST)
            return "OVERFLOW"
        }
        // An ordered terminal event retires authorization even when its cue is
        // too old or predates a withdrawal barrier. Freshness can prohibit idle
        // Compass, but cannot turn a delivered end into a recoverable pause.
        if (input.mode == 1 || input.destinationReached || input.completed) {
            if (state.phase == MapsTripPhase.PAUSED_AT_STOP) {
                // The rider explicitly marked an intermediate stop. Keep only that
                // paused attachment; a new leg still requires a fresh confirmation.
                idleCompassAllowed = false; following = null
                return "PAUSED_AT_STOP"
            }
            endAttachment()
            following = null
            return if (input.mode == 1) "OFF" else "COMPLETED"
        }
        if (!latestUsable) {
            update(GuidanceReading.Unavailable(GuidanceUnavailableReason.STALE), receivedAtMillis, nowMillis)
            following = null
            return "STALE"
        }
        idleCompassAllowed = false
        val watch = watchAfter
        if (watch != null && input.mode == 2 && input.observedAtMillis > watch) {
            watchAfter = null
            attach(nowMillis)
        } else {
            update(reading(input), receivedAtMillis, nowMillis)
        }
        refreshFollowing(nowMillis)
        return if (state.guidance != null) "GUIDING" else "OBSERVED"
    }

    fun attach(nowMillis: Long): Long? {
        advanceTime(nowMillis)
        watchAfter = null
        if (state.generation != null) return null
        val input = latest
        val candidates = when {
            !sourceAvailable || blocked -> null
            input == null || input.mode != 2 || input.completed || input.destinationReached -> emptyList()
            else -> listOf(MapsTripCandidate(sourceKey(input),
                if (latestUsable) reading(input) else GuidanceReading.Unavailable(GuidanceUnavailableReason.STALE),
                input.observedAtMillis))
        }
        val generation = session.attach(candidates, nowMillis)
        trackedSource = if (generation != null) candidates?.single()?.sourceKey else null
        attachmentAdmittedAtMillis = nowMillis.takeIf { generation != null }
        refreshFollowing(nowMillis)
        return generation
    }

    fun stop() {
        invalidateReviews(); watchAfter = null; session.stop(); trackedSource = null; following = null
        attachmentAdmittedAtMillis = null
        // A paused intermediate stop suppresses Compass while retaining the trip.
        // Explicit Stop releases that suppression only for previously accepted idle state.
        // It neither refreshes an observation nor revives uncertain/stale state.
        idleCompassAllowed = sourceAvailable && !blocked && latestUsable &&
            latest?.let(::knownIdle) == true
    }

    fun watchNextTrip(nowMillis: Long): Boolean {
        advanceTime(nowMillis)
        if (!sourceAvailable || !idleCompassAllowed || state.generation != null || blocked) return false
        watchAfter = nowMillis
        return true
    }

    fun cancelNextTripWatch() { watchAfter = null }

    fun unavailable(nowMillis: Long) {
        invalidateReviews()
        sourceAvailable = false; idleCompassAllowed = false; latestUsable = false; watchAfter = null
        withdrawalBarrier = maxOf(withdrawalBarrier, nowMillis)
        endAttachment()
    }

    fun malformed(nowMillis: Long) = withdraw(nowMillis, GuidanceUnavailableReason.UNSUPPORTED_LAYOUT)

    fun advanceTime(nowMillis: Long) {
        if (nowMillis < 0 || nowMillis < lastNow) { unavailable(maxOf(lastNow, 0)); blocked = true; return }
        lastNow = nowMillis
        session.advanceTime(nowMillis)
        if (latest?.let { !knownIdle(it) && !fresh(it.observedAtMillis, nowMillis) } == true) {
            latestUsable = false; following = null
        }
        if (state.generation == null || state.guidance == null) following = null
    }

    fun review(nowMillis: Long): EmbeddedTurnReview? {
        advanceTime(nowMillis)
        val input = latest?.takeIf { latestUsable && validNavigation(it) && fresh(it.observedAtMillis, nowMillis) } ?: return null
        val step = input.current?.takeIf { it.drawable != "da_turn_unknown" } ?: return null
        val distance = distance(input) ?: return null
        return EmbeddedTurnReview(input.sourceSession, input.sequence, input.observedAtMillis, input.profile,
            step, distance, state.generation, reviewRevision)
    }

    fun matchesReview(offered: EmbeddedTurnReview, nowMillis: Long): Boolean {
        val current = review(nowMillis) ?: return false
        // The review authorizes this symbol's meaning, not a particular heartbeat
        // or changing distance. Its original freshness bound is never renewed.
        return offered.revision == current.revision && offered.sourceSession == current.sourceSession &&
            offered.profile == current.profile && offered.step == current.step &&
            offered.attachmentGeneration == current.attachmentGeneration && fresh(offered.observedAtMillis, nowMillis)
    }

    fun approvalChanged(nowMillis: Long) {
        invalidateReviews()
        advanceTime(nowMillis)
        val input = latest ?: return
        if (latestUsable && fresh(input.observedAtMillis, nowMillis)) update(reading(input), nowMillis, nowMillis)
        refreshFollowing(nowMillis)
    }

    fun pauseAtStop(nowMillis: Long): Boolean {
        advanceTime(nowMillis)
        val generation = state.generation ?: return false
        val key = trackedSource ?: return false
        if (state.phase !in setOf(MapsTripPhase.GUIDING, MapsTripPhase.WAITING_FOR_FRESH_GUIDANCE)) return false
        session.pauseAtVerifiedStop(generation, ++captureOrder, key, nowMillis)
        if (state.phase != MapsTripPhase.PAUSED_AT_STOP) return false
        pausedAtMillis = nowMillis
        invalidateReviews()
        following = null
        return true
    }

    fun continuationReview(nowMillis: Long): EmbeddedContinuationReview? {
        advanceTime(nowMillis)
        val generation = state.generation ?: return null
        if (state.phase !in setOf(MapsTripPhase.PAUSED_AT_STOP, MapsTripPhase.RECOVERING)) return null
        val input = latest?.takeIf { latestUsable && fresh(it.observedAtMillis, nowMillis) } ?: return null
        // A queued cue can arrive after Pause even if it was captured before it.
        if (state.phase == MapsTripPhase.PAUSED_AT_STOP && input.observedAtMillis <= pausedAtMillis) return null
        val guidance = (reading(input) as? GuidanceReading.Available)?.guidance ?: return null
        return EmbeddedContinuationReview(generation, input.sourceSession, input.sequence, input.observedAtMillis,
            guidance, checkNotNull(input.current).symbolKey, continuationRevision)
    }

    fun confirmContinuation(offered: EmbeddedContinuationReview, nowMillis: Long): Boolean {
        val current = continuationReview(nowMillis) ?: return false
        if (offered.revision != current.revision || offered.generation != current.generation ||
            offered.sourceSession != current.sourceSession || offered.guidance != current.guidance ||
            offered.symbolKey != current.symbolKey || !fresh(offered.observedAtMillis, nowMillis)) return false
        val input = checkNotNull(latest)
        session.update(offered.generation, ++captureOrder, sourceKey(input), GuidanceReading.Available(offered.guidance),
            nowMillis, nowMillis, sameTripVerified = true, observedAtMillis = offered.observedAtMillis)
        trackedSource = sourceKey(input)
        refreshFollowing(nowMillis)
        return state.guidance == offered.guidance
    }

    fun allows(maneuver: Maneuver, nowMillis: Long): Boolean {
        advanceTime(nowMillis)
        val input = latest?.takeIf { latestUsable && fresh(it.observedAtMillis, nowMillis) } ?: return false
        val current = (reading(input) as? GuidanceReading.Available)?.guidance ?: return false
        return current.maneuver == maneuver && state.guidance == current &&
            state.deadlineMillis?.let { nowMillis < it } == true
    }

    fun allowsFollowing(maneuver: Maneuver, nowMillis: Long): Boolean {
        advanceTime(nowMillis)
        val next = following ?: return false
        val input = latest ?: return false
        val current = state.guidance?.maneuver ?: return false
        return allows(current, nowMillis) && latestUsable && validNavigation(input) &&
            next.maneuver == maneuver && next.step == input.following &&
            next.observedAtMillis == input.observedAtMillis && fresh(next.observedAtMillis, nowMillis) &&
            approved(next.step) == maneuver && next.step.permitsMapping(maneuver)
    }

    private fun withdraw(nowMillis: Long, reason: GuidanceUnavailableReason) {
        invalidateReviews()
        watchAfter = null
        withdrawalBarrier = maxOf(withdrawalBarrier, nowMillis)
        latestUsable = false; idleCompassAllowed = false; following = null
        update(GuidanceReading.Unavailable(reason), nowMillis, nowMillis, nowMillis)
    }

    private fun update(reading: GuidanceReading, received: Long, now: Long, at: Long = latest?.observedAtMillis ?: now) {
        val generation = state.generation ?: return
        val key = trackedSource ?: return
        if (state.phase == MapsTripPhase.PAUSED_AT_STOP) return
        val active = latest?.let {
            latestUsable && fresh(it.observedAtMillis, now) && it.observedAtMillis == at &&
                it.mode == 2 && it.error == null && !it.completed && !it.destinationReached
        } == true
        // The native inbox may receive a newer observation while an already queued
        // Attach action is waiting on the main thread. Its original receipt can
        // therefore precede attachment even though accept() has established source
        // order and freshness. Admit it at the attachment boundary, retaining the
        // original observation for cue expiry and never extending it to drain time.
        val admittedReceipt = maxOf(received, attachmentAdmittedAtMillis ?: received)
        session.update(generation, ++captureOrder, key, reading, admittedReceipt, now, observedAtMillis = at,
            sourceActive = active)
    }

    private fun endAttachment() {
        state.generation?.let { generation -> trackedSource?.let { session.end(generation, ++captureOrder, it) } }
        trackedSource = null; attachmentAdmittedAtMillis = null; following = null
    }

    private fun invalidateReviews() { reviewRevision++; continuationRevision++ }

    /** Keep dialogs open across identical heartbeats, but never across a change and revert. */
    private fun sameReviewMeaning(a: EmbeddedMapsPublication, b: EmbeddedMapsPublication): Boolean =
        a.sourceSession == b.sourceSession && a.mode == b.mode && a.routeGeneration == b.routeGeneration &&
            a.routeId == b.routeId && a.current == b.current && a.rerouting == b.rerouting &&
            a.newRouteRequested == b.newRouteRequested && a.destinationReached == b.destinationReached &&
            a.completed == b.completed && a.onRoute == b.onRoute && a.locationPending == b.locationPending &&
            a.nativeGuidanceVisible == b.nativeGuidanceVisible && a.error == b.error

    /** An accepted terminal publication is durable state, just like OFF, until Maps changes it. */
    private fun knownIdle(input: EmbeddedMapsPublication): Boolean = input.error == null &&
        (input.mode == 1 || input.mode == 2 && (input.completed || input.destinationReached) &&
            !input.rerouting && !input.newRouteRequested)

    private fun reading(input: EmbeddedMapsPublication): GuidanceReading {
        val failure = when {
            input.mode != 2 || input.error != null -> GuidanceUnavailableReason.UNSUPPORTED_LAYOUT
            input.newRouteRequested || input.rerouting && input.nativeGuidanceVisible != true -> GuidanceUnavailableReason.REROUTING
            !validNavigation(input) -> GuidanceUnavailableReason.SOURCE_LOST
            distance(input) == null -> GuidanceUnavailableReason.INVALID_DISTANCE
            input.current == null || input.current.drawable == "da_turn_unknown" -> GuidanceUnavailableReason.UNKNOWN_MANEUVER
            else -> null
        }
        if (failure != null) return GuidanceReading.Unavailable(failure)
        val step = checkNotNull(input.current)
        val maneuver = approved(step)?.takeIf(step::permitsMapping)
            ?: return GuidanceReading.Unavailable(GuidanceUnavailableReason.PHONE_APPROVAL_REQUIRED)
        return GuidanceReading.Available(Guidance(maneuver, checkNotNull(distance(input))))
    }

    private fun refreshFollowing(nowMillis: Long) {
        following = null
        val input = latest ?: return
        if (!matchesCurrentCue(input) || !fresh(input.observedAtMillis, nowMillis) || !validNavigation(input)) return
        val current = input.current ?: return
        val next = input.following?.takeIf { it.index > current.index && it.drawable != "da_turn_unknown" } ?: return
        val maneuver = approved(next)?.takeIf(next::permitsMapping) ?: return
        following = EmbeddedFollowing(maneuver, next, input.observedAtMillis)
    }

    fun arrowDiagnostic(): RideDiagnosticEvent.MapsArrows? {
        if (state.generation == null) return null
        val input = latest ?: return null
        val main = input.current
        val next = input.following
        val preview = following?.maneuver
        val status = when {
            preview != null -> FollowingPreviewStatus.AVAILABLE
            input.followingUnreadable -> FollowingPreviewStatus.UNREADABLE
            next == null -> FollowingPreviewStatus.MISSING_FROM_MAPS
            main != null && next.index <= main.index -> FollowingPreviewStatus.NOT_AFTER_CURRENT
            !matchesCurrentCue(input) -> FollowingPreviewStatus.WAITING_FOR_CURRENT
            else -> FollowingPreviewStatus.UNRECOGNIZED
        }
        return RideDiagnosticEvent.MapsArrows(main?.toDiagnostic(), next?.toDiagnostic(), state.guidance?.maneuver, preview, status)
    }

    private fun EmbeddedMapsStep.toDiagnostic() = MapsArrowDiagnostic.from(drawable, mirrored, type, side, subtype, roundaboutExit, drivingSide)

    private fun validNavigation(input: EmbeddedMapsPublication): Boolean = input.mode == 2 && input.error == null &&
        !input.newRouteRequested && !input.completed && !input.destinationReached && !input.locationPending &&
        (input.nativeGuidanceVisible ?: (!input.rerouting && input.onRoute)) &&
        input.routeId != null && input.routeGeneration?.let { it > 0 } == true

    private fun distance(input: EmbeddedMapsPublication): Int? = input.metersToCurrent?.takeIf {
        it.isFinite() && it >= 0 && it <= Guidance.MAX_DISTANCE_METERS
    }?.roundToInt()

    private fun fresh(at: Long, now: Long): Boolean = at in 0..now && now - at < maxAgeMillis
    private fun sourceKey(input: EmbeddedMapsPublication): String = "embedded:${input.sourceSession}"

    companion object { const val PROFILE = "11.129.0103" }
}
