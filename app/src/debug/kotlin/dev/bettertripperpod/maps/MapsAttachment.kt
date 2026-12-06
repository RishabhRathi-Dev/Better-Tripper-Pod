package dev.bettertripperpod.maps

import android.app.Notification
import android.content.Context
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.service.notification.StatusBarNotification
import dev.bettertripperpod.core.maps.MapsTripCandidate
import dev.bettertripperpod.core.maps.MapsTripSession
import dev.bettertripperpod.core.model.GuidanceReading
import dev.bettertripperpod.core.model.GuidanceUnavailableReason
import dev.bettertripperpod.guidance.FakeGuidanceSink
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow

/** Main-thread owner for the debug attachment. The system-bound listener supplies observations. */
internal object MapsAttachment {
    private const val GUIDANCE_AGE_MILLIS = 30_000L
    private const val MIN_PARSE_INTERVAL_MILLIS = 250L
    private const val MAX_SNAPSHOT_NOTIFICATIONS = 4
    private const val MAX_KEY_LENGTH = 512

    private val main = Handler(Looper.getMainLooper())
    private val session = MapsTripSession(maxGuidanceAgeMillis = GUIDANCE_AGE_MILLIS)
    private val mutableState = MutableStateFlow(session.state)
    val state = mutableState.asStateFlow()
    private val mutableIdleCompassAllowed = MutableStateFlow(false)
    val idleCompassAllowed = mutableIdleCompassAllowed.asStateFlow()
    val fakeDisplay = FakeGuidanceSink()

    private val deadline = Runnable { refresh() }
    private val inspect = Runnable { inspectPending() }
    private var listener: MapsNotificationListener? = null
    private var appContext: Context? = null
    private var compassContext: Context? = null
    private var sourceKey: String? = null
    private var captureOrder = 0L
    private var latestPostTime = 0L
    private var nextParseAt = 0L
    private var pending: Post? = null

    fun attach(context: Context): TargetMapsApproval.Review? {
        refresh()
        if (session.state.generation != null) return null
        val app = context.applicationContext
        val now = SystemClock.elapsedRealtime()
        val attachedListener = listener?.takeIf { MapsProbe.hasNotificationAccess(app) }
        val snapshot = attachedListener?.activeMapsNotifications(MAX_SNAPSHOT_NOTIFICATIONS + 1)
        val navigation = when {
            snapshot == null -> null
            snapshot.size > MAX_SNAPSHOT_NOTIFICATIONS -> snapshot.take(2)
            else -> snapshot.filter { EmulatorMapsProfile.isNavigation(it.notification) }
        }
        val candidates = navigation?.map { notification ->
            if (navigation.size == 1) readCandidate(app, notification, now) else unreadableCandidate(notification)
        }
        val generation = session.attach(candidates, SystemClock.elapsedRealtime())
        if (generation != null) {
            appContext = app
            sourceKey = checkNotNull(candidates).single().sourceKey
            latestPostTime = checkNotNull(navigation).single().postTime
            nextParseAt = 0L
        }
        refresh()
        return if (session.state.unavailableReason == GuidanceUnavailableReason.PHONE_APPROVAL_REQUIRED) {
            navigation?.singleOrNull()?.let { TargetMapsApproval.review(app, it) }
        } else null
    }

    fun stop() {
        session.stop()
        publish()
    }

    fun currentTurnForReview(context: Context): TargetMapsApproval.Review? {
        val service = listener ?: return null
        if (!MapsProbe.hasNotificationAccess(context)) return null
        val candidates = service.activeMapsNotifications(MAX_SNAPSHOT_NOTIFICATIONS + 1) ?: return null
        if (candidates.size > MAX_SNAPSHOT_NOTIFICATIONS) return null
        val navigation = candidates.singleOrNull { EmulatorMapsProfile.isNavigation(it.notification) } ?: return null
        return TargetMapsApproval.review(context, navigation)
    }

