package dev.bettertripperpod

import android.content.ActivityNotFoundException
import android.content.Intent
import android.os.Bundle
import android.os.SystemClock
import android.provider.Settings
import android.widget.Toast
import dev.bettertripperpod.integration.PodComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import dev.bettertripperpod.core.model.GuidanceReading
import dev.bettertripperpod.maps.MAPS_PACKAGE
import dev.bettertripperpod.maps.MapsLaunchResult
import dev.bettertripperpod.maps.MapsLauncher
import dev.bettertripperpod.maps.MapsProbe
import dev.bettertripperpod.maps.MapsTravelMode
import dev.bettertripperpod.route.DebugRoutePlayback
import dev.bettertripperpod.route.MockRouteMode
import dev.bettertripperpod.route.MockRoutePhase
import dev.bettertripperpod.route.MockRouteReplay
import dev.bettertripperpod.ui.AppScreen
import dev.bettertripperpod.ui.AppTheme
import kotlinx.coroutines.delay

class RouteTestActivity : PodComponentActivity() {
    private var mockAccess by mutableStateOf(false)
    private var notificationAccess by mutableStateOf(false)
    private var mapsInstalled by mutableStateOf(false)
    private var developerOptionsEnabled by mutableStateOf(false)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            AppTheme {
                var gpsSelected by rememberSaveable { mutableStateOf(false) }
                // Keep the simulation's saveable timeline alive when switching tabs.
                val sectionState = rememberSaveableStateHolder()
                AppScreen(title = stringResource(R.string.route_test_title), onBack = ::finish) {
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        FilterChip(
                            selected = !gpsSelected,
                            onClick = { gpsSelected = false },
                            label = { Text(stringResource(R.string.route_test_simulation_tab)) },
                        )
                        FilterChip(
                            selected = gpsSelected,
                            onClick = { gpsSelected = true },
                            label = { Text(stringResource(R.string.route_test_gps_tab)) },
                        )
                    }
                    sectionState.SaveableStateProvider(gpsSelected) {
                        if (gpsSelected) GpsReplay() else RouteSimulation()
                    }
                }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        mockAccess = MockRouteReplay.hasMockAccess(this)
        notificationAccess = MapsProbe.hasGuidanceAccess(this)
        mapsInstalled = dev.bettertripperpod.integration.PodEnvironment.isEmbedded() ||
            packageManager.getLaunchIntentForPackage(MAPS_PACKAGE) != null
        developerOptionsEnabled = Settings.Global.getInt(contentResolver, Settings.Global.DEVELOPMENT_SETTINGS_ENABLED, 0) != 0
        MapsProbe.checkExpiration()
    }

    @Composable
    private fun GpsReplay() {
        val replay by MockRouteReplay.state.collectAsStateWithLifecycle()
        val probe by MapsProbe.state.collectAsStateWithLifecycle()
        val embeddedAvailable by dev.bettertripperpod.maps.MapsAttachment.embeddedSourceAvailable.collectAsStateWithLifecycle()
        val guidanceAccess = if (dev.bettertripperpod.integration.PodEnvironment.isEmbedded()) embeddedAvailable else notificationAccess
        var mapsOpened by rememberSaveable { mutableStateOf(false) }
        Text(stringResource(R.string.route_gps_description))
        Text(
            stringResource(
                when {
                    mockAccess -> R.string.route_gps_mock_ready
                    developerOptionsEnabled -> R.string.route_gps_mock_setup
                    else -> R.string.route_gps_enable_developer_options
                },
            ),
        )
        OutlinedButton(
            onClick = {
                openSettings(
                    if (developerOptionsEnabled || mockAccess) MockRouteReplay.developerOptionsIntent()
                    else Intent(Settings.ACTION_DEVICE_INFO_SETTINGS),
                )
            },
            enabled = !replay.running,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Text(
                stringResource(
                    if (developerOptionsEnabled || mockAccess) R.string.route_gps_developer_options
                    else R.string.route_gps_about_phone,
                ),
            )
        }
        if (dev.bettertripperpod.integration.PodEnvironment.isEmbedded() && !guidanceAccess) {
            Text(stringResource(R.string.maps_embedded_waiting))
        } else if (!dev.bettertripperpod.integration.PodEnvironment.isEmbedded() && (!notificationAccess || !probe.listenerConnected)) {
            Text(stringResource(R.string.route_gps_notification_setup))
            OutlinedButton(
                onClick = { openSettings(MapsProbe.notificationAccessIntent()) },
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text(stringResource(R.string.maps_notification_access))
            }
        }
        if (!mapsInstalled) Text(stringResource(R.string.route_gps_maps_unavailable))
        if (!replay.running && MockRouteReplay.hasPendingCleanup(this)) {
            Text(stringResource(R.string.route_gps_cleanup_pending))
            OutlinedButton(
                onClick = { MockRouteReplay.stop(this@RouteTestActivity) },
                enabled = mockAccess,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text(stringResource(R.string.route_gps_cleanup))
            }
        } else if (!replay.running) {
            val ready = mockAccess && guidanceAccess && (dev.bettertripperpod.integration.PodEnvironment.isEmbedded() || probe.listenerConnected) && mapsInstalled
            Button(
                onClick = {
                    mapsOpened = false
                    startReplay(MockRouteMode.Direct)
                },
                enabled = ready,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text(stringResource(R.string.route_gps_direct))
            }
            OutlinedButton(
                onClick = {
                    mapsOpened = false
                    startReplay(MockRouteMode.Reroute)
                },
                enabled = ready,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text(stringResource(R.string.route_gps_detour))
            }
        } else {
            if (replay.readyToOpenMaps) {
                Text(stringResource(R.string.route_gps_confirm_directions))
                Button(
                    onClick = { if (openMaps()) mapsOpened = true },
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(stringResource(R.string.route_gps_open_maps))
                }
                OutlinedButton(
                    onClick = { MockRouteReplay.beginDriving(this@RouteTestActivity) },
                    enabled = mapsOpened,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(stringResource(R.string.route_gps_begin))
                }
            }
            if (replay.phase == MockRoutePhase.Playing || replay.phase == MockRoutePhase.Paused) {
                val paused = replay.phase == MockRoutePhase.Paused
                OutlinedButton(
                    onClick = { MockRouteReplay.setPaused(this@RouteTestActivity, !paused) },
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(stringResource(if (paused) R.string.route_test_resume else R.string.route_gps_pause))
                }
            }
            OutlinedButton(
                onClick = { MockRouteReplay.stop(this@RouteTestActivity) },
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text(stringResource(R.string.route_gps_stop))
            }
        }
        val phaseText = stringResource(
            when (replay.phase) {
                MockRoutePhase.Idle -> R.string.route_gps_idle
                MockRoutePhase.Starting -> R.string.route_gps_starting
                MockRoutePhase.Preparing -> R.string.route_gps_preparing
                MockRoutePhase.Playing -> R.string.route_gps_playing
                MockRoutePhase.Paused -> R.string.route_gps_paused
                MockRoutePhase.Holding -> R.string.route_gps_holding
                MockRoutePhase.Completed -> R.string.route_gps_completed
                MockRoutePhase.Stopped -> R.string.route_gps_stopped
                MockRoutePhase.Failed -> R.string.route_gps_failed
            },
        )
        TestStatus {
            Text(
                if (replay.secondsRemaining > 0) {
                    stringResource(R.string.route_gps_status_countdown, phaseText, replay.secondsRemaining)
                } else {
                    phaseText
                },
                style = MaterialTheme.typography.titleMedium,
            )
            if (replay.providers.isNotEmpty()) {
                Text(stringResource(R.string.route_gps_providers, replay.providers.sorted().joinToString()))
            }
            replay.message?.let { Text(it) }
        }
        if (probe.running) {
            OutlinedButton(
                onClick = {
                    startActivity(Intent(this@RouteTestActivity, MapsProbeActivity::class.java))
                },
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text(stringResource(R.string.route_gps_open_probe))
            }
        }
        HorizontalDivider()
        SectionTitle(stringResource(R.string.route_gps_checkpoints))
        Text(stringResource(R.string.route_gps_steps))
        Text(stringResource(R.string.route_gps_restore))
        Text(stringResource(R.string.route_gps_attribution), style = MaterialTheme.typography.bodySmall)
    }

    private fun startReplay(mode: MockRouteMode) {
        if (!MapsProbe.start(this)) {
            showMessage(R.string.maps_probe_wait)
        } else if (!MockRouteReplay.start(this, mode)) {
            showMessage(R.string.route_gps_start_error)
        }
    }

    private fun openMaps(): Boolean {
        val result = MapsLauncher.launch(this, MockRouteReplay.destinationCoordinates, MapsTravelMode.Driving)
        if (result == MapsLaunchResult.Opened) return true
        showMessage(R.string.route_gps_maps_unavailable)
        return false
    }

    private fun openSettings(intent: Intent) {
        try {
            startActivity(intent)
        } catch (_: ActivityNotFoundException) {
            showMessage(R.string.route_gps_settings_unavailable)
        } catch (_: SecurityException) {
            showMessage(R.string.route_gps_settings_unavailable)
        }
    }

    private fun showMessage(resource: Int) {
        Toast.makeText(this, resource, Toast.LENGTH_LONG).show()
    }
}

