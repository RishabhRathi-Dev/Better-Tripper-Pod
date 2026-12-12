package dev.bettertripperpod.maps

import android.app.Notification
import android.app.Application
import android.content.Context
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.service.notification.StatusBarNotification
import android.util.Log
import dev.bettertripperpod.core.maps.MapsTripCandidate
import dev.bettertripperpod.core.maps.MapsTripSession
import dev.bettertripperpod.core.maps.MapsTripState
import dev.bettertripperpod.core.maps.MapsTripPhase
import dev.bettertripperpod.core.model.GuidanceReading
import dev.bettertripperpod.core.model.GuidanceUnavailableReason
import dev.bettertripperpod.core.model.Maneuver
import dev.bettertripperpod.diagnostics.RideDiagnosticEvent
import dev.bettertripperpod.diagnostics.RideDiagnostics
import dev.bettertripperpod.guidance.FakeGuidanceSink
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.concurrent.Executors

/** Serialized attachment owner. Only an explicit user action can authorize source observation. */
internal object MapsAttachment {
    private const val LOG_TAG = "MapsAttachment"
    private const val GUIDANCE_AGE_MILLIS = 30_000L
    private const val MIN_PARSE_INTERVAL_MILLIS = 250L
    private const val MAX_SNAPSHOT_NOTIFICATIONS = 4
    private const val MAX_KEY_LENGTH = 512

    private val main = Handler(Looper.getMainLooper())
    private val session = MapsTripSession(maxGuidanceAgeMillis = GUIDANCE_AGE_MILLIS)
    private val mutableState = MutableStateFlow(session.state)
    val state = mutableState.asStateFlow()
    private val mutablePodGuidance = MutableStateFlow(MapsPodGuidance(session.state))
    val podGuidance = mutablePodGuidance.asStateFlow()
    private val mutableFollowing = MutableStateFlow<EmbeddedFollowing?>(null)
    val following = mutableFollowing.asStateFlow()
    private val mutableEmbeddedSourceAvailable = MutableStateFlow(false)
    val embeddedSourceAvailable = mutableEmbeddedSourceAvailable.asStateFlow()
    val isEmbedded: Boolean get() = dev.bettertripperpod.integration.PodEnvironment.isEmbedded()
    private val mutableIdleCompassAllowed = MutableStateFlow(false)
    val idleCompassAllowed = mutableIdleCompassAllowed.asStateFlow()
    val fakeDisplay = FakeGuidanceSink()

    private val deadline = Runnable { refresh() }
    private val inspect = Runnable { inspectPending() }
    private val parser = Executors.newSingleThreadExecutor()
    private var parsing = false
    private var listener: MapsNotificationListener? = null
    private var appContext: Application? = null
    private var compassContext: Application? = null
    private var sourceKey: String? = null
    private var captureOrder = 0L
    private val postClocks = MapsSourceClocks()
    private val nextTripWatch = NextMapsTripWatch()
    private val mutableWatchingNextTrip = MutableStateFlow(false)
    val watchingNextTrip = mutableWatchingNextTrip.asStateFlow()
    private var nextTripContext: Application? = null
    private var nextParseAt = 0L
    private var pending: Post? = null
    private var verifiedPhoneState: MapsTripState? = null
    private var customCueState: MapsTripState? = null
    private var customCueMapping: MapsSymbolMapping? = null
    private var lastCueDiagnostic: RideDiagnosticEvent.MapsCue? = null
    private var lastEmbeddedArrows: RideDiagnosticEvent.MapsArrows? = null
    private var lastEmbeddedFeed: RideDiagnosticEvent.EmbeddedMapsFeed? = null

    fun attach(context: Context): TargetMapsApproval.Review? = attachCurrent(context, expectedNextSource = null)

    fun attachEmbeddedTrip(): Long? {
        if (!isEmbedded) return null
        val generation = EmbeddedMapsRuntime.source.attach(SystemClock.elapsedRealtime())
        embeddedChanged()
        return generation
    }

