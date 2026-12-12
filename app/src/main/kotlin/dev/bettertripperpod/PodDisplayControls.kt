package dev.bettertripperpod

import android.Manifest
import android.content.Intent
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.bettertripperpod.ble.PodDisplayPreferences
import dev.bettertripperpod.ble.PodHardwareService
import dev.bettertripperpod.ble.PodCompassState
import dev.bettertripperpod.ble.PodCompassStatus
import dev.bettertripperpod.core.display.PodAppearancePreference
import dev.bettertripperpod.core.display.CompassMode
import dev.bettertripperpod.diagnostics.RideDiagnosticEvent
import dev.bettertripperpod.diagnostics.RideDiagnostics
import dev.bettertripperpod.maps.MapsProbe
import dev.bettertripperpod.route.ForegroundCourse
import dev.bettertripperpod.route.CompassFailure

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun PodDisplayControls(controls: ComponentActivity, ready: Boolean, mapsAttached: Boolean) {
    val context = LocalContext.current
    val preferences = remember(context) { PodDisplayPreferences(context) }
    val course = remember(context) { ForegroundCourse(context) }
    var appearance by remember(preferences) { mutableStateOf(preferences.appearance) }
    var compass by remember(preferences) { mutableStateOf(preferences.idleCompass) }
    var compassMode by remember(preferences) { mutableStateOf(preferences.compassMode) }
    var locationAllowed by remember(course) { mutableStateOf(course.authorized()) }
    var notificationsAllowed by remember(context) { mutableStateOf(MapsProbe.hasGuidanceAccess(context)) }
    val compassState by PodHardwareService.compassState.collectAsStateWithLifecycle()
    val embeddedAvailable by dev.bettertripperpod.maps.MapsAttachment.embeddedSourceAvailable.collectAsStateWithLifecycle()
    val guidanceAccess = if (dev.bettertripperpod.integration.PodEnvironment.isEmbedded()) embeddedAvailable else notificationsAllowed
    val locationPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        locationAllowed = course.authorized()
    }
    LifecycleResumeEffect(context, ready, compass, compassMode, locationAllowed, guidanceAccess) {
        // Another controls instance may have changed these while this screen was hidden.
        // Refresh the displayed choice before deciding whether to request its live source.
        appearance = preferences.appearance
        compass = preferences.idleCompass
        compassMode = preferences.compassMode
        locationAllowed = course.authorized()
        notificationsAllowed = MapsProbe.hasGuidanceAccess(context)
        if (compass) PodHardwareService.startRideCompass(controls)
        onPauseOrDispose {}
    }

    SectionTitle(stringResource(R.string.pod_live_display_heading))
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        for (mode in PodDisplayPreferences.appearances) {
            val name = when (mode) {
                PodAppearancePreference.DAY -> R.string.pod_live_display_day
                PodAppearancePreference.NIGHT -> R.string.pod_live_display_night
                PodAppearancePreference.BY_LOCAL_TIME -> R.string.pod_live_display_by_time
                PodAppearancePreference.FOLLOW_APP -> continue
            }
            FilterChip(
                selected = appearance == mode,
                onClick = {
                    preferences.appearance = mode
                    appearance = mode
                    RideDiagnostics.record(context, RideDiagnosticEvent.Appearance(mode))
                },
                label = { Text(stringResource(name)) },
            )
        }
    }
    if (appearance == PodAppearancePreference.BY_LOCAL_TIME) {
        Text(stringResource(R.string.pod_live_display_time_description), style = MaterialTheme.typography.bodyMedium)
    }
    Text(stringResource(R.string.pod_live_display_appearance_scope), style = MaterialTheme.typography.bodyMedium)
    if (ready && !mapsAttached) {
        OutlinedButton(
            onClick = { controls.startActivity(Intent(controls, PodBenchActivity::class.java)) },
            modifier = Modifier.fillMaxWidth(),
        ) {
            Text(stringResource(R.string.pod_live_display_parked_check))
        }
    }
    Row(
        Modifier.fillMaxWidth().heightIn(min = 48.dp).toggleable(
            value = compass,
            role = Role.Switch,
            onValueChange = {
                preferences.idleCompass = it
                compass = it
                if (!it) PodHardwareService.stopRideCompass(context)
            },
        ),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(stringResource(R.string.pod_live_display_show_compass), modifier = Modifier.weight(1f))
        Switch(checked = compass, onCheckedChange = null)
    }
    if (compass) {
        Text(stringResource(if (preferences.hasMagneticCompass) R.string.compass_source_preference else R.string.compass_source_gps_fallback))
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            for (mode in PodDisplayPreferences.compassModes) {
                FilterChip(
                    selected = compassMode == mode,
                    enabled = mode != CompassMode.FIXED_MOUNT || preferences.hasMagneticCompass,
                    onClick = {
                        if (mode != compassMode) {
                            PodHardwareService.stopRideCompass(context)
                        }
                        // Tapping the default also records an explicit source choice.
                        preferences.compassMode = mode
                        compassMode = mode
                        locationAllowed = course.authorized()
                    },
                    label = { Text(stringResource(if (mode == CompassMode.MOVING_GPS) R.string.compass_mode_gps else R.string.compass_mode_mount)) },
                )
            }
        }
        if (compassMode == CompassMode.FIXED_MOUNT) {
            MountedCompassControls(controls, preferences, course, ready) { locationAllowed = course.authorized() }
        } else {
            Text(stringResource(R.string.pod_live_display_compass_description), style = MaterialTheme.typography.bodyMedium)
        }
        if (!locationAllowed && compassMode == CompassMode.MOVING_GPS) {
            OutlinedButton(
                onClick = {
                    locationPermission.launch(arrayOf(
                        Manifest.permission.ACCESS_FINE_LOCATION,
                        Manifest.permission.ACCESS_COARSE_LOCATION,
                    ))
                },
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text(stringResource(R.string.pod_live_display_grant_location))
            }
        } else if (!guidanceAccess) {
            Text(stringResource(if (dev.bettertripperpod.integration.PodEnvironment.isEmbedded()) R.string.maps_embedded_waiting else R.string.pod_live_display_compass_notification_help), style = MaterialTheme.typography.bodyMedium)
        } else {
            val status = when {
                !ready -> R.string.pod_live_display_compass_waiting_link
                mapsAttached -> R.string.pod_live_display_compass_waiting_maps
                !locationAllowed -> compassStatusMessage(compassState.copy(failure = course.authorizationFailure()), compassMode)
                else -> compassStatusMessage(compassState, compassMode)
            }
            Text(stringResource(status), style = MaterialTheme.typography.bodyMedium)
            if (compassState.status == PodCompassStatus.LOCATION_UNAVAILABLE && ready && locationAllowed) {
                OutlinedButton(
                    onClick = { PodHardwareService.startRideCompass(controls) },
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(stringResource(R.string.pod_live_display_compass_retry))
                }
            }
        }
    }
}

