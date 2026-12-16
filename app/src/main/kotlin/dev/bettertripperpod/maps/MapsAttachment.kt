package dev.bettertripperpod.maps

import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import dev.bettertripperpod.core.model.Maneuver
import dev.bettertripperpod.diagnostics.RideDiagnosticEvent
import dev.bettertripperpod.diagnostics.RideDiagnostics
import dev.bettertripperpod.guidance.FakeGuidanceSink
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow

/** Maps owns navigation. Only a rider action can attach a trip or arm the next attachment. */
internal object MapsAttachment {
    private const val LOG_TAG = "MapsAttachment"
    private val main = Handler(Looper.getMainLooper())
    private val source = EmbeddedMapsRuntime.source
    private val mutableState = MutableStateFlow(source.state)
    val state = mutableState.asStateFlow()
    private val mutablePodGuidance = MutableStateFlow(MapsPodGuidance(source.state))
    val podGuidance = mutablePodGuidance.asStateFlow()
    private val mutableFollowing = MutableStateFlow<EmbeddedFollowing?>(null)
    val following = mutableFollowing.asStateFlow()
    private val mutableEmbeddedSourceAvailable = MutableStateFlow(false)
    val embeddedSourceAvailable = mutableEmbeddedSourceAvailable.asStateFlow()
    private val mutableIdleCompassAllowed = MutableStateFlow(false)
    val idleCompassAllowed = mutableIdleCompassAllowed.asStateFlow()
    private val mutableWatchingNextTrip = MutableStateFlow(false)
    val watchingNextTrip = mutableWatchingNextTrip.asStateFlow()
    private val mutableTripOffer = MutableStateFlow(TripOffer.WAITING)
    val tripOffer = mutableTripOffer.asStateFlow()
    val fakeDisplay = FakeGuidanceSink()

    private val deadline = Runnable { refresh() }
    private var lastEmbeddedArrows: RideDiagnosticEvent.MapsArrows? = null
    private var lastEmbeddedFeed: RideDiagnosticEvent.EmbeddedMapsFeed? = null

    fun attachEmbeddedTrip(): Long? {
        val generation = source.attach(SystemClock.elapsedRealtime())
        embeddedChanged()
        return generation
    }

    fun stop() {
        source.stop()
        embeddedChanged()
    }

    fun routeOpened() {
        source.routeOpened(SystemClock.elapsedRealtime())
        embeddedChanged()
    }

    fun allowsPodGuidance(maneuver: Maneuver): Boolean =
        source.allows(maneuver, SystemClock.elapsedRealtime())

    fun allowsPodFollowing(maneuver: Maneuver): Boolean =
        source.allowsFollowing(maneuver, SystemClock.elapsedRealtime())

    fun refresh() {
        source.advanceTime(SystemClock.elapsedRealtime())
        embeddedChanged()
    }

    fun watchNextTrip(): Boolean {
        val armed = source.watchNextTrip(SystemClock.elapsedRealtime())
        embeddedChanged()
        return armed
    }

    fun cancelNextTripWatch() {
        source.cancelNextTripWatch()
        embeddedChanged()
    }

    fun pauseAtStop(): Boolean {
        val paused = source.pauseAtStop(SystemClock.elapsedRealtime())
        embeddedChanged()
        return paused
    }

    fun continuationForReview(): EmbeddedContinuationReview? =
        source.continuationReview(SystemClock.elapsedRealtime())

    fun confirmContinuation(offered: EmbeddedContinuationReview): Boolean {
        val accepted = source.confirmContinuation(offered, SystemClock.elapsedRealtime())
        embeddedChanged()
        return accepted
    }

    internal fun embeddedChanged() {
        mutableEmbeddedSourceAvailable.value = EmbeddedMapsRuntime.installed && source.sourceAvailable
        mutableFollowing.value = source.following
        mutableIdleCompassAllowed.value = source.idleCompassAllowed
        mutableWatchingNextTrip.value = source.watchingNextTrip
        mutableTripOffer.value = source.tripOffer

        val current = source.state
        fakeDisplay.setGuidance(current.guidance)
        val previous = mutableState.value
        val diagnosticsContext = EmbeddedMapsRuntime.diagnosticsContext
        if (current.phase != previous.phase || current.unavailableReason != previous.unavailableReason) {
            diagnosticsContext?.let {
                RideDiagnostics.record(it, RideDiagnosticEvent.MapsState(current.phase, current.unavailableReason))
            }
            Log.i(LOG_TAG, "State phase=${current.phase} reason=${current.unavailableReason ?: "NONE"}")
        }
        val feed = source.latest?.takeIf {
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
        val arrows = source.arrowDiagnostic()
        if (arrows != lastEmbeddedArrows) {
            if (arrows != null) diagnosticsContext?.let { RideDiagnostics.record(it, arrows) }
            lastEmbeddedArrows = arrows
        }
        mutableState.value = current
        mutablePodGuidance.value = MapsPodGuidance(current, source.following, source.distanceMotion())
        main.removeCallbacks(deadline)
        current.deadlineMillis?.let {
            main.postDelayed(deadline, (it - SystemClock.elapsedRealtime()).coerceAtLeast(0))
        }
    }

    fun embeddedCurrentTurnForReview(): EmbeddedTurnReview? = EmbeddedMapsRuntime.review()
    fun confirmEmbeddedTurn(review: EmbeddedTurnReview, maneuver: Maneuver): Boolean =
        EmbeddedMapsRuntime.confirm(review, maneuver)
    fun embeddedMappings(): List<EmbeddedSymbolMapping> = EmbeddedMapsRuntime.mappings()
    fun embeddedDefaultManeuvers(): List<Maneuver> = EmbeddedMapsRuntime.defaultManeuvers()
    fun setEmbeddedMappingEnabled(key: String, enabled: Boolean): Boolean = EmbeddedMapsRuntime.setEnabled(key, enabled)
    fun removeEmbeddedMapping(key: String): Boolean = EmbeddedMapsRuntime.remove(key)
    fun resetEmbeddedMappings(): Boolean = EmbeddedMapsRuntime.reset()
}