    private fun attachCurrent(context: Context, expectedNextSource: String?): TargetMapsApproval.Review? {
        if (isEmbedded) {
            attachEmbeddedTrip()
            return null
        }
        if (expectedNextSource == null) cancelNextTripWatch()
        refresh()
        if (session.state.generation != null) return null
        val app = context.applicationContext as Application
        val now = SystemClock.elapsedRealtime()
        val accessGranted = MapsProbe.hasNotificationAccess(app)
        val attachedListener = listener?.takeIf { accessGranted }
        val snapshot = attachedListener?.activeMapsNotifications(MAX_SNAPSHOT_NOTIFICATIONS + 1)
        val navigationCards = snapshot?.count { EmulatorMapsProfile.isNavigation(it.notification) }
        val overLimit = snapshot != null && snapshot.size > MAX_SNAPSHOT_NOTIFICATIONS
        RideDiagnostics.record(app, RideDiagnosticEvent.MapsSnapshot(
            access = accessGranted,
            listener = listener != null,
            mapsCards = snapshot?.size,
            navigationCards = navigationCards,
            overLimit = overLimit,
        ))
        // Log bounded counts only. Titles, keys, icons and route data stay off logcat.
        Log.i(
            LOG_TAG, "Attach access=$accessGranted listener=${listener != null} " +
                "mapsCards=${snapshot?.size} navigationCards=$navigationCards " +
                "overLimit=$overLimit",
        )
        val navigation = when {
            snapshot == null -> null
            snapshot.size > MAX_SNAPSHOT_NOTIFICATIONS -> snapshot.take(2)
            else -> snapshot.filter { EmulatorMapsProfile.isNavigation(it.notification) }
        }
        if (expectedNextSource != null) {
            // Validate the very snapshot being attached, rather than a prior active-list lookup.
            val candidate = navigation?.singleOrNull()
            val observed = candidate?.let { observedAt(now, System.currentTimeMillis() - it.postTime) }
            if (!nextTripWatch.acceptsSource(expectedNextSource, candidate?.key, observed, now)) return null
            cancelNextTripWatch()
        }
        lastCueDiagnostic = null
        val initial = navigation?.singleOrNull()?.let { readCandidate(app, it, now) }
        val attachedAt = SystemClock.elapsedRealtime()
        if (initial != null) recordCue(app, initial.cue, isFresh(initial.candidate.receivedAtMillis, attachedAt))
        val candidates = if (initial != null) listOf(initial.candidate) else navigation?.map(::unreadableCandidate)
        val generation = session.attach(candidates, attachedAt)
        if (generation != null) {
            appContext = app
            sourceKey = checkNotNull(candidates).single().sourceKey
            checkNotNull(navigation).single().let {
                postClocks.seed(it.key, it.postTime, initial?.candidate?.receivedAtMillis, attachedAt, System.currentTimeMillis())
            }
            nextParseAt = 0L
            if (initial != null) rememberVerifiedPhoneState(generation, initial.cue, initial.candidate.receivedAtMillis)
        }
        refresh(app)
        return if (session.state.unavailableReason == GuidanceUnavailableReason.PHONE_APPROVAL_REQUIRED) {
            currentTurnForReview(app)
        } else null
    }

    fun stop() {
        if (isEmbedded) {
            EmbeddedMapsRuntime.source.stop()
            embeddedChanged()
            return
        }
        cancelNextTripWatch()
        postClocks.reset()
        session.stop()
        publish()
    }

    fun allowsPodGuidance(context: Context, maneuver: Maneuver): Boolean {
        if (isEmbedded) return EmbeddedMapsRuntime.source.allows(maneuver, SystemClock.elapsedRealtime())
        val current = state.value
        if (current.guidance?.maneuver != maneuver || current.deadlineMillis?.let { it > SystemClock.elapsedRealtime() } != true) {
            return false
        }
        val custom = customCueMapping
        if (current == customCueState && custom != null) {
            return CustomMapsSymbols.mappings(context).any { it == custom && it.enabled && it.maneuver == maneuver }
        }
        return TargetMapsApproval.allows(context, maneuver) ||
            (current == verifiedPhoneState && EmulatorMapsProfile.matchesVerifiedPhone(context))
    }