/** Preserve the source's actual reason: waiting for a fix is different from a stopped bike or lost Maps state. */
private fun compassStatusMessage(state: PodCompassState, mode: CompassMode): Int {
    val mounted = mode == CompassMode.FIXED_MOUNT
    return when (state.failure) {
        CompassFailure.LOCATION_PERMISSION -> R.string.pod_live_display_grant_location
        CompassFailure.LOCATION_DISABLED -> R.string.pod_live_display_compass_location_unavailable
        CompassFailure.PROVIDER_UNAVAILABLE -> R.string.pod_live_display_compass_no_gps
        CompassFailure.LOCATION_SERVICE_START_DENIED -> R.string.pod_live_display_compass_service_denied
        CompassFailure.NOTIFICATION_ACCESS -> R.string.pod_live_display_compass_notification_help
        CompassFailure.MAPS_ACTIVE -> R.string.pod_live_display_compass_waiting_maps
        CompassFailure.MAPS_STATUS_UNAVAILABLE -> R.string.pod_live_display_compass_maps_unknown
        CompassFailure.WAITING_FOR_FIX -> if (mounted) R.string.compass_mount_waiting else R.string.pod_live_display_compass_waiting_fix
        CompassFailure.LOW_SPEED -> R.string.pod_live_display_compass_stopped
        CompassFailure.MISSING_BEARING, CompassFailure.MISSING_SPEED -> R.string.pod_live_display_compass_no_course
        CompassFailure.STALE_FIX -> if (mounted) R.string.compass_mount_waiting else R.string.pod_live_display_compass_stale
        CompassFailure.MISSING_BEARING_ACCURACY, CompassFailure.INACCURATE_BEARING -> R.string.pod_live_display_compass_inaccurate
        CompassFailure.INVALID_FIX -> if (mounted) R.string.compass_mount_waiting else R.string.pod_live_display_compass_inaccurate
        CompassFailure.CALIBRATION_REQUIRED -> R.string.compass_mount_calibration_required
        CompassFailure.MOUNT_CONFIRMATION_REQUIRED -> R.string.compass_mount_confirmation_required
        CompassFailure.MOUNT_CHANGED -> R.string.compass_mount_changed
        CompassFailure.ORIENTATION_UNAVAILABLE -> R.string.compass_mount_unavailable
        CompassFailure.ORIENTATION_ACCURACY_UNKNOWN, CompassFailure.MAGNETIC_INTERFERENCE -> R.string.compass_mount_inaccurate
        null -> when (state.status) {
            PodCompassStatus.INACTIVE -> R.string.pod_live_display_compass_inactive
            PodCompassStatus.WAITING_FOR_LINK -> R.string.pod_live_display_compass_waiting_link
            PodCompassStatus.WAITING_FOR_MAPS -> R.string.pod_live_display_compass_waiting_maps
            PodCompassStatus.WAITING_FOR_COURSE -> if (mounted) R.string.compass_mount_waiting else R.string.pod_live_display_compass_waiting_course
            PodCompassStatus.COURSE_AVAILABLE -> if (mounted) R.string.compass_mount_available else R.string.pod_live_display_compass_course_available
            PodCompassStatus.LOCATION_UNAVAILABLE -> if (mounted) R.string.compass_mount_unavailable else R.string.pod_live_display_compass_location_unavailable
        }
    }
}
