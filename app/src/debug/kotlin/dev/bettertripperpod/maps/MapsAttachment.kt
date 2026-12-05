package dev.bettertripperpod.maps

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
    val fakeDisplay = FakeGuidanceSink()

    private val deadline = Runnable { refresh() }
    private val inspect = Runnable { inspectPending() }
    private var listener: MapsNotificationListener? = null
    private var appContext: Context? = null
    private var sourceKey: String? = null
    private var captureOrder = 0L
    private var latestPostTime = 0L
    private var nextParseAt = 0L
    private var pending: Post? = null

    fun attach(context: Context) {
        refresh()
        if (session.state.generation != null) return
        val app = context.applicationContext
        val now = SystemClock.elapsedRealtime()
        val attachedListener = listener?.takeIf { MapsProbe.hasNotificationAccess(app) }
        val snapshot = attachedListener?.activeMapsNotifications(MAX_SNAPSHOT_NOTIFICATIONS + 1)
        val candidates = when {
            snapshot == null -> null
            snapshot.size > MAX_SNAPSHOT_NOTIFICATIONS -> snapshot.take(2).map(::unreadableCandidate)
            else -> snapshot.filter { EmulatorMapsProfile.isNavigation(it.notification) }
                .let { navigation ->
                    if (navigation.size != 1 || !hasRecognizedProfile(app)) {
                        navigation.map(::unreadableCandidate)
                    } else {
                        navigation.map { notification -> readCandidate(app, notification, now) }
                    }
                }
        }
        val generation = session.attach(candidates, SystemClock.elapsedRealtime())
        if (generation != null) {
            appContext = app
            sourceKey = checkNotNull(candidates).single().sourceKey
            latestPostTime = checkNotNull(snapshot).first { it.key == sourceKey }.postTime
            nextParseAt = 0L
        }
        refresh()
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
        val current = currentTurnForReview(context) ?: return false
        return TargetMapsApproval.confirm(context, current, offered)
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
    }

    fun listenerDisconnected(service: MapsNotificationListener) {
        if (listener !== service) return
        listener = null
        sourceKey = null
        clearPending()
        session.state.generation?.let {
            session.disconnect(it, ++captureOrder, SystemClock.elapsedRealtime())
        }
        refresh()
    }

    fun posted(service: MapsNotificationListener, notification: StatusBarNotification) {
        if (listener !== service || sourceKey != notification.key || notification.postTime <= latestPostTime) return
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
        if (listener !== service || sourceKey != key) return
        sourceKey = null
        clearPending()
        session.state.generation?.let {
            session.remove(it, ++captureOrder, key, SystemClock.elapsedRealtime())
        }
        refresh()
    }

    private fun inspectPending() {
        val post = pending ?: return
        pending = null
        refresh()
        val app = appContext ?: return
        if (post.generation != session.state.generation) return
        nextParseAt = SystemClock.elapsedRealtime() + MIN_PARSE_INTERVAL_MILLIS
        val observedAt = (post.receivedAt - post.wallAge).takeIf {
            post.wallAge in 0 until GUIDANCE_AGE_MILLIS && it >= 0
        }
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
        val receivedAt = (now - age).takeIf { age in 0 until GUIDANCE_AGE_MILLIS && it >= 0 }
        return MapsTripCandidate(
            notification.key,
            read(context, notification),
            receivedAt,
        )
    }

    private fun hasRecognizedProfile(context: Context): Boolean = EmulatorMapsProfile.matchesDevice(context) ||
        TargetMapsApproval.hasAnyApproval(context)

    private fun read(context: Context, notification: StatusBarNotification): GuidanceReading {
        if (EmulatorMapsProfile.matchesDevice(context)) return EmulatorMapsProfile.read(context, notification.notification)
        if (TargetMapsApproval.hasAnyApproval(context)) {
            val reading = EmulatorMapsProfile.read(context, notification.notification, phoneCandidate = true)
            if (reading is GuidanceReading.Available && TargetMapsApproval.allows(context, reading.guidance.maneuver)) {
                return reading
            }
        }
        return GuidanceReading.Unavailable(GuidanceUnavailableReason.UNSUPPORTED_LAYOUT)
    }

    private fun unreadableCandidate(notification: StatusBarNotification): MapsTripCandidate =
        MapsTripCandidate(
            notification.key.takeIf { it.length <= MAX_KEY_LENGTH }.orEmpty(),
            GuidanceReading.Unavailable(GuidanceUnavailableReason.UNSUPPORTED_LAYOUT),
            null,
        )

    private data class Post(
        val generation: Long,
        val captureOrder: Long,
        val receivedAt: Long,
        val wallAge: Long,
        val notification: StatusBarNotification,
    )
}
