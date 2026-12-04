package dev.bettertripperpod.maps

import android.app.KeyguardManager
import android.app.NotificationManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import android.provider.Settings
import android.service.notification.StatusBarNotification
import java.util.Locale
import java.util.concurrent.Executors
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow

internal data class MapsProbeStatus(
    val listenerConnected: Boolean,
    val running: Boolean,
    val diagnosticText: String,
    val inspectingActiveNotifications: Boolean,
    val activeSnapshot: MapsProbeSnapshot?,
)

internal data class MapsProbeSnapshot(
    val heading: String,
    val observations: List<MapsNotificationSample> = emptyList(),
)

/** Diagnostic activation and listener events are owned by the Android main thread. */
internal object MapsProbe {
    private const val SESSION_MILLIS = 15 * 60 * 1_000L
    private const val SAMPLE_INTERVAL_MILLIS = 500L
    private const val MAX_NOTIFICATION_KEY_LENGTH = 512
    private const val MAX_SAMPLES = 8
    private const val MAX_SNAPSHOT_NOTIFICATIONS = 4

    private val main = Handler(Looper.getMainLooper())
    private val worker = Executors.newSingleThreadExecutor()
    private val samples = ArrayDeque<MapsNotificationSample>(MAX_SAMPLES)
    private val dispatch = Runnable { inspectPending() }
    private val expiration = Runnable { checkExpiration() }
    private val publish = Runnable {
        checkExpiration()
        publishStatus()
    }

    private var listener: MapsNotificationListener? = null
    private var generation = 0L
    private var startedAt: Long? = null
    private var expired = false
    private var locale = Locale.ROOT
    private var mapsVersion: String? = null
    private var nextSampleAt = 0L
    private var lastPost: Long? = null
    private var lastKey: String? = null
    private var posts = 0L
    private var removals = 0L
    private var longestGap = 0L
    private var pending: Post? = null
    private var inFlight: Post? = null
    private var inFlightRemoved = false
    private var snapshotInFlight = false
    private var activeSnapshot: MapsProbeSnapshot? = null

    private val mutableState = MutableStateFlow(currentStatus())
    val state = mutableState.asStateFlow()

    private data class Post(
        val generation: Long,
        val notification: StatusBarNotification,
        val sessionElapsed: Long,
        val displayState: String,
        val sameKey: Boolean,
    )