    fun confirmPhoneTurn(context: Context, offered: TargetMapsApproval.Review): Boolean {
        refresh()
        val current = currentTurnForReview(context) ?: return false
        val generation = session.state.generation
        if (generation != null && (sourceKey != current.source || current.postedAt < latestPostTime)) return false
        if (!TargetMapsApproval.confirm(context, current, offered)) return false
        if (generation != null) {
            val now = SystemClock.elapsedRealtime()
            val observedAt = observedAt(now, System.currentTimeMillis() - current.postedAt)
            if (observedAt != null) {
                latestPostTime = current.postedAt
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

    fun refresh() {
        val app = appContext
        if (app != null && !MapsProbe.hasNotificationAccess(app)) session.stop()
        session.advanceTime(SystemClock.elapsedRealtime())
        publish()
    }

    fun listenerConnected(service: MapsNotificationListener) {
        listener?.takeIf { it !== service }?.let(::listenerDisconnected)
        listener = service
        refreshCompassEligibility()
    }

    fun listenerDisconnected(service: MapsNotificationListener) {
        if (listener !== service) return
        listener = null
        mutableIdleCompassAllowed.value = false
        sourceKey = null
        clearPending()
        session.state.generation?.let {
            session.disconnect(it, ++captureOrder, SystemClock.elapsedRealtime())
        }
        refresh()
    }

    fun posted(service: MapsNotificationListener, notification: StatusBarNotification) {
        if (listener !== service) return
        if (compassContext != null) {
            if (notification.notification.mightBeActiveNavigation()) {
                mutableIdleCompassAllowed.value = false
            } else if (!mutableIdleCompassAllowed.value) {
                refreshCompassEligibility()
            }
        }
        if (sourceKey != notification.key || notification.postTime <= latestPostTime) return
        if (!EmulatorMapsProfile.isNavigation(notification.notification)) {
            removed(service, notification.key)
            return
        }
        val generation = session.state.generation ?: return
        val now = SystemClock.elapsedRealtime()
        val wallAge = System.currentTimeMillis() - notification.postTime
        latestPostTime = notification.postTime
        pending = Post(generation, ++captureOrder, now, wallAge, notification)
        if (!main.hasCallbacks(inspect)) {
            main.postDelayed(inspect, (nextParseAt - now).coerceAtLeast(0))
        }
    }

    fun removed(service: MapsNotificationListener, key: String) {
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
        compassContext = context.applicationContext.takeIf { enabled }
        refreshCompassEligibility()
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
        val observedAt = observedAt(post.receivedAt, post.wallAge)
        val reading = when {
            observedAt == null ->
                GuidanceReading.Unavailable(GuidanceUnavailableReason.STALE)
            else -> read(app, post.notification)
        }
        session.update(
            generation = post.generation,
            captureOrder = post.captureOrder,
            sourceKey = post.notification.key,
            reading = reading,
            receivedAtMillis = post.receivedAt,
            nowMillis = SystemClock.elapsedRealtime(),
            observedAtMillis = observedAt ?: post.receivedAt,
        )
        refresh()
    }

    private fun publish() {
        val current = session.state
        if (current.generation == null) {
            appContext = null
            sourceKey = null
            clearPending()
        }
        fakeDisplay.setGuidance(current.guidance)
        mutableState.value = current
        main.removeCallbacks(deadline)
        current.deadlineMillis?.let {
            main.postDelayed(deadline, (it - SystemClock.elapsedRealtime()).coerceAtLeast(0))
        }
    }

    private fun clearPending() {
        pending = null
        main.removeCallbacks(inspect)
    }

    private fun readCandidate(context: Context, notification: StatusBarNotification, now: Long): MapsTripCandidate {
        if (notification.key.length !in 1..MAX_KEY_LENGTH) return unreadableCandidate(notification)
        val age = System.currentTimeMillis() - notification.postTime
        val receivedAt = observedAt(now, age)
        val reading = read(context, notification).let {
            if (receivedAt == null && it is GuidanceReading.Unavailable &&
                it.reason == GuidanceUnavailableReason.PHONE_APPROVAL_REQUIRED
            ) {
                GuidanceReading.Unavailable(GuidanceUnavailableReason.STALE)
            } else it
        }
        return MapsTripCandidate(
            notification.key,
            reading,
            receivedAt,
        )
    }

    private fun read(context: Context, notification: StatusBarNotification): GuidanceReading {
        if (EmulatorMapsProfile.matchesDevice(context)) return EmulatorMapsProfile.read(context, notification.notification)
        val reading = EmulatorMapsProfile.read(context, notification.notification, phoneCandidate = true)
        if (reading is GuidanceReading.Available && !TargetMapsApproval.allows(context, reading.guidance.maneuver)) {
            return GuidanceReading.Unavailable(GuidanceUnavailableReason.PHONE_APPROVAL_REQUIRED)
        }
        return reading
    }

    private fun unreadableCandidate(notification: StatusBarNotification): MapsTripCandidate =
        MapsTripCandidate(
            notification.key.takeIf { it.length <= MAX_KEY_LENGTH }.orEmpty(),
            GuidanceReading.Unavailable(GuidanceUnavailableReason.UNSUPPORTED_LAYOUT),
            null,
        )

    private fun observedAt(receipt: Long, wallAge: Long): Long? =
        (receipt - wallAge).takeIf { wallAge in 0 until GUIDANCE_AGE_MILLIS && it >= 0 }

    private data class Post(
        val generation: Long,
        val captureOrder: Long,
        val receivedAt: Long,
        val wallAge: Long,
        val notification: StatusBarNotification,
    )
}
