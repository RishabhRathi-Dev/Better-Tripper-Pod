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
import android.content.pm.ServiceInfo
import android.os.IBinder
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import dev.bettertripperpod.PodBenchActivity
import dev.bettertripperpod.R
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow

/** Owns the bench connection independently of the Activity. Called on the main thread. */
internal object PodBenchSession {
    private val updates = MutableStateFlow<PodBenchTransport.State?>(null)
    val state = updates.asStateFlow()
    private var owner: PodBenchTransport? = null
    private var nextRequest = 0L
    private var request: Long? = null
    private var onFinished: (() -> Unit)? = null

    val inUse: Boolean get() = request != null

    fun transport(context: Context): PodBenchTransport {
        owner?.let { return it }
        val app = context.applicationContext
        return PodBenchTransport(
            app,
            render = ::publish,
            recordSample = { peer, maneuver -> PodHardwareEvidence.recordSample(app, peer, maneuver) },
            onPodRemembered = { peer ->
                val previous = PodHardwareEvidence.verifiedPeer(app)
                if (previous != null && previous != peer) PodHardwareService.forgetEvidence(app)
            },
        ).also { owner = it }
    }

    fun begin(context: Context, reconnect: Boolean = false) {
        if (inUse) return
        val id = ++nextRequest
        request = id
        try {
            ContextCompat.startForegroundService(context, PodBenchConnectionService.startIntent(context, id, reconnect))
        } catch (_: SecurityException) {
            startFailed(context, id)
        } catch (_: IllegalStateException) {
            startFailed(context, id)
        }
    }

    fun stop(context: Context) {
        release()
        transport(context).stop()
    }

    fun isCurrent(id: Long): Boolean = id == request

    fun observeFinish(listener: () -> Unit) {
        onFinished = listener
    }

    fun startFailed(context: Context, id: Long) {
        if (!isCurrent(id)) return
        release()
        transport(context).stop(context.getString(R.string.pod_bench_service_start_failed), PodBenchTransport.Phase.ERROR)
    }

    private fun publish(state: PodBenchTransport.State) {
        updates.value = state
        if (onFinished != null && (state.phase == PodBenchTransport.Phase.IDLE || state.phase == PodBenchTransport.Phase.ERROR)) {
            release()
        }
    }

    private fun release() {
        request = null
        val notify = onFinished
        onFinished = null
        notify?.invoke()
    }
}

/** Foreground lifecycle and notification for a user-started debug bench connection. */
internal class PodBenchConnectionService : Service() {
    private var activeRequest: Long? = null
    private var latestStartId = 0
    private val bluetooth = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            if (intent.action == BluetoothAdapter.ACTION_STATE_CHANGED && activeRequest != null) {
                PodBenchSession.transport(this@PodBenchConnectionService).refresh()
            }
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        ContextCompat.registerReceiver(
            this, bluetooth, IntentFilter(BluetoothAdapter.ACTION_STATE_CHANGED), ContextCompat.RECEIVER_EXPORTED,
        )
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        latestStartId = startId
        when (intent?.action) {
            START -> startBench(intent)
            STOP -> {
                PodBenchSession.stop(this)
                stopSelfResult(startId)
            }
            else -> if (activeRequest == null) stopSelfResult(startId)
        }
        return START_NOT_STICKY
    }

    private fun startBench(intent: Intent) {
        val id = intent.getLongExtra(REQUEST, 0)
        if (!PodBenchSession.isCurrent(id)) {
            if (activeRequest == null) stopSelfResult(latestStartId)
            return
        }
        if (activeRequest == id) return
        try {
            ServiceCompat.startForeground(this, NOTIFICATION_ID, notification(), ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE)
        } catch (_: SecurityException) {
            PodBenchSession.startFailed(this, id)
            stopSelfResult(latestStartId)
            return
        } catch (_: IllegalStateException) {
            PodBenchSession.startFailed(this, id)
            stopSelfResult(latestStartId)
            return
        }
        activeRequest = id
        PodBenchSession.observeFinish(::finish)
        val transport = PodBenchSession.transport(this)
        if (intent.getBooleanExtra(RECONNECT, false)) transport.reconnectRemembered() else transport.scan()
        if (!PodBenchSession.isCurrent(id)) return
        val phase = PodBenchSession.state.value?.phase
        if (phase == null || phase == PodBenchTransport.Phase.IDLE || phase == PodBenchTransport.Phase.ERROR) {
            PodBenchSession.stop(this)
        }
    }

    private fun finish() {
        activeRequest = null
        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        stopSelfResult(latestStartId)
    }

    override fun onDestroy() {
        unregisterReceiver(bluetooth)
        activeRequest?.takeIf(PodBenchSession::isCurrent)?.let { PodBenchSession.stop(this) }
        super.onDestroy()
    }

    private fun notification(): Notification {
        val manager = getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(NotificationChannel(
            CHANNEL, getString(R.string.pod_bench_service_title), NotificationManager.IMPORTANCE_LOW,
        ).apply {
            setSound(null, null)
            enableVibration(false)
        })
        val open = PendingIntent.getActivity(this, 0, Intent(this, PodBenchActivity::class.java).apply {
            addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP)
        }, PendingIntent.FLAG_IMMUTABLE)
        val stop = PendingIntent.getService(this, 0, Intent(this, PodBenchConnectionService::class.java).setAction(STOP),
            PendingIntent.FLAG_IMMUTABLE)
        return Notification.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_launcher)
            .setContentTitle(getString(R.string.pod_bench_service_title))
            .setContentText(getString(R.string.pod_bench_service_running))
            .setContentIntent(open)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .addAction(Notification.Action.Builder(null, getString(R.string.pod_bench_stop), stop).build())
            .build()
    }

    companion object {
        private const val START = "pod.bench.start"
        private const val STOP = "pod.bench.stop"
        private const val REQUEST = "pod.bench.request"
        private const val RECONNECT = "pod.bench.reconnect"
        private const val CHANNEL = "pod-bench-connection"
        private const val NOTIFICATION_ID = 72

        fun startIntent(context: Context, request: Long, reconnect: Boolean) =
            Intent(context, PodBenchConnectionService::class.java).setAction(START)
                .putExtra(REQUEST, request).putExtra(RECONNECT, reconnect)
    }
}
