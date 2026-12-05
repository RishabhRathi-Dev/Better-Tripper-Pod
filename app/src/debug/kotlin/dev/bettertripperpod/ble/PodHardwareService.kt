package dev.bettertripperpod.ble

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
import dev.bettertripperpod.R
import dev.bettertripperpod.core.maps.MapsTripState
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
)

/** Debug-only owner of the real remembered connection. Intents cannot carry BLE commands. */
internal class PodHardwareService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private lateinit var transport: PodBenchTransport
    private var connection = 0L
    private var attachedTrip: Long? = null
    private var permissionWatch: Job? = null
    private var startedBy: String? = null
    private var running = false
    private var closing = false

    private val bluetooth = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            if (intent.action == BluetoothAdapter.ACTION_STATE_CHANGED && running) transport.refresh()
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        transport = PodBenchTransport(
            this, ::onLinkState, mode = PodBenchTransport.Mode.MIRROR,
            mayMirror = { peer, maneuver ->
                running && attachedTrip != null && MapsProbe.hasNotificationAccess(this) &&
                    TargetMapsApproval.allows(this, maneuver) && PodHardwareEvidence.allows(this, peer, maneuver)
            },
        )
        ContextCompat.registerReceiver(
            this, bluetooth, IntentFilter(BluetoothAdapter.ACTION_STATE_CHANGED), ContextCompat.RECEIVER_EXPORTED,
        )
        scope.launch { MapsAttachment.state.collect(::updateGuidance) }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            STOP -> finishSession(userStop = true)
            STOP_PRESENCE -> if (startedBy == PRESENCE) finishSession()
            STOP_FOREGROUND -> if (startedBy == FOREGROUND) finishSession()
            ARM -> if (running) armTrip() else stopSelf(startId)
            PAUSE -> if (running) clearTrip(stopAttachment = true) else stopSelf(startId)
            START, FOREGROUND, PRESENCE -> startConnection(intent)
            else -> if (!running) stopSelf(startId)
        }
        return START_NOT_STICKY
    }

    private fun startConnection(intent: Intent) {
        if (running || closing) return
        if (PodBenchSession.inUse) {
            finishSession(R.string.pod_hardware_bench_in_use)
            return
        }
        val verifiedPeer = PodHardwareEvidence.verifiedPeer(this)
        if (!nearbyGranted(this) || verifiedPeer == null) {
            finishSession(R.string.pod_hardware_setup_needed)
            return
        }
        val eventPeer = if (intent.action == PRESENCE) validatePresence(intent) else null
        if ((intent.action == PRESENCE && eventPeer == null) ||
            (intent.action == FOREGROUND && !PodHardwareEvidence.foregroundEnabled(this))
        ) {
            finishSession()
            return
        }
        try {
            ServiceCompat.startForeground(this, NOTIFICATION_ID, notification(), ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE)
        } catch (_: SecurityException) {
            finishSession(R.string.pod_hardware_start_failed)
            return
        } catch (_: IllegalStateException) {
            finishSession(R.string.pod_hardware_start_failed)
            return
        }
        running = true
        startedBy = intent.action
        connection = ++nextConnection
        updates.value = PodHardwareState(active = true)
        if (!transport.startRemembered(connection, presentPeer = eventPeer, expectedPeer = verifiedPeer)) {
            finishSession(preserveLink = true)
        }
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

    private fun armTrip() {
        val maps = MapsAttachment.state.value
        val guidance = maps.guidance
        val peer = PodHardwareEvidence.verifiedPeer(this)
        if (!MapsProbe.hasNotificationAccess(this) || guidance == null || peer == null ||
            !TargetMapsApproval.allows(this, guidance.maneuver) || !PodHardwareEvidence.allows(this, peer, guidance.maneuver)
        ) {
            updates.value = updates.value.copy(status = R.string.pod_hardware_turn_needed)
            return
        }
        attachedTrip = maps.generation
        updates.value = updates.value.copy(mirrorArmed = attachedTrip != null, status = null)
        if (attachedTrip != null && permissionWatch == null) {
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
        transport.setMirrorGuidance(connection, maps.guidance, maps.deadlineMillis)
    }

    private fun clearTrip(stopAttachment: Boolean) {
        val wasArmed = attachedTrip != null
        attachedTrip = null
        permissionWatch?.cancel()
        permissionWatch = null
        if (connection > 0) transport.setMirrorGuidance(connection, null, null)
        updates.value = updates.value.copy(mirrorArmed = false)
        if (wasArmed && stopAttachment) MapsAttachment.stop()
    }

    private fun onNotificationAccessLost() {
        clearTrip(stopAttachment = true)
        updates.value = updates.value.copy(status = R.string.pod_hardware_access_lost)
    }

    private fun onLinkState(link: PodBenchTransport.State) {
        if (closing) return
        updates.value = updates.value.copy(link = link)
        if (running) {
            when (link.phase) {
                PodBenchTransport.Phase.IDLE -> finishSession(preserveLink = true)
                PodBenchTransport.Phase.ERROR -> finishSession(preserveLink = true)
                else -> Unit
            }
        }
    }

    private fun finishSession(status: Int? = null, userStop: Boolean = false, preserveLink: Boolean = false) {
        if (closing) return
        closing = true
        if (userStop) disarmAutomatic(this)
        val lastLink = updates.value.link.takeIf { preserveLink }
        running = false
        transport.stop()
        clearTrip(stopAttachment = true)
        updates.value = PodHardwareState(link = lastLink, status = status)
        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    override fun onDestroy() {
        unregisterReceiver(bluetooth)
        scope.cancel()
        if (!closing) {
            closing = true
            val wasArmed = attachedTrip != null
            attachedTrip = null
            transport.stop()
            if (wasArmed) MapsAttachment.stop()
            updates.value = PodHardwareState()
        }
        super.onDestroy()
    }

    private fun notification(): Notification {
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
        return Notification.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_launcher)
            .setContentTitle(getString(R.string.pod_hardware_title))
            .setContentText(getString(R.string.pod_hardware_running))
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setVisibility(Notification.VISIBILITY_PRIVATE)
            .addAction(Notification.Action.Builder(null, getString(R.string.pod_hardware_stop), stop).build())
            .build()
    }

    companion object {
        private const val CHANNEL = "parked-pod-session"
        private const val NOTIFICATION_ID = 61
        private const val START = "pod.start"
        private const val FOREGROUND = "pod.foreground"
        private const val PRESENCE = "pod.presence"
        private const val STOP = "pod.stop"
        private const val STOP_PRESENCE = "pod.stop-presence"
        private const val STOP_FOREGROUND = "pod.stop-foreground"
        private const val ARM = "pod.arm"
        private const val PAUSE = "pod.pause"
        private const val PRESENCE_TIME = "observedAt"
        private const val PRESENCE_PEER = "peer"
        private const val PRESENCE_ASSOCIATION = "associationId"
        private const val PRESENCE_EPOCH = "observationEpoch"
        private const val LEGACY_ASSOCIATION = -1
        private var nextConnection = 0L
        private val updates = MutableStateFlow(PodHardwareState())
        val state = updates.asStateFlow()

        fun nearbyGranted(context: Context): Boolean = PodBenchTransport.BLE_PERMISSIONS.all {
            ContextCompat.checkSelfPermission(context, it) == PackageManager.PERMISSION_GRANTED
        }

        fun start(context: Context) = requestStart(context, Intent(context, PodHardwareService::class.java).setAction(START))

        fun foreground(context: Context) {
            if (!state.value.active && !PodBenchSession.inUse && nearbyGranted(context) && PodHardwareEvidence.foregroundEnabled(context)) {
                requestStart(context, Intent(context, PodHardwareService::class.java).setAction(FOREGROUND))
            }
        }

        fun presence(context: Context, event: PodCompanionPresenceEvent) {
            if (!event.present || state.value.active || PodBenchSession.inUse || PodHardwareEvidence.presence(context) != event.association ||
                event.observationEpoch != PodCompanionPresence.observationEpoch
            ) return
            requestStart(context, Intent(context, PodHardwareService::class.java).setAction(PRESENCE)
                .putExtra(PRESENCE_TIME, event.elapsedRealtimeMillis)
                .putExtra(PRESENCE_PEER, event.association.address)
                .putExtra(PRESENCE_ASSOCIATION, event.association.id ?: LEGACY_ASSOCIATION)
                .putExtra(PRESENCE_EPOCH, event.observationEpoch))
        }

        fun stop(context: Context) {
            disarmAutomatic(context)
            if (state.value.active) command(context, STOP)
        }

        fun arm(context: Context) = command(context, ARM)
        fun pause(context: Context) = command(context, PAUSE)
        fun stopPresenceConnection(context: Context) = command(context, STOP_PRESENCE)
        fun stopForegroundConnection(context: Context) = command(context, STOP_FOREGROUND)

        fun forgetEvidence(context: Context) {
            val peer = PodHardwareEvidence.verifiedPeer(context)
            val association = PodHardwareEvidence.disarmPresence(context)
                ?: peer?.let { PodCompanionPresence.currentAssociation(context, it) }
            association?.let {
                PodCompanionPresence.stop(context, it)
                PodCompanionPresence.forget(context, it)
            }
            PodHardwareEvidence.clear(context)
            if (state.value.active) command(context, STOP)
        }

        private fun disarmAutomatic(context: Context) {
            PodHardwareEvidence.setForeground(context, false)
            PodHardwareEvidence.disarmPresence(context)?.let { PodCompanionPresence.stop(context, it) }
        }

        private fun requestStart(context: Context, intent: Intent) {
            try {
                ContextCompat.startForegroundService(context, intent)
            } catch (_: IllegalStateException) {
                updates.value = PodHardwareState(status = R.string.pod_hardware_start_failed)
            } catch (_: SecurityException) {
                updates.value = PodHardwareState(status = R.string.pod_hardware_start_failed)
            }
        }

        private fun command(context: Context, action: String) {
            if (state.value.active) context.startService(Intent(context, PodHardwareService::class.java).setAction(action))
        }
    }
}

internal class PodHardwarePresenceService : PodCompanionPresenceService() {
    override fun currentOptIn(): PodCompanionAssociation? = PodHardwareEvidence.presence(this)

    override fun onPodPresence(event: PodCompanionPresenceEvent) = PodHardwareService.presence(this, event)
}
