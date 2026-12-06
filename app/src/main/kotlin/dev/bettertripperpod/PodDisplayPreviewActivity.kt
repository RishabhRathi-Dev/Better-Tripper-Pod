package dev.bettertripperpod

import android.Manifest
import android.os.Bundle
import android.os.SystemClock
import dev.bettertripperpod.integration.PodComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringArrayResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.bettertripperpod.core.display.DisplayRoute
import dev.bettertripperpod.core.display.MovingBearing
import dev.bettertripperpod.core.display.PodAppearancePreference
import dev.bettertripperpod.core.display.PodDisplayPolicy
import dev.bettertripperpod.core.display.PodDisplayState
import dev.bettertripperpod.core.model.Guidance
import dev.bettertripperpod.core.model.Maneuver
import dev.bettertripperpod.core.protocol.ExpandedManeuver
import dev.bettertripperpod.core.protocol.PodAppearance
import dev.bettertripperpod.core.protocol.PodCodec
import dev.bettertripperpod.core.protocol.PodCommand
import dev.bettertripperpod.maps.MapsAttachment
import dev.bettertripperpod.route.ForegroundCourse
import dev.bettertripperpod.ui.AppScreen
import dev.bettertripperpod.ui.AppTheme
import kotlin.math.roundToInt

class PodDisplayPreviewActivity : PodComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            AppTheme {
                AppScreen(title = stringResource(R.string.pod_display_preview_title), onBack = ::finish) {
                    PreviewControls()
                }
            }
        }
    }
}

@Composable
private fun PreviewControls() {
    var symbols by rememberSaveable { mutableStateOf(false) }
    var preference by rememberSaveable { mutableStateOf(PodAppearancePreference.FOLLOW_APP) }
    val appearance = preference.resolve(MaterialTheme.colorScheme.background.luminance() < 0.5f)
    val stateHolder = rememberSaveableStateHolder()
    Text(stringResource(R.string.pod_display_preview_description))
    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        FilterChip(
            selected = !symbols,
            onClick = { symbols = false },
            label = { Text(stringResource(R.string.pod_preview_display_states)) },
        )
        FilterChip(
            selected = symbols,
            onClick = { symbols = true },
            label = { Text(stringResource(R.string.pod_preview_symbols)) },
        )
    }
    val appearanceNames = stringArrayResource(R.array.pod_preview_appearance_options)
    PreviewMenu(
        stringResource(R.string.pod_preview_appearance), preference, PodAppearancePreference.entries,
        name = { appearanceNames[it.ordinal] }, onSelect = { preference = it },
    )
    stateHolder.SaveableStateProvider(symbols) {
        if (symbols) ExpandedSymbolPreview(appearance) else DisplayStatePreview(appearance)
    }
}

private enum class Scenario(@param:StringRes val title: Int) {
    MOVING(R.string.pod_preview_moving),
    STATIONARY(R.string.pod_preview_stationary),
    INACCURATE(R.string.pod_preview_inaccurate),
    STALE(R.string.pod_preview_stale),
    MISSING(R.string.pod_preview_missing),
    TURN(R.string.pod_preview_turn),
    STOPOVER(R.string.pod_preview_stopover),
    DISCONNECTED(R.string.pod_preview_disconnected),
}

@Composable
private fun DisplayStatePreview(appearance: PodAppearance) {
    var scenario by rememberSaveable { mutableStateOf(Scenario.MOVING) }
    var degrees by rememberSaveable { mutableIntStateOf(135) }
    var compassEnabled by rememberSaveable { mutableStateOf(false) }
    var locationAuthorized by rememberSaveable { mutableStateOf(false) }
    var usePhoneGps by remember { mutableStateOf(false) }
    var gpsActive by remember { mutableStateOf(false) }
    var sample by remember { mutableStateOf<MovingBearing?>(null) }
    val context = LocalContext.current
    val course = remember(context) { ForegroundCourse(context, followCompassPreference = false) }
    val maps by MapsAttachment.state.collectAsStateWithLifecycle()
    val eligible = usePhoneGps && compassEnabled && scenario == Scenario.MOVING && maps.generation == null
    val requestGps = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        usePhoneGps = course.authorized()
    }
    val policy = remember { PodDisplayPolicy() }
    var display by remember { mutableStateOf<PodDisplayState>(PodDisplayState.NativeClock) }

    LifecycleResumeEffect(eligible) {
        gpsActive = eligible && course.start { sample = it }
        onPauseOrDispose {
            course.stop()
            gpsActive = false
            sample = null
        }
    }

    LaunchedEffect(scenario, degrees, compassEnabled, locationAuthorized, appearance, usePhoneGps, gpsActive, sample) {
        val now = SystemClock.elapsedRealtime()
        val route = when (scenario) {
            Scenario.TURN -> DisplayRoute.Navigating(Guidance(Maneuver.LEFT, 167), now)
            Scenario.STOPOVER -> DisplayRoute.Pending
            else -> DisplayRoute.Idle
        }
        val bearing = if (usePhoneGps) sample else when (scenario) {
            Scenario.MISSING -> null
            Scenario.STATIONARY -> MovingBearing(degrees.toDouble(), 0.0, 5.0, now)
            Scenario.INACCURATE -> MovingBearing(degrees.toDouble(), 8.0, 35.0, now)
            Scenario.STALE -> MovingBearing(degrees.toDouble(), 8.0, 5.0, now - 3_000)
            else -> MovingBearing(degrees.toDouble(), 8.0, 5.0, now)
        }
        val authorized = if (usePhoneGps) gpsActive else locationAuthorized
        display = policy.select(scenario != Scenario.DISCONNECTED, route, compassEnabled, authorized, bearing, appearance, now)
    }

    PreviewMenu(
        stringResource(R.string.pod_preview_scenario), scenario, Scenario.entries,
        name = { stringResource(it.title) }, onSelect = { scenario = it },
    )
    FilterChip(
        selected = compassEnabled,
        onClick = { compassEnabled = !compassEnabled },
        label = { Text(stringResource(R.string.pod_preview_enable_compass)) },
    )
    FilterChip(
        selected = usePhoneGps,
        onClick = {
            when {
                usePhoneGps -> usePhoneGps = false
                course.authorized() -> usePhoneGps = true
                else -> requestGps.launch(arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION))
            }
        },
        label = { Text(stringResource(R.string.pod_preview_use_gps)) },
    )
    if (usePhoneGps) {
        Text(stringResource(if (gpsActive) R.string.pod_preview_gps_on else R.string.pod_preview_gps_idle))
    } else {
        FilterChip(
            selected = locationAuthorized,
            onClick = { locationAuthorized = !locationAuthorized },
            label = { Text(stringResource(R.string.pod_preview_simulate_access)) },
        )
        Text(stringResource(R.string.pod_preview_bearing, degrees))
        Slider(value = degrees.toFloat(), onValueChange = { degrees = it.roundToInt() }, valueRange = 0f..359f)
    }
    val sectors = stringArrayResource(R.array.pod_preview_sectors)
    when (val state = display) {
        PodDisplayState.Disconnected -> PreviewFrame(stringResource(R.string.pod_preview_disconnected))
        PodDisplayState.NativeClock -> PreviewFrame(stringResource(R.string.pod_preview_native_clock))
        is PodDisplayState.Active -> {
            val title = when (val command = state.command) {
                is PodCommand.Navigation -> stringResource(R.string.guidance_current, stringResource(R.string.guidance_left), command.guidance.distanceMeters)
                is PodCommand.Compass -> stringResource(R.string.pod_preview_compass_value, sectors[command.sector.ordinal])
                is PodCommand.ExpandedNavigation, is PodCommand.LanePreview -> stringResource(R.string.pod_preview_symbols)
            }
            PreviewFrame(title, state.command)
        }
    }
}

