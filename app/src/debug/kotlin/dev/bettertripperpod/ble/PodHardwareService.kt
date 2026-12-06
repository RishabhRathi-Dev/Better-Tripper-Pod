package dev.bettertripperpod.ble

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.bluetooth.BluetoothAdapter
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.os.IBinder
import android.os.SystemClock
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import dev.bettertripperpod.PodBenchActivity
import dev.bettertripperpod.PodHardwareActivity
import dev.bettertripperpod.R
import dev.bettertripperpod.core.display.MovingBearing
import dev.bettertripperpod.core.maps.MapsTripState
import dev.bettertripperpod.core.model.Maneuver
import dev.bettertripperpod.maps.MapsAttachment
import dev.bettertripperpod.maps.MapsProbe
import dev.bettertripperpod.maps.TargetMapsApproval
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

/** Single foreground lifecycle for the debug bench and Maps link. Intents cannot carry BLE commands. */
internal class PodHardwareService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private lateinit var transport: PodBenchTransport
    private var connection = 0L
    private var attachedTrip: Long? = null
    private val displayPreferences by lazy { PodDisplayPreferences(this) }
    private var compassOwner: Any? = null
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

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        transport = PodBenchSession.transport(this)
        PodBenchSession.observeLink = ::onLinkState
        ContextCompat.registerReceiver(
            this, bluetooth, IntentFilter(BluetoothAdapter.ACTION_STATE_CHANGED), ContextCompat.RECEIVER_EXPORTED,
        )
        scope.launch { MapsAttachment.state.collect(::updateGuidance) }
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
                disarmAutomatic(this)
                finishSession()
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
        transport.startRemembered(connection, presentPeer = eventPeer, expectedPeer = verifiedPeer, mayMirror = ::mayMirror)
    }

    private fun handoffBench(verifiedPeer: String): Boolean {
        if (startedBy != BENCH) return false
        val generation = ++nextConnection
        if (!transport.handoffToMirror(generation, verifiedPeer, ::mayMirror)) {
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
            MapsProbe.hasNotificationAccess(this) &&
            TargetMapsApproval.allows(this, maneuver) && PodHardwareEvidence.allows(this, peer, maneuver)

    private fun promote(action: String): Boolean {
        if (!foreground && !showForeground(bench = action == BENCH)) return false
        startedBy = action
        activeService = this
        return true
    }

    private fun showForeground(bench: Boolean): Boolean {
        try {
            ServiceCompat.startForeground(
                this, NOTIFICATION_ID, notification(bench = bench),
                ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE,
            )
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
            !nearbyGranted(this) || !MapsProbe.hasNotificationAccess(this) ||
            PodHardwareEvidence.verifiedPeer(this) == null
        ) {
            updates.value = updates.value.copy(status = R.string.pod_hardware_arm_unavailable)
            return
        }
        attachedTrip = generation
        updates.value = updates.value.copy(mirrorArmed = true, status = null)
        if (permissionWatch == null) {
            permissionWatch = scope.launch {
                while (true) {
                    delay(1_000)
                    if (!MapsProbe.hasNotificationAccess(this@PodHardwareService)) {
                        onNotificationAccessLost()
                        break
                    }
                }
            }
        }
        updateGuidance(maps)
    }

    private fun updateGuidance(maps: MapsTripState) {
        val generation = attachedTrip ?: return
        if (!MapsProbe.hasNotificationAccess(this)) return onNotificationAccessLost()
        if (maps.generation != generation) return clearTrip(stopAttachment = false)
        val status = updates.value.status
        val needsApproval = maps.guidance?.let { guidance ->
            PodHardwareEvidence.verifiedPeer(this)?.let { mayMirror(it, guidance.maneuver) } != true
        } == true
        val nextStatus = if (needsApproval) R.string.pod_hardware_turn_needed else
            status.takeUnless { it == R.string.pod_hardware_turn_needed }
        if (status != nextStatus) updates.value = updates.value.copy(status = nextStatus)
        transport.setMirrorGuidance(connection, maps.guidance, maps.deadlineMillis)
    }

    private fun setForegroundCompass(owner: Any, bearing: MovingBearing?) {
        if (bearing == null || !mayShowIdleCompass()) {
            if (compassOwner === owner) {
                compassOwner = null
                transport.setForegroundCompass(connection, null) { false }
            }
            return
        }
        compassOwner = owner
        transport.setForegroundCompass(connection, bearing) {
            compassOwner === owner && mayShowIdleCompass()
        }
    }

    private fun mayShowIdleCompass(): Boolean =
        running && attachedTrip == null && MapsAttachment.state.value.generation == null &&
            MapsAttachment.idleCompassAllowed.value && MapsProbe.hasNotificationAccess(this) &&
            displayPreferences.idleCompass &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED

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
        if (wasArmed && stopAttachment) MapsAttachment.stop()
    }

    private fun onNotificationAccessLost() {
        clearTrip(stopAttachment = true)
        updates.value = updates.value.copy(status = R.string.pod_hardware_access_lost)
    }

    private fun onLinkState(link: PodBenchTransport.State) {
        if (!running) return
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
            }
        }
    }

    private fun finishSession(linkClosed: Boolean = false, lastLink: PodBenchTransport.State? = null) {
        if (!running) return
        startedBy = null
        activeService = null
        compassOwner = null
        if (!linkClosed) transport.stop()
        clearTrip(stopAttachment = true)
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
            .setSmallIcon(R.drawable.ic_launcher)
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
        private const val CHANNEL = "parked-pod-session"
        private const val NOTIFICATION_ID = 61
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
        private val updates = MutableStateFlow(PodHardwareState())
        val state = updates.asStateFlow()

        fun nearbyGranted(context: Context): Boolean = PodBenchTransport.BLE_PERMISSIONS.all {
            ContextCompat.checkSelfPermission(context, it) == PackageManager.PERMISSION_GRANTED
        }

        fun start(context: Context) = requestStart(context, Intent(context, PodHardwareService::class.java).setAction(START))

        /** Called from the visible bench before leaving it, so its sample can be withdrawn during handoff. */
        fun useConnectedBench(context: Context): Boolean {
            val service = activeService ?: return false
            val peer = PodHardwareEvidence.verifiedPeer(context) ?: return false
            return nearbyGranted(context) && service.handoffBench(peer)
        }

        fun startBench(context: Context, reconnect: Boolean) =
            requestStart(context, Intent(context, PodHardwareService::class.java).setAction(BENCH).putExtra(BENCH_RECONNECT, reconnect))

        fun foreground(context: Context) {
            if (activeService == null && nearbyGranted(context) && PodHardwareEvidence.foregroundEnabled(context)) {
                requestStart(context, Intent(context, PodHardwareService::class.java).setAction(FOREGROUND))
            }
        }

        fun presence(context: Context, event: PodCompanionPresenceEvent) {
            if (!event.present || activeService != null || !nearbyGranted(context) || PodHardwareEvidence.presence(context) != event.association ||
                event.observationEpoch != PodCompanionPresence.observationEpoch
            ) return
            requestStart(context, Intent(context, PodHardwareService::class.java).setAction(PRESENCE)
                .putExtra(PRESENCE_TIME, event.elapsedRealtimeMillis)
                .putExtra(PRESENCE_PEER, event.association.address)
                .putExtra(PRESENCE_ASSOCIATION, event.association.id ?: LEGACY_ASSOCIATION)
                .putExtra(PRESENCE_EPOCH, event.observationEpoch))
        }

        fun stop(context: Context) {
            requestGeneration++
            disarmAutomatic(context)
            activeService?.finishSession()
        }

        fun arm(generation: Long) {
            activeService?.armTrip(generation)
        }
        fun pause(context: Context) = command(context, PAUSE)
        fun offerForegroundCompass(owner: Any, bearing: MovingBearing?) = activeService?.setForegroundCompass(owner, bearing)
        fun stopPresenceConnection(context: Context) = command(context, STOP_PRESENCE)
        fun stopForegroundConnection(context: Context) = command(context, STOP_FOREGROUND)

        fun forgetEvidence(context: Context, stopSession: Boolean = true) {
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

        private fun disarmAutomatic(context: Context) {
            PodHardwareEvidence.setForeground(context, false)
            PodHardwareEvidence.disarmPresence(context)?.let { PodCompanionPresence.stop(context, it) }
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
