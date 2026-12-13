package dev.bettertripperpod.ble

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import dev.bettertripperpod.integration.PodService
import android.bluetooth.BluetoothAdapter
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.os.IBinder
import android.os.SystemClock
import androidx.activity.ComponentActivity
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import dev.bettertripperpod.PodBenchActivity
import dev.bettertripperpod.PodHardwareActivity
import dev.bettertripperpod.R
import dev.bettertripperpod.core.display.BearingQuality
import dev.bettertripperpod.core.display.CompassBearing
import dev.bettertripperpod.core.display.MountedBearing
import dev.bettertripperpod.core.model.GuidanceUnavailableReason
import dev.bettertripperpod.core.model.Maneuver
import dev.bettertripperpod.maps.MapsAttachment
import dev.bettertripperpod.maps.MapsPodGuidance
import dev.bettertripperpod.maps.MapsProbe
import dev.bettertripperpod.diagnostics.RideDiagnosticEvent
import dev.bettertripperpod.diagnostics.RideDiagnostics
import dev.bettertripperpod.diagnostics.PodOutputStatus
import dev.bettertripperpod.diagnostics.CompassSetupAction
import dev.bettertripperpod.diagnostics.CompassAttitudeDiagnostics
import dev.bettertripperpod.route.CompassFailure
import dev.bettertripperpod.route.ForegroundCourse
import dev.bettertripperpod.route.MountConfirmation
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

internal data class PodHardwareState(
    val active: Boolean = false,
    val mirrorArmed: Boolean = false,
    val link: PodBenchTransport.State? = null,
    val status: Int? = null,
    val benchAvailable: Boolean = false,
)

internal enum class PodCompassStatus {
    INACTIVE, WAITING_FOR_LINK, WAITING_FOR_MAPS, WAITING_FOR_COURSE, COURSE_AVAILABLE, LOCATION_UNAVAILABLE,
}

internal data class PodCompassState(
    val status: PodCompassStatus = PodCompassStatus.INACTIVE,
    val failure: CompassFailure? = null,
)