    fun allowsPodFollowing(maneuver: Maneuver): Boolean =
        isEmbedded && EmbeddedMapsRuntime.source.allowsFollowing(maneuver, SystemClock.elapsedRealtime())

    fun currentTurnForReview(context: Context): TargetMapsApproval.Review? {
        if (isEmbedded) return null
        val service = listener ?: return null
        if (!MapsProbe.hasNotificationAccess(context)) return null
        val candidates = service.activeMapsNotifications(MAX_SNAPSHOT_NOTIFICATIONS + 1) ?: return null
        if (candidates.size > MAX_SNAPSHOT_NOTIFICATIONS) return null
        val navigation = candidates.singleOrNull { EmulatorMapsProfile.isNavigation(it.notification) } ?: return null
        val observed = publicationTime(navigation) ?: return null
        return TargetMapsApproval.review(context, navigation, observed)
    }

    fun confirmPhoneTurn(context: Context, offered: TargetMapsApproval.Review): Boolean {
        if (isEmbedded) return false
        refresh()
        val current = currentTurnForReview(context) ?: return false
        val generation = session.state.generation
        if (generation != null && sourceKey != current.source) return false
        if (!TargetMapsApproval.confirm(context, current, offered)) return false
        if (generation != null) {
            val now = SystemClock.elapsedRealtime()
            val observedAt = current.observedAtMillis
            if (freshMapsObservation(observedAt, now)) {
                clearPending()
                session.update(
                    generation, ++captureOrder, current.source, GuidanceReading.Available(current.guidance),
                    now, now, observedAtMillis = observedAt,
                )
                refresh()
            }
        }
        return true
    }

    fun refresh(diagnosticsContext: Context? = appContext) {
        if (isEmbedded) {
            EmbeddedMapsRuntime.source.advanceTime(SystemClock.elapsedRealtime())
            embeddedChanged()
            return
        }
        val app = appContext
        if (app != null && !MapsProbe.hasNotificationAccess(app)) stop()
        if (nextTripContext?.let { !MapsProbe.hasNotificationAccess(it) } == true) cancelNextTripWatch()
        session.advanceTime(SystemClock.elapsedRealtime())
        publish(diagnosticsContext)
    }

    fun listenerConnected(service: MapsNotificationListener) {
        if (isEmbedded) return
        listener?.takeIf { it !== service }?.let(::listenerDisconnected)
        listener = service
        refreshCompassEligibility()
    }

    fun listenerDisconnected(service: MapsNotificationListener) {
        if (isEmbedded) return
        if (listener !== service) return
        listener = null
        cancelNextTripWatch()
        mutableIdleCompassAllowed.value = false
        sourceKey = null
        clearPending()
        session.state.generation?.let {
            session.disconnect(it, ++captureOrder, SystemClock.elapsedRealtime())
        }
        refresh()
    }

    fun posted(service: MapsNotificationListener, notification: StatusBarNotification) {
        if (isEmbedded) return
        if (listener !== service) return
        if (compassContext != null) {
            if (notification.notification.mightBeActiveNavigation()) {
                mutableIdleCompassAllowed.value = false
            } else if (!mutableIdleCompassAllowed.value) {
                refreshCompassEligibility()
            }
        }
        if (nextTripContext != null && session.state.generation == null) {
            val app = checkNotNull(nextTripContext)
            val now = SystemClock.elapsedRealtime()
            val observed = observedAt(now, System.currentTimeMillis() - notification.postTime)
            if (EmulatorMapsProfile.isNavigation(notification.notification) && nextTripWatch.accepts(observed, now)) {
                attachCurrent(app, expectedNextSource = notification.key)
            }
        }
        if (sourceKey != notification.key) return
        val generation = session.state.generation ?: return
        val now = SystemClock.elapsedRealtime()
        val stamp = postClocks.capture(notification.key, notification.postTime, now, System.currentTimeMillis())
        if (stamp.obsolete) return
        if (!EmulatorMapsProfile.isNavigation(notification.notification)) {
            removed(service, notification.key)
            return
        }
        // Preserve publication history and source removal above, but paused posts cannot
        // establish same-trip continuation. Its explicit review owns the next decode.
        if (!shouldParseLiveMapsPost(session.state.phase)) return
        pending = Post(generation, ++captureOrder, now, stamp.observedAtMillis, notification)
        scheduleParse()
    }

