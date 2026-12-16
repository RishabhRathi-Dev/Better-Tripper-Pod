package dev.bettertripperpod.route

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import dev.bettertripperpod.integration.PodService
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import android.os.SystemClock
import androidx.annotation.StringRes
import dev.bettertripperpod.RouteTestActivity
import dev.bettertripperpod.R
import dev.bettertripperpod.maps.MapsProbe
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal class MockRouteReplayService : PodService() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val providers by lazy { MockRouteProviders(this) }
    private var replay: Job? = null
    private var driveAt: Long? = null
    private var pausedAt: Long? = null
    private var pausedMillis = 0L
    private var foreground = false
    private var wakeLock: PowerManager.WakeLock? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            START -> {
                val mode = MockRouteMode.entries.firstOrNull { it.name == intent.getStringExtra(MODE) }
                if (mode != null && replay == null && MockRouteReplay.state.value.phase == MockRoutePhase.Starting) {
                    startReplay(mode)
                }
            }
            DRIVE -> if (MockRouteReplay.state.value.readyToDrive && driveAt == null) {
                driveAt = SystemClock.elapsedRealtime() + MAPS_WARMUP_MS
                MockRouteReplay.publish(MockRouteReplay.state.value.copy(readyToOpenMaps = false))
            }
            PAUSE -> if (MockRouteReplay.state.value.phase == MockRoutePhase.Playing && pausedAt == null) {
                pausedAt = SystemClock.elapsedRealtime()
            }
            RESUME -> resumeMotion(SystemClock.elapsedRealtime())
            STOP -> finish(MockRoutePhase.Stopped)
        }
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        if (replay != null) finish(MockRoutePhase.Stopped, stopService = false)
        scope.cancel()
        super.onDestroy()
    }

    private fun startReplay(mode: MockRouteMode) {
        driveAt = null
        pausedAt = null
        pausedMillis = 0L
        try {
            val notification = notification()
            if (Build.VERSION.SDK_INT >= 34) {
                startForeground(NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
            } else {
                startForeground(NOTIFICATION_ID, notification)
            }
            foreground = true
            wakeLock = checkNotNull(getSystemService(PowerManager::class.java))
                .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "BetterTripperPod:mockRoute")
                .apply {
                    setReferenceCounted(false)
                    acquire(MAX_SESSION_MS)
                }
        } catch (_: RuntimeException) {
            finish(MockRoutePhase.Failed, R.string.mock_route_start_failed)
            return
        }
        replay = scope.launch(start = CoroutineStart.LAZY) {
            val route = try {
                withContext(Dispatchers.IO) { MockRoutePath.load(assets, mode) }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                finish(MockRoutePhase.Failed, R.string.mock_route_path_failed)
                return@launch
            }

            try {
                runRoute(mode, route)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: SecurityException) {
                finish(MockRoutePhase.Failed, R.string.mock_route_access_missing)
            } catch (_: RuntimeException) {
                finish(MockRoutePhase.Failed, R.string.mock_route_provider_failed)
            }
        }
        replay?.start()
    }

    private suspend fun runRoute(mode: MockRouteMode, route: MockRoutePath) {
        // Route loading suspends on IO. Recheck before replacing any providers,
        // then allow Maps to navigate the test route after the rider opens it.
        if (!MockRouteReplay.canPrepare()) {
            finish(MockRoutePhase.Failed, R.string.mock_route_navigation_busy)
            return
        }
        if (!providers.locationEnabled) {
            finish(MockRoutePhase.Failed, R.string.mock_route_location_disabled)
            return
        }
        checkMockAccess()
        providers.enable()
        MapsProbe.start()
        val started = SystemClock.elapsedRealtime()
        val driveMillis = (route.lengthMeters * 1_000 / DRIVING_SPEED_MPS).toLong()
        while (true) {
            checkMockAccess()
            val now = SystemClock.elapsedRealtime()
            if (now - started >= MAX_SESSION_MS) {
                finish(MockRoutePhase.Stopped, R.string.mock_route_session_expired)
                return
            }
            val movingAt = driveAt
            val pauseStart = pausedAt
            if (pauseStart != null && now - pauseStart >= PAUSE_LIMIT_MS) resumeMotion(now)
            val pause = pausedAt
            val stage = when {
                movingAt == null && now - started >= ORIGIN_WAIT_MS -> {
                    finish(MockRoutePhase.Stopped, R.string.mock_route_maps_timeout)
                    return
                }
                movingAt == null -> Tick(MockRoutePhase.Preparing, started + ORIGIN_WAIT_MS - now)
                now < movingAt -> Tick(MockRoutePhase.Preparing, movingAt - now)
                pause != null -> {
                    val distance = (pause - movingAt - pausedMillis).coerceAtLeast(0) * DRIVING_SPEED_MPS / 1_000
                    Tick(MockRoutePhase.Paused, pause + PAUSE_LIMIT_MS - now, distance.toDouble())
                }
                now - movingAt - pausedMillis < driveMillis -> {
                    val travel = now - movingAt - pausedMillis
                    val distance = travel * DRIVING_SPEED_MPS / 1_000
                    Tick(MockRoutePhase.Playing, driveMillis - travel, distance.toDouble(), DRIVING_SPEED_MPS)
                }
                now - movingAt - pausedMillis - driveMillis < DESTINATION_HOLD_MS -> {
                    val left = movingAt + pausedMillis + driveMillis + DESTINATION_HOLD_MS - now
                    Tick(MockRoutePhase.Holding, left, route.lengthMeters)
                }
                else -> {
                    finish(MockRoutePhase.Completed)
                    return
                }
            }
            providers.inject(route.sample(stage.distance), stage.speed)
            MockRouteReplay.publish(
                MockRouteReplay.state.value.copy(
                    phase = stage.phase,
                    mode = mode,
                    secondsRemaining = ((stage.remainingMillis + 999) / 1_000).toInt(),
                    readyToOpenMaps = movingAt == null,
                    providers = providers.activeProviders,
                ),
            )
            delay(FIX_INTERVAL_MS)
        }
    }

    private fun checkMockAccess() {
        if (!MockRouteReplay.hasMockAccess(this)) throw SecurityException()
    }

    private fun resumeMotion(now: Long) {
        val pause = pausedAt ?: return
        pausedMillis += now - pause
        pausedAt = null
    }

    private fun finish(phase: MockRoutePhase, @StringRes message: Int = 0, stopService: Boolean = true) {
        replay?.cancel()
        replay = null
        val recovered = providers.cleanup()
        wakeLock?.takeIf { it.isHeld }?.release()
        wakeLock = null
        if (foreground) stopForeground(STOP_FOREGROUND_REMOVE)
        foreground = false
        val text = when {
            !recovered -> getString(R.string.mock_route_cleanup_failed)
            message != 0 -> getString(message)
            else -> null
        }
        MockRouteReplay.publish(
            MockRouteReplayState(if (recovered) phase else MockRoutePhase.Failed, MockRouteReplay.state.value.mode, message = text),
        )
        if (stopService) stopSelf()
    }

    private fun notification(): Notification {
        val manager = checkNotNull(getSystemService(NotificationManager::class.java))
        manager.createNotificationChannel(
            NotificationChannel(
                NOTIFICATION_CHANNEL,
                getString(R.string.mock_route_notification_channel),
                NotificationManager.IMPORTANCE_LOW,
            ).apply { setSound(null, null) },
        )
        val stop = PendingIntent.getService(this, 0, command(this, STOP), PendingIntent.FLAG_IMMUTABLE)
        val app = PendingIntent.getActivity(this, 0, Intent(this, RouteTestActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        return Notification.Builder(this, NOTIFICATION_CHANNEL)
            .setSmallIcon(android.R.drawable.ic_menu_mylocation)
            .setContentTitle(getString(R.string.mock_route_notification_title))
            .setContentIntent(app)
            .setOngoing(true)
            .setForegroundServiceBehavior(Notification.FOREGROUND_SERVICE_IMMEDIATE)
            .addAction(Notification.Action.Builder(null, getString(R.string.mock_route_notification_stop), stop).build())
            .build()
    }

    private data class Tick(
        val phase: MockRoutePhase,
        val remainingMillis: Long,
        val distance: Double = 0.0,
        val speed: Float = 0f,
    )

    companion object {
        const val START = "dev.bettertripperpod.route.START"
        const val DRIVE = "dev.bettertripperpod.route.DRIVE"
        const val PAUSE = "dev.bettertripperpod.route.PAUSE"
        const val RESUME = "dev.bettertripperpod.route.RESUME"
        const val STOP = "dev.bettertripperpod.route.STOP"
        const val MODE = "mode"

        private val NOTIFICATION_CHANNEL get() = dev.bettertripperpod.integration.PodEnvironment.storageName("debug_mock_route")
        private const val NOTIFICATION_ID = 0x42545002
        private const val FIX_INTERVAL_MS = 1_000L
        private const val ORIGIN_WAIT_MS = 90_000L
        private const val MAPS_WARMUP_MS = 5_000L
        private const val PAUSE_LIMIT_MS = 90_000L
        private const val DESTINATION_HOLD_MS = 45_000L
        private const val MAX_SESSION_MS = 12 * 60 * 1_000L
        private const val DRIVING_SPEED_MPS = 10f

        fun command(context: Context, action: String): Intent =
            Intent(context, MockRouteReplayService::class.java).setAction(action)
    }
}
