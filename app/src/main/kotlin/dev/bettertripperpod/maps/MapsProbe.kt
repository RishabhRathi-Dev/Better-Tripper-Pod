package dev.bettertripperpod.maps

import android.app.KeyguardManager
import android.app.Notification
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
import dev.bettertripperpod.integration.PodEnvironment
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

internal data class MapsProbeTimeline(
    val elapsedMillis: Long,
    val droppedCallbacks: Long,
    val events: List<MapsProbeCallback>,
)

internal data class MapsProbeCallback(
    val sequence: Long,
    val elapsedMillis: Long,
    val source: Int?,
    val screen: String,
    val category: String,
    val flags: Int,
    val sameWhenAsPreviousPost: Boolean?,
    val removalReason: Int?,
    val locus: Int?,
)

/** Diagnostic activation and listener events are owned by the Android main thread. */
internal object MapsProbe {
    private const val SESSION_MILLIS = 15 * 60 * 1_000L
    private const val SAMPLE_INTERVAL_MILLIS = 500L
    private const val MAX_NOTIFICATION_KEY_LENGTH = 512
    private const val MAX_SAMPLES = 8
    private const val MAX_SNAPSHOT_NOTIFICATIONS = 4
    private const val MAX_CALLBACKS = 64
    private const val MAX_SOURCES = 32
    private const val MAX_LOCUS_LENGTH = 128

    private val main = Handler(Looper.getMainLooper())
    private val worker = Executors.newSingleThreadExecutor()
    private val samples = ArrayDeque<MapsNotificationSample>(MAX_SAMPLES)
    private val callbacks = ArrayDeque<MapsProbeCallback>(MAX_CALLBACKS)
    private val sourcesByKey = mutableMapOf<String, CallbackSource>()
    private val loci = mutableMapOf<String, Int>()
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
    private var callbackSequence = 0L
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

    private class CallbackSource(val ordinal: Int) {
        var lastNotificationWhen: Long? = null
    }