    fun removed(service: MapsNotificationListener, key: String) {
        if (isEmbedded) return
        if (listener !== service) return
        if (compassContext != null) {
            // Android's active list can still include the removal during the callback.
            main.post { refreshCompassEligibility() }
        }
        if (sourceKey != key) return
        sourceKey = null
        clearPending()
        session.state.generation?.let {
            session.remove(it, ++captureOrder, key, SystemClock.elapsedRealtime())
        }
        refresh()
    }

    fun watchIdleCompass(context: Context, enabled: Boolean) {
        if (isEmbedded) {
            mutableIdleCompassAllowed.value = enabled && EmbeddedMapsRuntime.source.idleCompassAllowed
            return
        }
        compassContext = (context.applicationContext as Application).takeIf { enabled }
        refreshCompassEligibility()
    }

    fun watchNextTrip(context: Context): Boolean {
        if (isEmbedded) {
            val armed = EmbeddedMapsRuntime.source.watchNextTrip(SystemClock.elapsedRealtime())
            embeddedChanged()
            return armed
        }
        if (session.state.generation != null) return false
        val app = context.applicationContext as Application
        val access = MapsProbe.hasNotificationAccess(app)
        val snapshot = listener?.takeIf { access }?.activeMapsNotifications(MAX_SNAPSHOT_NOTIFICATIONS + 1)
        val count = snapshot?.takeIf { it.size <= MAX_SNAPSHOT_NOTIFICATIONS }
            ?.count { it.notification.mightBeActiveNavigation() }
        val armed = nextTripWatch.arm(SystemClock.elapsedRealtime(), listener != null, access, count)
        nextTripContext = app.takeIf { armed }
        mutableWatchingNextTrip.value = armed
        return armed
    }

    fun cancelNextTripWatch() {
        if (isEmbedded) {
            EmbeddedMapsRuntime.source.cancelNextTripWatch()
            embeddedChanged()
            return
        }
        nextTripWatch.stop()
        nextTripContext = null
        mutableWatchingNextTrip.value = false
    }

    /** User confirms that the current leg ended at an intermediate stop, not a new trip. */
    fun pauseAtStop(): Boolean {
        if (isEmbedded) {
            val paused = EmbeddedMapsRuntime.source.pauseAtStop(SystemClock.elapsedRealtime())
            embeddedChanged()
            return paused
        }
        refresh()
        val generation = session.state.generation ?: return false
        val key = sourceKey ?: return false
        if (session.state.phase !in setOf(MapsTripPhase.GUIDING, MapsTripPhase.WAITING_FOR_FRESH_GUIDANCE)) return false
        clearPending()
        session.pauseAtVerifiedStop(generation, ++captureOrder, key, SystemClock.elapsedRealtime())
        publish()
        return session.state.phase == MapsTripPhase.PAUSED_AT_STOP
    }

    class ContinuationReview internal constructor(
        val guidance: dev.bettertripperpod.core.model.Guidance,
        internal val generation: Long,
        internal val source: String,
        internal val profile: String,
        internal val bitmap: dev.bettertripperpod.core.maps.RecordedEmulatorMapsProfile.Bitmap?,
        internal val observedAtMillis: Long,
        internal val embedded: EmbeddedContinuationReview? = null,
    ) {
        internal fun stillMatches(source: String, profile: String?, cue: EmulatorMapsProfile.Cue): Boolean =
            this.source == source && this.profile == profile && this.bitmap == cue.bitmap &&
                (cue.reading as? GuidanceReading.Available)?.guidance == guidance
    }

