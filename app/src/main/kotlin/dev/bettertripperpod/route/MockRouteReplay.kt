package dev.bettertripperpod.route

import android.app.AppOpsManager
import android.content.Context
import android.content.Intent
import android.os.Process
import android.provider.Settings
import androidx.annotation.MainThread
import dev.bettertripperpod.R
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow

internal enum class MockRouteMode(internal val asset: String) {
    Direct("gps-replay/sf-sunset-direct.json"),
    Reroute("gps-replay/sf-sunset-reroute.json"),
}

internal enum class MockRoutePhase {
    Idle, Starting, Preparing, Playing, Paused, Holding, Completed, Stopped, Failed,
}

internal data class MockRouteReplayState(
    val phase: MockRoutePhase = MockRoutePhase.Idle,
    val mode: MockRouteMode? = null,
    val secondsRemaining: Int = 0,
    val readyToOpenMaps: Boolean = false,
    val providers: Set<String> = emptySet(),
    val message: String? = null,
) {
    val running: Boolean
        get() = phase in activePhases

    companion object {
        private val activePhases = setOf(
            MockRoutePhase.Starting, MockRoutePhase.Preparing, MockRoutePhase.Playing,
            MockRoutePhase.Paused, MockRoutePhase.Holding,
        )
    }
}

internal object MockRouteReplay {
    const val destinationCoordinates = "37.750119,-122.506297"

    private val mutableState = MutableStateFlow(MockRouteReplayState())
    val state = mutableState.asStateFlow()

    @Suppress("DEPRECATION")
    fun hasMockAccess(context: Context): Boolean = context.getSystemService(AppOpsManager::class.java)
        ?.unsafeCheckOpNoThrow(AppOpsManager.OPSTR_MOCK_LOCATION, Process.myUid(), context.packageName) ==
        AppOpsManager.MODE_ALLOWED

    fun developerOptionsIntent(): Intent = Intent(Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS)

    @MainThread
    fun start(context: Context, mode: MockRouteMode): Boolean {
        if (state.value.running) return false
        if (!hasMockAccess(context)) {
            publish(MockRouteReplayState(MockRoutePhase.Failed, mode, message = context.getString(R.string.mock_route_access_missing)))
            return false
        }
        publish(MockRouteReplayState(MockRoutePhase.Starting, mode))
        val intent = MockRouteReplayService.command(context, MockRouteReplayService.START)
            .putExtra(MockRouteReplayService.MODE, mode.name)
        return try {
            context.startForegroundService(intent)
            true
        } catch (_: RuntimeException) {
            publish(MockRouteReplayState(MockRoutePhase.Failed, mode, message = context.getString(R.string.mock_route_start_failed)))
            false
        }
    }

    @MainThread
    fun beginDriving(context: Context): Boolean = state.value.readyToOpenMaps &&
        send(context, MockRouteReplayService.DRIVE)

    @MainThread
    fun setPaused(context: Context, paused: Boolean): Boolean = if (paused) {
        state.value.phase == MockRoutePhase.Playing && send(context, MockRouteReplayService.PAUSE)
    } else {
        state.value.phase == MockRoutePhase.Paused && send(context, MockRouteReplayService.RESUME)
    }

    @MainThread
    fun stop(context: Context): Boolean = send(context, MockRouteReplayService.STOP)

    fun hasPendingCleanup(context: Context): Boolean = MockRouteProviders.hasPendingCleanup(context)

    @MainThread
    internal fun publish(state: MockRouteReplayState) {
        mutableState.value = state
    }

    private fun send(context: Context, action: String): Boolean = try {
        context.startService(MockRouteReplayService.command(context, action)) != null
    } catch (_: RuntimeException) {
        false
    }
}
