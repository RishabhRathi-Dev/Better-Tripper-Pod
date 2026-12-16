package dev.bettertripperpod.route

import android.app.AppOpsManager
import android.content.Context
import android.content.Intent
import android.os.Process
import android.provider.Settings
import androidx.annotation.MainThread
import dev.bettertripperpod.R
import dev.bettertripperpod.maps.MapsAttachment
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow

internal enum class MockRouteMode(internal val asset: String) {
    Direct("gps-replay/sf-sunset-direct.json"),
    Reroute("gps-replay/sf-sunset-reroute.json"),
}

internal enum class MockRoutePhase {
    Idle, Starting, Preparing, Playing, Paused, Holding, Completed, Stopped, Failed,
}

// A replay changes the location seen by this same Maps process. It must never
// take over a live or paused trip, or consume a watch armed before the test.
internal fun canPrepareReplay(mapsIdle: Boolean, tripAttached: Boolean, watchingNextTrip: Boolean): Boolean =
    mapsIdle && !tripAttached && !watchingNextTrip

internal data class MockRouteReplayState(
    val phase: MockRoutePhase = MockRoutePhase.Idle,
    val mode: MockRouteMode? = null,
    val secondsRemaining: Int = 0,
    val readyToOpenMaps: Boolean = false,
    val mapsOpened: Boolean = false,
    val providers: Set<String> = emptySet(),
    val message: String? = null,
) {
    val readyToDrive: Boolean get() = readyToOpenMaps && mapsOpened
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
    fun canPrepare(): Boolean = canPrepareReplay(
        mapsIdle = MapsAttachment.idleCompassAllowed.value,
        tripAttached = MapsAttachment.state.value.generation != null,
        watchingNextTrip = MapsAttachment.watchingNextTrip.value,
    )

    @MainThread
    fun start(context: Context, mode: MockRouteMode): Boolean {
        if (state.value.running) return false
        if (!canPrepare()) {
            publish(MockRouteReplayState(MockRoutePhase.Failed, mode, message = context.getString(R.string.mock_route_navigation_busy)))
            return false
        }
        if (!hasMockAccess(context)) {
            publish(MockRouteReplayState(MockRoutePhase.Failed, mode, message = context.getString(R.string.mock_route_access_missing)))
            return false
        }
        publish(MockRouteReplayState(MockRoutePhase.Starting, mode))
        val intent = MockRouteReplayService.command(context, MockRouteReplayService.START)
            .putExtra(MockRouteReplayService.MODE, mode.name)
        return try {
            checkNotNull(context.startForegroundService(intent))
            true
        } catch (_: RuntimeException) {
            publish(MockRouteReplayState(MockRoutePhase.Failed, mode, message = context.getString(R.string.mock_route_start_failed)))
            false
        }
    }

    // Opening the route may replace the controls activity in the same Maps task.
    // Keep this gate on the running replay, never across a new replay or process.
    @MainThread
    fun recordMapOpened() {
        val current = state.value
        if (current.readyToOpenMaps) publish(current.copy(mapsOpened = true))
    }

    @MainThread
    fun beginDriving(context: Context): Boolean = state.value.readyToDrive &&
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