/** Single foreground lifecycle for the bench and Maps link. Intents cannot carry BLE commands. */
internal class PodHardwareService : PodService() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private lateinit var transport: PodBenchTransport
    private var connection = 0L
    private var attachedTrip: Long? = null
    private var lastOutputEvent: RideDiagnosticEvent.Output? = null
    private val displayPreferences by lazy { PodDisplayPreferences(this) }
    private val foregroundCourse by lazy { ForegroundCourse(this) }
    private var compassEnabledForSession = false
    private val compassSampling = CompassSamplingState()
    private val compassAttitude = CompassAttitudeDiagnostics()
    private var permissionWatch: Job? = null
    private var startedBy: String? = null
    private val running get() = startedBy != null
    private var foreground = false
    private var latestStartId = 0

    private val bluetooth = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            if (intent.action == BluetoothAdapter.ACTION_STATE_CHANGED && running) transport.refresh()
        }
    }

    private val phoneClock = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            if (running && (intent.action == Intent.ACTION_TIME_CHANGED || intent.action == Intent.ACTION_TIMEZONE_CHANGED)) {
                transport.requestClockSync(phoneTimeChanged = true)
            }
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        transport = PodBenchSession.transport(this)
        PodBenchSession.observeLink = ::onLinkState
        ContextCompat.registerReceiver(
            this, bluetooth, IntentFilter(BluetoothAdapter.ACTION_STATE_CHANGED), ContextCompat.RECEIVER_EXPORTED,
        )
        ContextCompat.registerReceiver(this, phoneClock, IntentFilter().apply {
            addAction(Intent.ACTION_TIME_CHANGED)
            addAction(Intent.ACTION_TIMEZONE_CHANGED)
        }, ContextCompat.RECEIVER_NOT_EXPORTED)
        scope.launch {
            MapsAttachment.podGuidance.collect {
                updateGuidance(it)
                refreshRideCompass()
            }
        }
        scope.launch { MapsAttachment.idleCompassAllowed.collect { refreshRideCompass() } }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        latestStartId = startId
        if (intent?.action == PRESENCE && !running && !showForeground(bench = false)) {
            stopSelfResult(startId)
            return START_NOT_STICKY
        }
        when (intent?.action) {
            STOP -> {
                requestGeneration++
                PodCompanionPresence.cancelAssociationRequest(notifyResult = true)
                automaticConnections.stopCurrentSession()
                finishSession()
                MapsAttachment.stop()
            }
            STOP_PRESENCE, STOP_FOREGROUND, PAUSE -> {
                if (intent.getLongExtra(REQUEST_GENERATION, -1) == requestGeneration) {
                    when (intent.action) {
                        STOP_PRESENCE -> if (startedBy == PRESENCE) finishSession()
                        STOP_FOREGROUND -> if (startedBy == FOREGROUND) finishSession()
                        PAUSE -> if (updates.value.active) clearTrip(stopAttachment = true)
                    }
                }
            }
            BENCH, START, FOREGROUND, PRESENCE -> {
                if (intent.getLongExtra(REQUEST_GENERATION, -1) == requestGeneration) {
                    if (intent.action == BENCH) startBench(intent.getBooleanExtra(BENCH_RECONNECT, false))
                    else startConnection(intent)
                }
            }
        }
        if (!running) {
            removeForeground()
            stopSelfResult(startId)
        }
        return START_NOT_STICKY
    }

    private fun startBench(reconnect: Boolean) {
        if (running) {
            if (reconnect && transport.handoffToBench() && running) {
                startedBy = BENCH
                stopRideCompass()
                clearTrip(stopAttachment = true)
                updates.value = updates.value.copy(status = null)
                refreshNotification()
            }
            return
        }
        if (!promote(BENCH)) {
            transport.stop(getString(R.string.pod_bench_service_start_failed), PodBenchTransport.Phase.ERROR)
            return
        }
        updates.value = PodHardwareState()
        transport.startBench(reconnect)
        val phase = PodBenchSession.state.value?.phase
        if (running && (phase == null || phase == PodBenchTransport.Phase.IDLE || phase == PodBenchTransport.Phase.ERROR)) {
            finishSession(linkClosed = true)
        }
    }

    private fun startConnection(intent: Intent) {
        val action = checkNotNull(intent.action)
        if (running && (action != START || startedBy != BENCH)) return
        val verifiedPeer = PodHardwareEvidence.verifiedPeer(this)
        if (!nearbyGranted(this) || verifiedPeer == null) {
            updates.value = updates.value.copy(status = R.string.pod_hardware_setup_needed)
            return
        }
        if (running) {
            handoffBench(verifiedPeer)
            return
        }
        val eventPeer = if (action == PRESENCE) validatePresence(intent) else null
        if ((action == PRESENCE && eventPeer == null) ||
            (action == FOREGROUND && !PodHardwareEvidence.foregroundEnabled(this))
        ) {
            return
        }
        if (!promote(action)) {
            updates.value = PodHardwareState(status = R.string.pod_hardware_start_failed)
            return
        }
        connection = ++nextConnection
        updates.value = PodHardwareState(active = true)
        transport.startRemembered(connection, presentPeer = eventPeer, expectedPeer = verifiedPeer,
            mayMirror = ::mayMirror, mayMirrorFollowing = ::mayMirrorFollowing)
    }

    private fun handoffBench(verifiedPeer: String): Boolean {
        if (startedBy != BENCH) return false
        val generation = ++nextConnection
        if (!transport.handoffToMirror(generation, verifiedPeer, ::mayMirror, ::mayMirrorFollowing)) {
            if (running) updates.value = updates.value.copy(status = R.string.pod_hardware_bench_in_use)
            return false
        }
        if (!running) return false
        connection = generation
        startedBy = START
        refreshNotification()
        return true
    }

    private fun mayMirror(peer: String, maneuver: Maneuver): Boolean =
        running && attachedTrip != null && attachedTrip == MapsAttachment.state.value.generation &&
            MapsProbe.hasGuidanceAccess(this) &&
            MapsAttachment.allowsPodGuidance(this, maneuver) && allowsCurrentSlot(peer, maneuver)

    private fun mayMirrorFollowing(peer: String, maneuver: Maneuver): Boolean =
        running && attachedTrip != null && attachedTrip == MapsAttachment.state.value.generation &&
            MapsProbe.hasGuidanceAccess(this) && MapsAttachment.allowsPodFollowing(maneuver) &&
            PodHardwareEvidence.allowsFollowing(this, peer, maneuver, useProtocolDefaults = MapsAttachment.isEmbedded)

    private fun allowsCurrentSlot(peer: String, maneuver: Maneuver): Boolean =
        PodHardwareEvidence.allows(this, peer, maneuver, useProtocolDefaults = MapsAttachment.isEmbedded)

    private fun promote(action: String): Boolean {
        if (!foreground && !showForeground(bench = action == BENCH)) return false
        startedBy = action
        activeService = this
        return true
    }

    private fun showForeground(bench: Boolean, withLocation: Boolean = false): Boolean {
        val type = ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE or
            (if (withLocation) ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION else 0)
        try {
            ServiceCompat.startForeground(this, NOTIFICATION_ID, notification(bench = bench), type)
        } catch (_: SecurityException) {
            return false
        } catch (_: IllegalStateException) {
            return false
        }
        foreground = true
        return true
    }

    private fun validatePresence(intent: Intent): String? {
        val selected = PodHardwareEvidence.presence(this) ?: return null
        val observed = intent.getLongExtra(PRESENCE_TIME, Long.MIN_VALUE)
        val associationId = intent.getIntExtra(PRESENCE_ASSOCIATION, Int.MIN_VALUE)
        val observationEpoch = intent.getLongExtra(PRESENCE_EPOCH, Long.MIN_VALUE)
        if (observed < 0 || SystemClock.elapsedRealtime() - observed !in 0..5_000 ||
            associationId != (selected.id ?: LEGACY_ASSOCIATION) || observationEpoch != PodCompanionPresence.observationEpoch ||
            selected != PodCompanionPresence.currentAssociation(this, selected.address) ||
            selected.address != intent.getStringExtra(PRESENCE_PEER)
        ) return null
        return selected.address
    }

    private fun armTrip(generation: Long) {
        val maps = MapsAttachment.state.value
        if (maps.generation != generation || updates.value.link?.phase != PodBenchTransport.Phase.READY ||
            !nearbyGranted(this) || !MapsProbe.hasGuidanceAccess(this) ||
            PodHardwareEvidence.verifiedPeer(this) == null
        ) {
            updates.value = updates.value.copy(status = R.string.pod_hardware_arm_unavailable)
            reportOutput(PodOutputStatus.ARM_REJECTED)
            return
        }
        attachedTrip = generation
        updates.value = updates.value.copy(mirrorArmed = true, status = null)
        reportOutput(PodOutputStatus.ARMED)
        if (permissionWatch == null) {
            permissionWatch = scope.launch {
                while (true) {
                    delay(1_000)
                    if (!MapsProbe.hasGuidanceAccess(this@PodHardwareService)) {
                        onNotificationAccessLost()
                        break
                    }
                }
            }
        }
        updateGuidance(MapsAttachment.podGuidance.value)
    }

    private fun updateGuidance(snapshot: MapsPodGuidance) {
        val maps = snapshot.trip
        val generation = attachedTrip ?: return
        if (!MapsProbe.hasGuidanceAccess(this)) return onNotificationAccessLost()
        if (maps.generation != generation) return clearTrip(stopAttachment = false)
        val status = updates.value.status
        val maneuver = maps.guidance?.maneuver
        val output = when {
            maps.unavailableReason == GuidanceUnavailableReason.PHONE_APPROVAL_REQUIRED -> PodOutputStatus.MAPS_APPROVAL_NEEDED
            maneuver == null -> PodOutputStatus.WAITING_FOR_CUE
            !MapsAttachment.allowsPodGuidance(this, maneuver) -> PodOutputStatus.MAPS_APPROVAL_NEEDED
            PodHardwareEvidence.verifiedPeer(this)?.let { allowsCurrentSlot(it, maneuver) } != true ->
                PodOutputStatus.POD_APPROVAL_NEEDED
            else -> PodOutputStatus.ELIGIBLE
        }
        reportOutput(output, maneuver)
        val nextStatus = if (output == PodOutputStatus.POD_APPROVAL_NEEDED) R.string.pod_hardware_turn_needed else
            status.takeUnless { it == R.string.pod_hardware_turn_needed }
        if (status != nextStatus) updates.value = updates.value.copy(status = nextStatus)
        val following = snapshot.pairedFollowing
        transport.setMirrorGuidance(connection, maps.guidance, maps.deadlineMillis,
            following = following?.maneuver,
            followingValidUntilMillis = following?.let { it.observedAtMillis + MapsPodGuidance.MAX_AGE_MILLIS },
            stillCurrent = { MapsAttachment.podGuidance.value == snapshot }, motion = snapshot.pairedMotion)
    }

    private fun readyForCompass(): Boolean = running && startedBy != BENCH &&
        updates.value.link?.phase == PodBenchTransport.Phase.READY

    private fun startRideCompass() {
        recordCompassSetup(this, CompassSetupAction.START_REQUESTED)
        if (!displayPreferences.idleCompass) return
        if (!readyForCompass()) {
            publishCompass(this, PodCompassStatus.WAITING_FOR_LINK)
            return
        }
        val wasConfirmed = foregroundCourse.authorized()
        val restored = restoreMountedCompassForConnection(
            connectionReady = readyForCompass(),
            connectionMode = updates.value.link?.mode,
            compassMode = displayPreferences.compassMode,
            idleCompassEnabled = displayPreferences.idleCompass,
            hasCalibration = displayPreferences.mountCalibration != null,
            confirm = foregroundCourse::confirmMount,
        )
        if (restored && !wasConfirmed) recordCompassSetup(this, CompassSetupAction.CALIBRATION_REUSED)
        compassPermissionFailure()?.let {
            publishCompass(this, PodCompassStatus.LOCATION_UNAVAILABLE, it)
            return
        }
        if (!compassEnabledForSession) {
            foregroundCourse.availabilityFailure()?.let {
                publishCompass(this, PodCompassStatus.LOCATION_UNAVAILABLE, it)
                return
            }
            if (!showForeground(bench = false, withLocation = foregroundCourse.requiresLocation())) {
                publishCompass(this, PodCompassStatus.LOCATION_UNAVAILABLE, CompassFailure.LOCATION_SERVICE_START_DENIED)
                return
            }
            compassEnabledForSession = true
            MapsAttachment.watchIdleCompass(this, true)
        }
        compassSampling.allowRetry()
        refreshRideCompass()
    }

    private fun mayShowIdleCompass(): Boolean =
        compassEnabledForSession && readyForCompass() && attachedTrip == null && MapsAttachment.state.value.generation == null &&
            MapsAttachment.idleCompassAllowed.value && MapsProbe.hasGuidanceAccess(this) &&
            displayPreferences.idleCompass &&
            foregroundCourse.authorized()

    private fun compassPermissionFailure(): CompassFailure? = compassSessionPermissionFailure(
        headingAuthorizationFailure = foregroundCourse.authorizationFailure(),
        embedded = dev.bettertripperpod.integration.PodEnvironment.isEmbedded(),
        guidanceAccess = MapsProbe.hasGuidanceAccess(this),
    )

    private fun refreshRideCompass() {
        if (!compassEnabledForSession) return
        if (!displayPreferences.idleCompass) {
            stopRideCompass()
            return
        }
        compassPermissionFailure()?.let {
            stopRideCompass(reason = it)
            return
        }
        if (!mayShowIdleCompass()) {
            suspendCompassSampling()
            if (!readyForCompass()) {
                publishCompass(this, PodCompassStatus.WAITING_FOR_LINK)
            } else {
                val blockedByRoute = attachedTrip != null || MapsAttachment.state.value.generation != null
                publishCompass(
                    this, PodCompassStatus.WAITING_FOR_MAPS,
                    if (blockedByRoute) CompassFailure.MAPS_ACTIVE else CompassFailure.MAPS_STATUS_UNAVAILABLE,
                )
            }
            return
        }
        if (compassSampling.requiresRetry) {
            publishCompass(this, PodCompassStatus.LOCATION_UNAVAILABLE, CompassFailure.ORIENTATION_UNAVAILABLE)
            return
        }
        if (!compassSampling.begin()) return
        val failure = foregroundCourse.startWithDiagnostics(::onCompassSample)
        if (failure == null) {
            publishCompass(this, PodCompassStatus.WAITING_FOR_COURSE, CompassFailure.WAITING_FOR_FIX)
        } else {
            compassSampling.terminatedBy(failure)
            compassSampling.stop()
            publishCompass(this, PodCompassStatus.LOCATION_UNAVAILABLE, failure)
        }
    }

    private fun onCompassSample(bearing: CompassBearing?, sampleFailure: CompassFailure?) {
        if (!mayShowIdleCompass()) {
            refreshRideCompass()
            return
        }
        if (bearing is MountedBearing) {
            compassAttitude.sample(bearing, SystemClock.elapsedRealtime())?.let { RideDiagnostics.record(this, it) }
        }
        val failure = when (bearing?.qualityAt(SystemClock.elapsedRealtime())) {
            BearingQuality.RELIABLE -> null
            BearingQuality.STALE -> CompassFailure.STALE_FIX
            BearingQuality.INVALID -> CompassFailure.INVALID_FIX
            BearingQuality.LOW_SPEED -> CompassFailure.LOW_SPEED
            BearingQuality.INACCURATE -> CompassFailure.INACCURATE_BEARING
            null -> sampleFailure ?: CompassFailure.WAITING_FOR_FIX
        }
        if (compassSampling.terminatedBy(failure)) {
            // All magnetic fallback registrations failed. Mark the retry barrier before
            // withdrawing output, which can synchronously publish another link update.
            suspendCompassSampling()
            publishCompass(this, PodCompassStatus.LOCATION_UNAVAILABLE, failure)
            return
        }
        val status = when (failure) {
            null -> PodCompassStatus.COURSE_AVAILABLE
            CompassFailure.LOCATION_DISABLED, CompassFailure.LOCATION_PERMISSION -> PodCompassStatus.LOCATION_UNAVAILABLE
            else -> PodCompassStatus.WAITING_FOR_COURSE
        }
        publishCompass(this, status, failure)
        transport.setForegroundCompass(connection, bearing.takeIf { failure == null }, ::mayShowIdleCompass)
    }

    private fun suspendCompassSampling() {
        if (!compassSampling.stop()) return
        compassAttitude.reset()
        foregroundCourse.stop()
        transport.setForegroundCompass(connection, null) { false }
    }

    private fun stopRideCompass(keepConnection: Boolean = true, reason: CompassFailure? = null) {
        val hadLocationType = compassEnabledForSession
        compassEnabledForSession = false
        suspendCompassSampling()
        compassSampling.allowRetry()
        foregroundCourse.revokeMountConfirmation()
        if (hadLocationType) {
            MapsAttachment.watchIdleCompass(this, false)
            if (keepConnection && running) showForeground(bench = startedBy == BENCH)
        }
        publishCompass(this, PodCompassStatus.INACTIVE, reason)
    }

    private fun clearTrip(stopAttachment: Boolean) {
        val wasArmed = attachedTrip != null
        attachedTrip = null
        permissionWatch?.cancel()
        permissionWatch = null
        if (connection > 0) transport.setMirrorGuidance(connection, null, null)
        updates.value = updates.value.copy(
            mirrorArmed = false,
            status = updates.value.status.takeUnless { it == R.string.pod_hardware_turn_needed },
        )
        if (wasArmed) reportOutput(PodOutputStatus.DISARMED)
        if (stopAttachment) MapsAttachment.stop()
    }

    private fun reportOutput(status: PodOutputStatus, maneuver: Maneuver? = null) {
        val event = RideDiagnosticEvent.Output(status, maneuver)
        if (event == lastOutputEvent) return
        lastOutputEvent = event
        RideDiagnostics.record(this, event)
    }

    private fun onNotificationAccessLost() {
        clearTrip(stopAttachment = true)
        updates.value = updates.value.copy(status = if (dev.bettertripperpod.integration.PodEnvironment.isEmbedded())
            R.string.maps_embedded_access_lost else R.string.pod_hardware_access_lost)
    }

    private fun onLinkState(link: PodBenchTransport.State) {
        if (!running) return
        // A retry stays in this same remembered-Pod session. Keep its mount assertion,
        // but suspend sampling/output until READY; the new link accepts only fresh samples.
        // Terminal or bench transitions revoke before readiness is published.
        retainMountedCompassForLink(link.phase, link.mode)
        val bench = link.mode == PodBenchTransport.Mode.BENCH
        when (link.phase) {
            PodBenchTransport.Phase.IDLE, PodBenchTransport.Phase.ERROR ->
                finishSession(linkClosed = true, lastLink = link.takeUnless { bench })
            else -> {
                updates.value = if (bench) {
                    PodHardwareState(
                        benchAvailable = link.canUseActiveConnection && PodHardwareEvidence.verifiedPeer(this) != null,
                        status = updates.value.status,
                    )
                } else {
                    updates.value.copy(
                        active = true,
                        link = link,
                        benchAvailable = false,
                        status = updates.value.status.takeUnless { startedBy == BENCH },
                    )
                }
                refreshRideCompass()
            }
        }
    }

    private fun finishSession(linkClosed: Boolean = false, lastLink: PodBenchTransport.State? = null) {
        if (!running) return
        startedBy = null
        activeService = null
        endPodSession(
            closeTransport = { if (!linkClosed) transport.stop() },
            stopCompass = { stopRideCompass(keepConnection = false) },
            clearGuidance = { clearTrip(stopAttachment = true) },
        )
        updates.value = PodHardwareState(link = lastLink)
        removeForeground()
        stopSelfResult(latestStartId)
    }

    private fun removeForeground() {
        if (!foreground) return
        foreground = false
        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
    }

    override fun onDestroy() {
        unregisterReceiver(bluetooth)
        unregisterReceiver(phoneClock)
        finishSession()
        PodBenchSession.observeLink = null
        scope.cancel()
        super.onDestroy()
    }

    private fun refreshNotification() {
        runCatching { getSystemService(NotificationManager::class.java).notify(NOTIFICATION_ID, notification(bench = startedBy == BENCH)) }
    }

    private fun notification(bench: Boolean): Notification {
        val manager = getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(NotificationChannel(
            CHANNEL, getString(R.string.pod_hardware_title), NotificationManager.IMPORTANCE_LOW,
        ).apply {
            setSound(null, null)
            enableVibration(false)
        })
        val stop = PendingIntent.getService(
            this, 0, Intent(this, PodHardwareService::class.java).setAction(STOP), PendingIntent.FLAG_IMMUTABLE,
        )
        val screen = if (bench) PodBenchActivity::class.java else PodHardwareActivity::class.java
        val open = PendingIntent.getActivity(this, 0, Intent(this, screen).apply {
            addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP)
        }, PendingIntent.FLAG_IMMUTABLE)
        return Notification.Builder(this, CHANNEL)
            .setSmallIcon(dev.bettertripperpod.integration.PodEnvironment.notificationIcon(this))
            .setContentTitle(getString(if (bench) R.string.pod_bench_service_title else R.string.pod_hardware_title))
            .setContentText(getString(if (bench) R.string.pod_bench_service_running else R.string.pod_hardware_running))
            .setContentIntent(open)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setVisibility(Notification.VISIBILITY_PRIVATE)
            .addAction(Notification.Action.Builder(null, getString(R.string.pod_hardware_stop), stop).build())
            .build()
    }

    companion object {
        private val CHANNEL get() = dev.bettertripperpod.integration.PodEnvironment.storageName("parked-pod-session")
        private val NOTIFICATION_ID get() = if (dev.bettertripperpod.integration.PodEnvironment.isEmbedded()) 0x42545001 else 61
        private const val BENCH = "pod.bench"
        private const val START = "pod.start"
        private const val FOREGROUND = "pod.foreground"
        private const val PRESENCE = "pod.presence"
        private const val STOP = "pod.stop"
        private const val STOP_PRESENCE = "pod.stop-presence"
        private const val STOP_FOREGROUND = "pod.stop-foreground"
        private const val PAUSE = "pod.pause"
        private const val BENCH_RECONNECT = "reconnect"
        private const val REQUEST_GENERATION = "requestGeneration"
        private const val PRESENCE_TIME = "observedAt"
        private const val PRESENCE_PEER = "peer"
        private const val PRESENCE_ASSOCIATION = "associationId"
        private const val PRESENCE_EPOCH = "observationEpoch"
        private const val LEGACY_ASSOCIATION = -1
        private var nextConnection = 0L
        private var requestGeneration = 0L
        private var activeService: PodHardwareService? = null
        private val automaticConnections = PodAutomaticConnectionPolicy()
        private val updates = MutableStateFlow(PodHardwareState())
        val state = updates.asStateFlow()

        fun nearbyGranted(context: Context): Boolean = PodBenchTransport.BLE_PERMISSIONS.all {
            ContextCompat.checkSelfPermission(context, it) == PackageManager.PERMISSION_GRANTED
        }

        fun start(context: Context) {
            automaticConnections.explicitConnect()
            requestStart(context, Intent(context, PodHardwareService::class.java).setAction(START))
        }

        internal fun newForegroundSession() = automaticConnections.newForegroundSession()
        internal fun foregroundPreferenceEnabled(context: Context) {
            automaticConnections.foregroundPreferenceEnabled()
            foreground(context)
        }

        /** Called from the visible bench before leaving it, so its sample can be withdrawn during handoff. */
        fun useConnectedBench(context: Context): Boolean {
            val service = activeService ?: return false
            val peer = PodHardwareEvidence.verifiedPeer(context) ?: return false
            return nearbyGranted(context) && service.handoffBench(peer)
        }

        fun startBench(context: Context, reconnect: Boolean) =
            requestStart(context, Intent(context, PodHardwareService::class.java).setAction(BENCH).putExtra(BENCH_RECONNECT, reconnect))

        fun foreground(context: Context) {
            if (activeService == null && automaticConnections.mayStartForeground() && nearbyGranted(context) && PodHardwareEvidence.foregroundEnabled(context)) {
                requestStart(context, Intent(context, PodHardwareService::class.java).setAction(FOREGROUND))
            }
        }

        fun presence(context: Context, event: PodCompanionPresenceEvent) {
            if (!nearbyGranted(context) || PodHardwareEvidence.presence(context) != event.association ||
                event.observationEpoch != PodCompanionPresence.observationEpoch ||
                event.elapsedRealtimeMillis < 0 || SystemClock.elapsedRealtime() - event.elapsedRealtimeMillis !in 0..5_000
            ) return
            if (!automaticConnections.acceptPresence(event.present) || activeService != null) return
            requestStart(context, Intent(context, PodHardwareService::class.java).setAction(PRESENCE)
                .putExtra(PRESENCE_TIME, event.elapsedRealtimeMillis)
                .putExtra(PRESENCE_PEER, event.association.address)
                .putExtra(PRESENCE_ASSOCIATION, event.association.id ?: LEGACY_ASSOCIATION)
                .putExtra(PRESENCE_EPOCH, event.observationEpoch))
        }

        fun stop(context: Context) {
            requestGeneration++
            PodCompanionPresence.cancelAssociationRequest(notifyResult = true)
            automaticConnections.stopCurrentSession()
            val service = activeService
            if (service != null) service.finishSession() else MapsAttachment.stop()
        }

        fun syncClock(controls: ComponentActivity): Boolean {
            if (!controls.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) return false
            val service = activeService ?: return false
            return service.startedBy != BENCH && service.transport.requestClockSync()
        }

        fun prepareAssociation(context: Context) {
            requestGeneration++ // A previously enqueued connection start cannot race the picker.
            PodBenchSession.transport(context).beginAssociationSetup()
        }

        fun finishAssociation(context: Context) {
            PodBenchSession.transport(context).endAssociationSetup()
        }

        fun arm(generation: Long) {
            activeService?.armTrip(generation)
        }
        fun pause(context: Context) = command(context, PAUSE)
        fun retryRememberedNow() = activeService?.transport?.retryRememberedNow()
        private val compassUpdates = MutableStateFlow(PodCompassState())
        val compassState = compassUpdates.asStateFlow()

        fun startRideCompass(controls: ComponentActivity) {
            if (!controls.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) return
            val service = activeService
            if (service == null) {
                recordCompassSetup(controls, CompassSetupAction.START_REQUESTED)
                publishCompass(controls, PodCompassStatus.WAITING_FOR_LINK)
            } else service.startRideCompass()
        }

        fun confirmMountedCompass(controls: ComponentActivity): Boolean {
            val service = activeService
            val accepted = confirmMountedCompassForConnection(
                controlsResumed = controls.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED),
                connectionReady = service?.readyForCompass() == true,
                mode = service?.displayPreferences?.compassMode,
                idleCompassEnabled = service?.displayPreferences?.idleCompass == true,
                confirm = { service?.foregroundCourse?.confirmMount() == true },
                revoke = MountConfirmation::revoke,
                start = { service?.startRideCompass() },
            )
            recordCompassSetup(controls, if (accepted) CompassSetupAction.CONFIRMATION_ACCEPTED else CompassSetupAction.CONFIRMATION_DENIED)
            return accepted
        }

        fun stopRideCompass(context: Context) {
            recordCompassSetup(context, CompassSetupAction.STOP_REQUESTED)
            MountConfirmation.revoke()
            val service = activeService
            if (service == null) publishCompass(context, PodCompassStatus.INACTIVE)
            else service.stopRideCompass()
        }

        fun recordCompassStatus(context: Context) {
            val current = compassUpdates.value
            RideDiagnostics.record(context, RideDiagnosticEvent.Compass(current.status, current.failure))
        }

        fun recordCompassSetup(context: Context, action: CompassSetupAction) {
            val preferences = activeService?.displayPreferences ?: PodDisplayPreferences(context)
            val calibration = preferences.mountCalibration
            RideDiagnostics.record(context, RideDiagnosticEvent.CompassSetup(action, preferences.compassMode,
                preferences.idleCompass, calibration != null, MountConfirmation.allows(calibration)))
        }

        private fun publishCompass(context: Context, status: PodCompassStatus, reason: CompassFailure? = null) {
            val current = PodCompassState(status, reason)
            if (compassUpdates.value == current) return
            compassUpdates.value = current
            recordCompassStatus(context)
        }
        fun stopPresenceConnection(context: Context) = command(context, STOP_PRESENCE)
        fun stopForegroundConnection(context: Context) = command(context, STOP_FOREGROUND)

        fun forgetEvidence(context: Context, stopSession: Boolean = true) {
            PodCompanionPresence.cancelAssociationRequest(notifyResult = true)
            val peer = PodHardwareEvidence.verifiedPeer(context)
            val association = PodHardwareEvidence.disarmPresence(context)
                ?: peer?.let { PodCompanionPresence.currentAssociation(context, it) }
            association?.let {
                PodCompanionPresence.stop(context, it)
                PodCompanionPresence.forget(context, it)
            }
            PodHardwareEvidence.clear(context)
            if (stopSession) {
                requestGeneration++
                activeService?.finishSession()
            }
        }

        private fun requestStart(context: Context, intent: Intent) {
            intent.putExtra(REQUEST_GENERATION, requestGeneration)
            try {
                if (intent.action == PRESENCE) ContextCompat.startForegroundService(context, intent) else context.startService(intent)
            } catch (_: IllegalStateException) {
                startFailed(context, intent.action)
            } catch (_: SecurityException) {
                startFailed(context, intent.action)
            }
        }

        private fun startFailed(context: Context, action: String?) {
            if (action == BENCH && activeService == null) {
                PodBenchSession.transport(context).stop(
                    context.getString(R.string.pod_bench_service_start_failed), PodBenchTransport.Phase.ERROR,
                )
            } else {
                updates.value = updates.value.copy(status = R.string.pod_hardware_start_failed)
            }
        }

        private fun command(context: Context, action: String) {
            if (activeService != null) {
                context.startService(Intent(context, PodHardwareService::class.java).setAction(action)
                    .putExtra(REQUEST_GENERATION, requestGeneration))
            }
        }
    }
}

internal class PodHardwarePresenceService : PodCompanionPresenceService() {
    override fun currentOptIn(): PodCompanionAssociation? = PodHardwareEvidence.presence(this)

    override fun onPodPresence(event: PodCompanionPresenceEvent) = PodHardwareService.presence(this, event)
}