    fun continuationForReview(context: Context): ContinuationReview? {
        if (isEmbedded) {
            val review = EmbeddedMapsRuntime.source.continuationReview(SystemClock.elapsedRealtime()) ?: return null
            return ContinuationReview(review.guidance, review.generation, review.sourceSession,
                EmbeddedMapsSource.PROFILE, null, review.observedAtMillis, review)
        }
        refresh()
        val generation = session.state.generation ?: return null
        if (session.state.phase !in setOf(MapsTripPhase.PAUSED_AT_STOP, MapsTripPhase.RECOVERING)) return null
        val source = activeNavigation(context) ?: return null
        val observed = publicationTime(source) ?: return null
        val cue = read(context, source)
        val guidance = (cue.reading as? GuidanceReading.Available)?.guidance ?: return null
        return ContinuationReview(guidance, generation, source.key, TargetMapsApproval.profile(context) ?: return null, cue.bitmap, observed)
    }

    /** Continuity is asserted by the rider; a matching/reused notification key is never sufficient. */
    fun confirmContinuation(context: Context, offered: ContinuationReview): Boolean {
        if (isEmbedded) {
            val review = offered.embedded ?: return false
            val accepted = EmbeddedMapsRuntime.source.confirmContinuation(review, SystemClock.elapsedRealtime())
            embeddedChanged()
            return accepted
        }
        if (!freshMapsObservation(offered.observedAtMillis, SystemClock.elapsedRealtime())) return false
        val current = continuationForReview(context) ?: return false
        if (current.generation != offered.generation || current.source != offered.source ||
            current.profile != offered.profile || current.guidance != offered.guidance || current.bitmap != offered.bitmap
        ) return false
        val source = activeNavigation(context) ?: return false
        val observed = publicationTime(source) ?: return false
        val cue = read(context, source)
        if (!current.stillMatches(source.key, TargetMapsApproval.profile(context), cue)) return false
        val now = SystemClock.elapsedRealtime()
        if (!freshMapsObservation(observed, now) || !freshMapsObservation(offered.observedAtMillis, now)) return false
        clearPending()
        session.update(
            current.generation, ++captureOrder, source.key, cue.reading, now, now,
            sameTripVerified = true, observedAtMillis = observed,
        )
        if (session.state.guidance != current.guidance) {
            publish()
            return false
        }
        sourceKey = source.key
        rememberVerifiedPhoneState(current.generation, cue, observed)
        publish()
        return true
    }

    fun customSymbolForReview(context: Context): CustomMapsSymbols.Review? {
        if (isEmbedded) return null
        val source = activeNavigation(context) ?: return null
        val observed = publicationTime(source) ?: return null
        return CustomMapsSymbols.review(context, source, observed)
    }

    fun saveCustomSymbol(context: Context, offered: CustomMapsSymbols.Review, maneuver: Maneuver): Boolean {
        if (isEmbedded) return false
        val current = customSymbolForReview(context) ?: return false
        if (!CustomMapsSymbols.save(context, current, offered, maneuver)) return false
        symbolsChanged(context)
        return true
    }

    fun symbolsChanged(context: Context) {
        if (isEmbedded) {
            EmbeddedMapsRuntime.source.approvalChanged(SystemClock.elapsedRealtime())
            embeddedChanged()
            return
        }
        val generation = session.state.generation ?: return
        val key = sourceKey ?: return
        clearPending()
        val now = SystemClock.elapsedRealtime()
        session.update(generation, ++captureOrder, key, GuidanceReading.Unavailable(GuidanceUnavailableReason.UNKNOWN_MANEUVER), now, now)
        publish()
        activeNavigation(context)?.takeIf { it.key == key }?.let { candidate -> listener?.let { posted(it, candidate) } }
    }