@Composable
private fun RouteSimulation() {
    var position by rememberSaveable { mutableLongStateOf(0L) }
    var startedAt by rememberSaveable { mutableLongStateOf(-1L) }
    var now by remember { mutableLongStateOf(SystemClock.elapsedRealtime()) }
    var showPlan by rememberSaveable { mutableStateOf(false) }
    val elapsed = position + if (startedAt >= 0) (now - startedAt).coerceAtLeast(0) else 0L
    val frame = DebugRoutePlayback.frameAt(elapsed)
    val playing = startedAt >= 0 && !frame.finished
    val lifecycle = LocalLifecycleOwner.current.lifecycle

    LaunchedEffect(startedAt, lifecycle) {
        if (startedAt < 0) return@LaunchedEffect
        lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            // Elapsed time still advances while hidden; only visible UI needs polling.
            do {
                now = SystemClock.elapsedRealtime()
                if (position + now - startedAt >= DebugRoutePlayback.durationMillis) {
                    position = DebugRoutePlayback.durationMillis
                    startedAt = -1L
                    break
                }
                delay(150)
            } while (true)
        }
    }

    SectionTitle(stringResource(R.string.route_sim_checkpoint, frame.stepNumber, frame.stepCount, frame.step.title))
    ManeuverCard(
        title = stringResource(R.string.route_sim_guidance),
        guidance = frame.mirror.guidance,
        unavailable = stringResource(R.string.route_sim_mirror_cleared),
    )
    LinearProgressIndicator(
        progress = { frame.elapsedMillis.toFloat() / DebugRoutePlayback.durationMillis },
        modifier = Modifier.fillMaxWidth(),
    )
    if (frame.finished) Text(stringResource(R.string.route_sim_finished))
    Button(
        onClick = {
            now = SystemClock.elapsedRealtime()
            if (playing) {
                position = DebugRoutePlayback.frameAt(position + now - startedAt).elapsedMillis
                startedAt = -1L
            } else {
                if (frame.finished) position = 0L
                startedAt = now
            }
        },
        modifier = Modifier.fillMaxWidth(),
    ) {
        Text(
            stringResource(
                when {
                    playing -> R.string.route_test_pause
                    frame.finished -> R.string.route_test_run_again
                    elapsed > 0 -> R.string.route_test_resume
                    else -> R.string.route_test_run
                },
            ),
        )
    }
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        OutlinedButton(
            onClick = {
                startedAt = -1L
                position = frame.stepStartMillis + frame.step.durationMillis
            },
            enabled = !frame.finished,
            modifier = Modifier.weight(1f),
        ) {
            Text(stringResource(R.string.route_test_next))
        }
        OutlinedButton(
            onClick = {
                startedAt = -1L
                position = 0L
            },
            enabled = elapsed > 0 || playing,
            modifier = Modifier.weight(1f),
        ) {
            Text(stringResource(R.string.route_test_reset))
        }
    }
    TestStatus {
        Text(frame.step.detail)
        frame.mirror.generation?.let { attachment ->
            Text(stringResource(R.string.route_sim_mirror_attachment, attachment))
        }
        if (frame.mirror.guidance != null) Text(stringResource(R.string.route_sim_mirror_active))
        val step = frame.step
        step.tripNumber?.let { trip ->
            Text(
                step.source?.let { stringResource(R.string.route_sim_trip_source, trip, it) }
                    ?: stringResource(R.string.route_sim_trip_no_source, trip),
            )
        }
        step.stepDistance?.let { Text(stringResource(R.string.route_sim_step_distance, it)) }
        step.tripDistance?.let { Text(stringResource(R.string.route_sim_trip_distance, it)) }
        when (val reading = step.reading) {
            is GuidanceReading.Available -> Text(stringResource(
                R.string.route_sim_parsed,
                maneuverLabel(reading.guidance.maneuver),
                reading.guidance.distanceMeters,
            ))
            is GuidanceReading.Unavailable -> Text(
                stringResource(R.string.route_sim_unavailable, reading.reason.name.replace('_', ' ')),
            )
            null -> Unit
        }
    }
    Text(stringResource(R.string.route_sim_description), style = MaterialTheme.typography.bodyMedium)
    OutlinedButton(onClick = { showPlan = !showPlan }, modifier = Modifier.fillMaxWidth()) {
        Text(stringResource(if (showPlan) R.string.route_test_hide_plan else R.string.route_test_show_plan))
    }
    if (showPlan) {
        DebugRoutePlayback.steps.forEachIndexed { index, step ->
            Text(stringResource(R.string.route_sim_plan_item, index + 1, step.title))
        }
    }
}

@Composable
private fun TestStatus(content: @Composable () -> Unit) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.medium,
        color = MaterialTheme.colorScheme.surfaceContainer,
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            content()
        }
    }
}