private enum class SymbolFamily(@param:StringRes val title: Int) {
    ARROW(R.string.pod_preview_arrow),
    CLOCKWISE(R.string.pod_preview_clockwise),
    COUNTERCLOCKWISE(R.string.pod_preview_counterclockwise),
}

@Composable
private fun ExpandedSymbolPreview(appearance: PodAppearance) {
    var family by rememberSaveable { mutableStateOf(SymbolFamily.ARROW) }
    var arrow by rememberSaveable { mutableStateOf(ExpandedManeuver.Arrow.SHARP_LEFT) }
    var exit by rememberSaveable { mutableIntStateOf(1) }
    val arrowNames = stringArrayResource(R.array.pod_preview_arrows)
    Text(stringResource(R.string.pod_preview_reference_symbols))
    PreviewMenu(
        stringResource(R.string.pod_preview_family), family, SymbolFamily.entries,
        name = { stringResource(it.title) }, onSelect = { family = it },
    )
    if (family == SymbolFamily.ARROW) {
        PreviewMenu(
            stringResource(R.string.pod_preview_arrow), arrow, ExpandedManeuver.Arrow.entries,
            name = { arrowNames[it.ordinal] }, onSelect = { arrow = it },
        )
    } else {
        PreviewMenu(
            stringResource(R.string.pod_preview_exit), exit, (1..9).toList(),
            name = { stringResource(R.string.pod_preview_exit_value, it) }, onSelect = { exit = it },
        )
    }
    val maneuver = when (family) {
        SymbolFamily.ARROW -> arrow
        SymbolFamily.CLOCKWISE -> ExpandedManeuver.NumberedRoundabout(ExpandedManeuver.RoundaboutDirection.CLOCKWISE, exit)
        SymbolFamily.COUNTERCLOCKWISE ->
            ExpandedManeuver.NumberedRoundabout(ExpandedManeuver.RoundaboutDirection.COUNTERCLOCKWISE, exit)
    }
    val description = when (family) {
        SymbolFamily.ARROW -> arrowNames[arrow.ordinal]
        else -> stringResource(R.string.pod_preview_roundabout, stringResource(family.title), exit)
    }
    val command = PodCommand.ExpandedNavigation(maneuver, 167, appearance)
    PreviewFrame(stringResource(R.string.guidance_current, description, command.distanceMeters), command)
}

@Composable
private fun <T> PreviewMenu(
    label: String,
    selected: T,
    options: List<T>,
    name: @Composable (T) -> String,
    onSelect: (T) -> Unit,
) {
    var open by remember { mutableStateOf(false) }
    Column {
        Text(label, style = MaterialTheme.typography.labelLarge)
        Box {
            OutlinedButton(onClick = { open = true }, modifier = Modifier.fillMaxWidth()) { Text(name(selected)) }
            DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
                for (option in options) {
                    DropdownMenuItem(
                        text = { Text(name(option)) },
                        onClick = {
                            open = false
                            onSelect(option)
                        },
                    )
                }
            }
        }
    }
}

@Composable
private fun PreviewFrame(title: String, command: PodCommand.Display? = null) {
    Surface(color = MaterialTheme.colorScheme.surfaceVariant, shape = MaterialTheme.shapes.medium) {
        Column(modifier = Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(title, style = MaterialTheme.typography.titleMedium)
            if (command != null) {
                val frame = remember(command) { PodCodec.encodeDisplayPreview(command) }
                Text(frame.toHexString(PREVIEW_HEX), fontFamily = FontFamily.Monospace)
            }
        }
    }
}

private val PREVIEW_HEX = HexFormat {
    upperCase = true
    bytes.byteSeparator = " "
}