    private fun activeNavigation(context: Context): StatusBarNotification? {
        if (!MapsProbe.hasNotificationAccess(context)) return null
        val snapshot = listener?.activeMapsNotifications(MAX_SNAPSHOT_NOTIFICATIONS + 1) ?: return null
        if (snapshot.size > MAX_SNAPSHOT_NOTIFICATIONS) return null
        return snapshot.singleOrNull { EmulatorMapsProfile.isNavigation(it.notification) }
            ?.takeIf { it.key.length in 1..MAX_KEY_LENGTH }
    }

    private fun publicationTime(source: StatusBarNotification): Long? {
        if (source.key.length !in 1..MAX_KEY_LENGTH || source.key.isBlank()) return null
        val now = SystemClock.elapsedRealtime()
        val stamp = postClocks.capture(source.key, source.postTime, now, System.currentTimeMillis())
        val withdrawn = applyReviewedMapsSnapshot(
            session, sourceKey, source.key, stamp, now,
            clearPending = ::clearPending,
            nextCaptureOrder = { ++captureOrder },
            enqueue = { generation, order, observedAt ->
                pending = Post(generation, order, now, observedAt, source)
                scheduleParse()
            },
        )
        if (withdrawn) publish()
        return stamp.observedAtMillis.takeIf { !stamp.obsolete && freshMapsObservation(it, now) }
    }

    private fun refreshCompassEligibility() {
        val context = compassContext
        val snapshot = listener?.takeIf { context != null && MapsProbe.hasNotificationAccess(context) }
            ?.activeMapsNotifications(MAX_SNAPSHOT_NOTIFICATIONS + 1)
        mutableIdleCompassAllowed.value = snapshot != null && snapshot.size <= MAX_SNAPSHOT_NOTIFICATIONS &&
            snapshot.none { it.notification.mightBeActiveNavigation() }
    }

    private fun Notification.mightBeActiveNavigation(): Boolean =
        EmulatorMapsProfile.isNavigation(this) || flags and Notification.FLAG_ONGOING_EVENT != 0

    private fun inspectPending() {
        val post = pending ?: return
        pending = null
        refresh()
        val app = appContext ?: return
        if (post.generation != session.state.generation) return
        nextParseAt = SystemClock.elapsedRealtime() + MIN_PARSE_INTERVAL_MILLIS
        val observedAt = post.observedAt
        parsing = true
        parser.execute {
            val cue = try {
                decodeFreshMapsCue(observedAt, SystemClock.elapsedRealtime()) { read(app, post.notification) }
            } catch (_: RuntimeException) {
                EmulatorMapsProfile.Cue(GuidanceReading.Unavailable(GuidanceUnavailableReason.UNSUPPORTED_LAYOUT))
            }
            main.post {
                parsing = false
                refresh()
                if (currentMapsCapture(
                        post.generation, post.captureOrder, post.notification.key,
                        session.state.generation, captureOrder, sourceKey,
                    )) {
                    val parsedAt = SystemClock.elapsedRealtime()
                    recordCue(app, cue, isFresh(observedAt, parsedAt))
                    session.update(
                        generation = post.generation, captureOrder = post.captureOrder,
                        sourceKey = post.notification.key, reading = cue.reading,
                        receivedAtMillis = post.receivedAt, nowMillis = parsedAt,
                        observedAtMillis = observedAt ?: post.receivedAt,
                    )
                    rememberVerifiedPhoneState(post.generation, cue, observedAt)
                    refresh()
                }
                scheduleParse()
            }
        }
    }

    private fun scheduleParse() {
        if (pending == null || parsing || main.hasCallbacks(inspect)) return
        main.postDelayed(inspect, (nextParseAt - SystemClock.elapsedRealtime()).coerceAtLeast(0))
    }