    fun notificationAccessIntent(): Intent = Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)

    fun hasNotificationAccess(context: Context): Boolean =
        context.getSystemService(NotificationManager::class.java)
            ?.isNotificationListenerAccessGranted(ComponentName(context, MapsNotificationListener::class.java)) == true

    fun hasGuidanceAccess(context: Context): Boolean = if (PodEnvironment.isEmbedded()) {
        EmbeddedMapsRuntime.installed && EmbeddedMapsRuntime.source.sourceAvailable
    } else hasNotificationAccess(context)

    @Suppress("DEPRECATION")
    fun start(context: Context): Boolean {
        if (PodEnvironment.isEmbedded()) {
            reset()
            startedAt = SystemClock.elapsedRealtime()
            mapsVersion = EmbeddedMapsSource.PROFILE
            main.postDelayed(expiration, SESSION_MILLIS)
            publishStatus()
            return true
        }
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

    fun readTimeline(): MapsProbeTimeline? {
        if (PodEnvironment.isEmbedded()) {
            if (!isRunning()) return null
            return MapsProbeTimeline(SystemClock.elapsedRealtime() - checkNotNull(startedAt),
                callbackSequence - callbacks.size, callbacks.toList())
        }
        val service = listener ?: return null
        if (!canInspect(service)) return null
        return MapsProbeTimeline(
            elapsedMillis = SystemClock.elapsedRealtime() - checkNotNull(startedAt),
            droppedCallbacks = callbackSequence - callbacks.size,
            events = callbacks.toList(),
        )
    }

    fun inspectActiveNotifications(context: Context): Boolean {
        if (PodEnvironment.isEmbedded()) {
            if (!isRunning()) return false
            activeSnapshot = MapsProbeSnapshot(EmbeddedMapsRuntime.summary())
            publishStatus()
            return true
        }
        val service = listener ?: return false
        if (!canInspect(context) || snapshotInFlight) return false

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
        callbackSequence = 0
        callbacks.clear()
        sourcesByKey.clear()
        loci.clear()
        samples.clear()
        activeSnapshot = null
        main.removeCallbacks(dispatch)
        main.removeCallbacks(expiration)
        main.removeCallbacks(publish)
    }

    private fun currentStatus(): MapsProbeStatus {
        if (PodEnvironment.isEmbedded()) {
            return MapsProbeStatus(EmbeddedMapsRuntime.source.sourceAvailable, startedAt != null,
                if (startedAt != null) EmbeddedMapsRuntime.summary() else "Start the probe to inspect the in-process Maps source.",
                false, activeSnapshot)
        }
        val running = startedAt != null
        val text = when {
            listener == null -> "Waiting for Android to connect the notification listener."
            expired -> "The 15-minute probe ended and cleared its samples."
            !running -> "The notification listener is ready. Start the probe to inspect Maps notifications."
            else -> describeSamples()
        }
        return MapsProbeStatus(listener != null, running, text, snapshotInFlight, activeSnapshot)
    }

    internal fun embeddedPublication(reason: String) {
        if (!PodEnvironment.isEmbedded() || !isRunning()) return
        callbackSequence++
        if (callbacks.size >= MAX_CALLBACKS) callbacks.removeFirst()
        callbacks.addLast(MapsProbeCallback(callbackSequence, SystemClock.elapsedRealtime() - checkNotNull(startedAt),
            1, "in-process", reason, 0, null, null, null))
        publishStatus()
    }

    private fun publishStatus() {
        mutableState.value = currentStatus()
    }

    private fun scheduleStatus() {
        if (!main.hasCallbacks(publish)) main.postDelayed(publish, SAMPLE_INTERVAL_MILLIS)
    }

    internal fun listenerConnected(service: MapsNotificationListener) {
        if (PodEnvironment.isEmbedded()) return
        if (listener !== service) reset()
        listener = service
        publishStatus()
    }

    internal fun listenerDisconnected(service: MapsNotificationListener) {
        if (PodEnvironment.isEmbedded()) return
        if (listener === service) {
            listener = null
            stop()
        }
    }

    internal fun posted(service: MapsNotificationListener, notification: StatusBarNotification) {
        if (PodEnvironment.isEmbedded()) return
        if (listener !== service || !isRunning()) return
        val now = SystemClock.elapsedRealtime()
        val elapsed = now - checkNotNull(startedAt)
        val screen = displayState(service)
        recordCallback(notification, elapsed, screen)

        val key = notification.key.takeIf { it.length <= MAX_NOTIFICATION_KEY_LENGTH } ?: return
        posts++
        lastPost?.let { longestGap = maxOf(longestGap, now - it) }
        lastPost = now
        pending = Post(generation, notification, elapsed, screen, key == lastKey)
        lastKey = key
        scheduleSample()
    }

    internal fun removed(service: MapsNotificationListener, notification: StatusBarNotification, reason: Int) {
        if (PodEnvironment.isEmbedded()) return
        if (listener !== service || !isRunning()) return
        val elapsed = SystemClock.elapsedRealtime() - checkNotNull(startedAt)
        recordCallback(notification, elapsed, displayState(service), removalReason = reason)

        val key = notification.key.takeIf { it.length <= MAX_NOTIFICATION_KEY_LENGTH } ?: return
        removals++
        if (pending?.notification?.key == key) pending = null
        if (inFlight?.notification?.key == key) inFlightRemoved = true
        if (lastKey == key) lastKey = null
        scheduleStatus()
    }

    private fun recordCallback(
        sbn: StatusBarNotification,
        elapsedMillis: Long,
        screen: String,
        removalReason: Int? = null,
    ) {
        val source = callbackSource(sbn.key)
        val notification = sbn.notification
        val category = when (notification.category) {
            Notification.CATEGORY_NAVIGATION -> "navigation"
            Notification.CATEGORY_STATUS -> "status"
            Notification.CATEGORY_PROGRESS -> "progress"
            null -> "none"
            else -> "other"
        }
        // Compare the app-supplied time in memory for the probe and export only equality.
        val notificationWhen = notification.`when`.takeIf { removalReason == null && it > 0 }
        val previousWhen = source?.lastNotificationWhen
        val sameWhenAsPreviousPost = if (notificationWhen != null && previousWhen != null) {
            notificationWhen == previousWhen
        } else {
            null
        }
        if (source != null && removalReason == null) source.lastNotificationWhen = notificationWhen

        if (callbacks.size == MAX_CALLBACKS) callbacks.removeFirst()
        callbacks.addLast(
            MapsProbeCallback(
                sequence = ++callbackSequence,
                elapsedMillis = elapsedMillis,
                source = source?.ordinal,
                screen = screen,
                category = category,
                flags = notification.flags,
                sameWhenAsPreviousPost = sameWhenAsPreviousPost,
                removalReason = removalReason,
                locus = notification.locusId?.id?.let(::locusNumber),
            ),
        )
    }

    private fun callbackSource(key: String): CallbackSource? {
        if (key.length !in 1..MAX_NOTIFICATION_KEY_LENGTH) return null
        sourcesByKey[key]?.let { return it }
        if (sourcesByKey.size >= MAX_SOURCES) return null
        return CallbackSource(sourcesByKey.size + 1).also { sourcesByKey[key] = it }
    }

    private fun locusNumber(id: String): Int? {
        if (id.length !in 1..MAX_LOCUS_LENGTH) return null
        loci[id]?.let { return it }
        if (loci.size >= MAX_SOURCES) return null
        return (loci.size + 1).also { loci[id] = it }
    }

    private fun canInspect(context: Context): Boolean {
        if (!isRunning()) return false
        if (hasNotificationAccess(context)) return true
        stop()
        return false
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