    fun notificationAccessIntent(): Intent = Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)

    fun hasNotificationAccess(context: Context): Boolean =
        context.getSystemService(NotificationManager::class.java)
            ?.isNotificationListenerAccessGranted(ComponentName(context, MapsNotificationListener::class.java)) == true

    @Suppress("DEPRECATION")
    fun start(context: Context): Boolean {
        if (listener == null || !hasNotificationAccess(context)) return false
        reset()
        locale = context.resources.configuration.locales[0] ?: Locale.getDefault()
        mapsVersion = try {
            context.packageManager.getPackageInfo(MAPS_PACKAGE, 0).versionName
                ?.takeIf { it.length <= 80 && it.none(Char::isISOControl) }
        } catch (_: PackageManager.NameNotFoundException) {
            null
        }
        startedAt = SystemClock.elapsedRealtime()
        main.postDelayed(expiration, SESSION_MILLIS)
        publishStatus()
        return true
    }

    fun stop() {
        reset()
        publishStatus()
    }

    fun checkExpiration() {
        isRunning()
    }

    fun inspectActiveNotifications(context: Context): Boolean {
        val service = listener ?: return false
        if (!isRunning() || snapshotInFlight || !hasNotificationAccess(context)) return false

        val sessionElapsed = SystemClock.elapsedRealtime() - checkNotNull(startedAt)
        val displayAtCapture = displayState(context)
        val requestGeneration = generation
        val postCountAtCapture = posts
        val removalCountAtCapture = removals
        val candidates = service.activeMapsNotifications(MAX_SNAPSHOT_NOTIFICATIONS + 1)
        val status = when {
            candidates == null -> "Active Maps snapshot unavailable."
            candidates.isEmpty() -> "Active Maps snapshot · No notifications from this profile."
            candidates.size > MAX_SNAPSHOT_NOTIFICATIONS -> "Active Maps snapshot · Sample limit exceeded."
            else -> "Inspecting active Maps notifications…"
        }
        activeSnapshot = MapsProbeSnapshot(status)
        if (candidates.isNullOrEmpty() || candidates.size > MAX_SNAPSHOT_NOTIFICATIONS) {
            publishStatus()
            return true
        }

        val sampleContext = context.applicationContext
        val sampleLocale = locale
        snapshotInFlight = true
        publishStatus()
        worker.execute {
            val observations = candidates.map { candidate ->
                MapsNotificationSample.inspect(
                    candidate.notification, sampleLocale, sessionElapsed, displayAtCapture, sameKey = null,
                    bitmapContext = sampleContext,
                )
            }
            main.post {
                snapshotInFlight = false
                if (isRunning() && requestGeneration == generation && activeSnapshot != null) {
                    if (hasNotificationAccess(sampleContext)) {
                        activeSnapshot = describeActiveSnapshot(
                            observations,
                            sessionElapsed,
                            changedDuringInspection = posts != postCountAtCapture || removals != removalCountAtCapture,
                        )
                    } else {
                        reset()
                    }
                }
                publishStatus()
            }
        }
        return true
    }

    fun dismissActiveSnapshot() {
        activeSnapshot = null
        publishStatus()
    }

    private fun reset() {
        generation++
        startedAt = null
        expired = false
        mapsVersion = null
        pending = null
        nextSampleAt = 0
        lastKey = null
        lastPost = null
        posts = 0
        removals = 0
        longestGap = 0
        samples.clear()
        activeSnapshot = null
        main.removeCallbacks(dispatch)
        main.removeCallbacks(expiration)
        main.removeCallbacks(publish)
    }

    private fun currentStatus(): MapsProbeStatus {
        val running = startedAt != null
        val text = when {
            listener == null -> "Waiting for Android to connect the notification listener."
            expired -> "The 15-minute probe ended and cleared its samples."
            !running -> "The notification listener is ready. Start the probe to inspect Maps notifications."
            else -> describeSamples()
        }
        return MapsProbeStatus(listener != null, running, text, snapshotInFlight, activeSnapshot)
    }

    private fun publishStatus() {
        mutableState.value = currentStatus()
    }

    private fun scheduleStatus() {
        if (!main.hasCallbacks(publish)) main.postDelayed(publish, SAMPLE_INTERVAL_MILLIS)
    }

    internal fun listenerConnected(service: MapsNotificationListener) {
        if (listener !== service) reset()
        listener = service
        publishStatus()
    }

    internal fun listenerDisconnected(service: MapsNotificationListener) {
        if (listener === service) {
            listener = null
            stop()
        }
    }

    internal fun posted(service: MapsNotificationListener, notification: StatusBarNotification) {
        if (listener !== service || !isRunning()) return
        val key = notification.key.takeIf { it.length <= MAX_NOTIFICATION_KEY_LENGTH } ?: return
        val now = SystemClock.elapsedRealtime()
        posts++
        lastPost?.let { longestGap = maxOf(longestGap, now - it) }
        lastPost = now
        pending = Post(generation, notification, now - checkNotNull(startedAt), displayState(service), key == lastKey)
        lastKey = key
        scheduleSample()
    }

    internal fun removed(service: MapsNotificationListener, key: String) {
        if (listener !== service || !isRunning() || key.length > MAX_NOTIFICATION_KEY_LENGTH) return
        removals++
        if (pending?.notification?.key == key) pending = null
        if (inFlight?.notification?.key == key) inFlightRemoved = true
        if (lastKey == key) lastKey = null
        scheduleStatus()
    }

    private fun isRunning(): Boolean {
        val started = startedAt ?: return false
        if (SystemClock.elapsedRealtime() - started < SESSION_MILLIS) return true
        reset()
        expired = true
        publishStatus()
        return false
    }

    private fun scheduleSample() {
        if (pending == null || inFlight != null || main.hasCallbacks(dispatch)) return
        main.postDelayed(dispatch, (nextSampleAt - SystemClock.elapsedRealtime()).coerceAtLeast(0))
    }

    private fun inspectPending() {
        if (!isRunning()) return
        val post = pending ?: return
        val sampleLocale = locale
        pending = null
        inFlight = post
        inFlightRemoved = false
        nextSampleAt = SystemClock.elapsedRealtime() + SAMPLE_INTERVAL_MILLIS
        worker.execute {
            val sample = MapsNotificationSample.inspect(
                post.notification.notification,
                sampleLocale,
                post.sessionElapsed,
                post.displayState,
                post.sameKey,
            )
            main.post {
                inFlight = null
                if (isRunning() && post.generation == generation && !inFlightRemoved) {
                    if (samples.size == MAX_SAMPLES) samples.removeFirst()
                    samples.addLast(sample)
                    scheduleStatus()
                }
                scheduleSample()
            }
        }
    }

    private fun displayState(context: Context): String {
        val power = context.getSystemService(PowerManager::class.java) ?: return "screen state unavailable"
        if (!power.isInteractive) return "screen off"
        val keyguard = context.getSystemService(KeyguardManager::class.java) ?: return "screen on"
        return if (keyguard.isKeyguardLocked) "screen locked" else "screen unlocked"
    }

    private fun describeActiveSnapshot(
        observations: List<MapsNotificationSample>,
        capturedAt: Long,
        changedDuringInspection: Boolean,
    ): MapsProbeSnapshot {
        val heading = buildString {
            appendLine("Maps snapshot at ${capturedAt / 1_000.0} s · ${observations.size} notifications")
            appendLine("Compare the icon and distance tokens with the next step shown in Maps.")
            if (changedDuringInspection) appendLine("Maps notifications changed during inspection.")
        }.trimEnd()
        return MapsProbeSnapshot(heading, observations)
    }

    private fun describeSamples(): String = buildString {
        val version = mapsVersion ?: "version unavailable"
        appendLine("Google Maps $version · ${locale.toLanguageTag()}")
        appendLine("$posts Maps posts · $removals removals · longest callback gap ${longestGap / 1_000.0} s")
        val latest = samples.lastOrNull()
        if (latest == null) {
            append("Waiting for a Google Maps notification after probe start.")
            return@buildString
        }

        appendLine()
        appendLine("Latest sample · ${latest.timeline}")
        latest.hints.forEach { appendLine(it) }
        latest.details.forEach { appendLine(it) }
        appendLine()
        appendLine("Maneuver and distance hints require comparison with the next step shown in Maps.")
        if (samples.size > 1) {
            appendLine("Earlier samples")
            samples.dropLast(1).asReversed().forEach { sample ->
                appendLine()
                appendLine(sample.timeline)
                sample.hints.forEach { appendLine(it) }
            }
        }
    }.trimEnd()
}