    private fun rememberVerifiedPhoneState(generation: Long, cue: EmulatorMapsProfile.Cue, observedAt: Long?) {
        val guidance = (cue.reading as? GuidanceReading.Available)?.guidance
        customCueState = session.state.takeIf {
            cue.customMapping != null && guidance != null && it.generation == generation && it.guidance == guidance &&
                observedAt != null && it.deadlineMillis == observedAt + GUIDANCE_AGE_MILLIS
        }
        customCueMapping = cue.customMapping.takeIf { customCueState != null }
        verifiedPhoneState = session.state.takeIf {
            cue.verifiedPhoneFixture && observedAt != null && guidance != null && it.generation == generation &&
                it.guidance == guidance && it.deadlineMillis == observedAt + GUIDANCE_AGE_MILLIS
        }
    }

    private fun recordCue(context: Context, cue: EmulatorMapsProfile.Cue, fresh: Boolean) {
        val failure = (cue.reading as? GuidanceReading.Unavailable)?.reason
        val event = RideDiagnosticEvent.MapsCue(
            fresh = fresh,
            reason = failure ?: if (fresh) null else GuidanceUnavailableReason.STALE,
            verifiedFixture = cue.verifiedPhoneFixture,
            bitmapWidth = cue.bitmap?.width,
            bitmapHeight = cue.bitmap?.height,
            bitmapDigest = cue.bitmap?.fingerprint,
        )
        if (event != lastCueDiagnostic) {
            RideDiagnostics.record(context, event)
            lastCueDiagnostic = event
        }
    }

    private fun publish(diagnosticsContext: Context? = appContext) {
        val current = if (isEmbedded) EmbeddedMapsRuntime.source.state else session.state
        if (verifiedPhoneState != current) verifiedPhoneState = null
        if (customCueState != current) {
            customCueState = null
            customCueMapping = null
        }
        if (current.generation == null) {
            appContext = null
            sourceKey = null
            lastCueDiagnostic = null
            clearPending()
        }
        fakeDisplay.setGuidance(current.guidance)
        val previous = mutableState.value
        if (current.phase != previous.phase || current.unavailableReason != previous.unavailableReason) {
            diagnosticsContext?.let {
                RideDiagnostics.record(it, RideDiagnosticEvent.MapsState(current.phase, current.unavailableReason))
            }
            Log.i(LOG_TAG, "State phase=${current.phase} reason=${current.unavailableReason ?: "NONE"}")
        }
        if (isEmbedded) {
            val feed = EmbeddedMapsRuntime.source.latest?.takeIf {
                current.generation != null || previous.generation != null
            }?.let {
                RideDiagnosticEvent.EmbeddedMapsFeed.from(
                    it.mode, it.rerouting, it.newRouteRequested, it.onRoute, it.locationPending,
                    it.routeId != null && it.routeGeneration?.let { generation -> generation > 0 } == true,
                    it.completed, it.destinationReached, it.metersToCurrent, it.error,
                )
            }
            if (feed != lastEmbeddedFeed) {
                if (feed != null) diagnosticsContext?.let { RideDiagnostics.record(it, feed) }
                lastEmbeddedFeed = feed
            }
            val arrows = EmbeddedMapsRuntime.source.arrowDiagnostic()
            if (arrows != lastEmbeddedArrows) {
                if (arrows != null) diagnosticsContext?.let { RideDiagnostics.record(it, arrows) }
                lastEmbeddedArrows = arrows
            }
        }
        mutableState.value = current
        mutablePodGuidance.value = MapsPodGuidance(current,
            if (isEmbedded) EmbeddedMapsRuntime.source.following else null,
            if (isEmbedded) EmbeddedMapsRuntime.source.distanceMotion() else null)
        main.removeCallbacks(deadline)
        current.deadlineMillis?.let {
            main.postDelayed(deadline, (it - SystemClock.elapsedRealtime()).coerceAtLeast(0))
        }
    }

    internal fun embeddedChanged() {
        if (!isEmbedded) return
        mutableEmbeddedSourceAvailable.value = EmbeddedMapsRuntime.installed && EmbeddedMapsRuntime.source.sourceAvailable
        mutableFollowing.value = EmbeddedMapsRuntime.source.following
        mutableIdleCompassAllowed.value = EmbeddedMapsRuntime.source.idleCompassAllowed
        mutableWatchingNextTrip.value = EmbeddedMapsRuntime.source.watchingNextTrip
        publish(EmbeddedMapsRuntime.diagnosticsContext)
    }

    fun embeddedCurrentTurnForReview(): EmbeddedTurnReview? = if (isEmbedded) EmbeddedMapsRuntime.review() else null
    fun confirmEmbeddedTurn(review: EmbeddedTurnReview, maneuver: Maneuver): Boolean =
        isEmbedded && EmbeddedMapsRuntime.confirm(review, maneuver)
    fun embeddedMappings(): List<EmbeddedSymbolMapping> = if (isEmbedded) EmbeddedMapsRuntime.mappings() else emptyList()
    fun embeddedDefaultManeuvers(): List<Maneuver> =
        if (isEmbedded) EmbeddedMapsRuntime.defaultManeuvers() else emptyList()
    fun setEmbeddedMappingEnabled(key: String, enabled: Boolean): Boolean = isEmbedded && EmbeddedMapsRuntime.setEnabled(key, enabled)
    fun removeEmbeddedMapping(key: String): Boolean = isEmbedded && EmbeddedMapsRuntime.remove(key)
    fun resetEmbeddedMappings(): Boolean = isEmbedded && EmbeddedMapsRuntime.reset()

    private fun clearPending() {
        pending = null
        main.removeCallbacks(inspect)
    }

    private fun readCandidate(context: Context, notification: StatusBarNotification, now: Long): InitialCandidate {
        if (notification.key.length !in 1..MAX_KEY_LENGTH) {
            val candidate = unreadableCandidate(notification)
            return InitialCandidate(candidate, EmulatorMapsProfile.Cue(candidate.reading))
        }
        val age = System.currentTimeMillis() - notification.postTime
        val receivedAt = observedAt(now, age)
        val cue = read(context, notification).let {
            if (receivedAt == null && it.reading == GuidanceReading.Unavailable(GuidanceUnavailableReason.PHONE_APPROVAL_REQUIRED)
            ) {
                it.copy(reading = GuidanceReading.Unavailable(GuidanceUnavailableReason.STALE))
            } else it
        }
        return InitialCandidate(MapsTripCandidate(notification.key, cue.reading, receivedAt), cue)
    }

    private fun read(context: Context, notification: StatusBarNotification): EmulatorMapsProfile.Cue {
        val isEmulatorProfile = EmulatorMapsProfile.matchesDevice(context)
        val cue = EmulatorMapsProfile.readCue(context, notification.notification, phoneCandidate = !isEmulatorProfile)
        val reading = cue.reading
        if (!isEmulatorProfile && !cue.verifiedPhoneFixture && cue.customMapping == null && reading is GuidanceReading.Available &&
            !TargetMapsApproval.allows(context, reading.guidance.maneuver)
        ) {
            return cue.copy(reading = GuidanceReading.Unavailable(GuidanceUnavailableReason.PHONE_APPROVAL_REQUIRED))
        }
        return cue
    }

    private fun unreadableCandidate(notification: StatusBarNotification): MapsTripCandidate =
        MapsTripCandidate(
            notification.key.takeIf { it.length <= MAX_KEY_LENGTH }.orEmpty(),
            GuidanceReading.Unavailable(GuidanceUnavailableReason.UNSUPPORTED_LAYOUT),
            null,
        )

    private fun observedAt(receipt: Long, wallAge: Long): Long? =
        (receipt - wallAge).takeIf { wallAge in 0 until GUIDANCE_AGE_MILLIS && it >= 0 }

    private fun isFresh(observedAt: Long?, now: Long): Boolean =
        observedAt != null && now - observedAt in 0 until GUIDANCE_AGE_MILLIS

    private data class InitialCandidate(val candidate: MapsTripCandidate, val cue: EmulatorMapsProfile.Cue)

    private data class Post(
        val generation: Long,
        val captureOrder: Long,
        val receivedAt: Long,
        val observedAt: Long?,
        val notification: StatusBarNotification,
    )
}
