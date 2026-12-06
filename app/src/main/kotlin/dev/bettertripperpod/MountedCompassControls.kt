package dev.bettertripperpod

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.Alignment
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.Lifecycle
import android.os.SystemClock
import dev.bettertripperpod.ble.PodDisplayPreferences
import dev.bettertripperpod.ble.PodHardwareService
import dev.bettertripperpod.core.display.MountCalibration
import dev.bettertripperpod.core.display.AssistedMountCalibration
import dev.bettertripperpod.core.display.BearingQuality
import dev.bettertripperpod.route.CompassFailure
import dev.bettertripperpod.route.ForegroundCourse
import dev.bettertripperpod.route.MountedCompassSource
import kotlinx.coroutines.delay

@Composable
internal fun MountedCompassControls(
    controls: ComponentActivity,
    preferences: PodDisplayPreferences,
    course: ForegroundCourse,
    ready: Boolean,
    authorizationChanged: () -> Unit,
) {
    var calibration by remember(preferences) { mutableStateOf(preferences.mountCalibration) }
    var confirmed by remember(course) { mutableStateOf(course.authorized()) }
    var calibrating by remember { mutableStateOf(false) }
    val status by PodHardwareService.compassStatus.collectAsStateWithLifecycle()
    LifecycleResumeEffect(ready, status) {
        calibration = preferences.mountCalibration
        confirmed = course.authorized()
        authorizationChanged()
        onPauseOrDispose {}
    }
    Text(stringResource(R.string.compass_mount_description), style = MaterialTheme.typography.bodyMedium)
    Text(stringResource(R.string.compass_mount_carry_warning), style = MaterialTheme.typography.bodyMedium)
    OutlinedButton(
        onClick = {
            PodHardwareService.stopRideCompass(controls)
            confirmed = false
            authorizationChanged()
            calibrating = true
        },
        modifier = Modifier.fillMaxWidth(),
    ) { Text(stringResource(if (calibration == null) R.string.compass_mount_calibrate else R.string.compass_mount_recalibrate)) }
    if (calibration != null) {
        OutlinedButton(
            onClick = {
                confirmed = PodHardwareService.confirmMountedCompass(controls)
                authorizationChanged()
            },
            enabled = ready && !confirmed,
            modifier = Modifier.fillMaxWidth(),
        ) { Text(stringResource(if (confirmed) R.string.compass_mount_confirmed else R.string.compass_mount_confirm)) }
        TextButton(onClick = {
            PodHardwareService.stopRideCompass(controls)
            preferences.mountCalibration = null
            course.revokeMountConfirmation()
            calibration = null
            confirmed = false
            authorizationChanged()
        }) { Text(stringResource(R.string.compass_mount_reset)) }
    }
    if (calibrating) MountCalibrationDialog(controls, onDismiss = { calibrating = false }) { saved ->
        preferences.mountCalibration = saved
        calibration = saved
        calibrating = false
        // A saved alignment is independent of the explicit confirmation for this connection.
        confirmed = false
        authorizationChanged()
    }
}

@Composable
private fun MountCalibrationDialog(
    controls: ComponentActivity,
    onDismiss: () -> Unit,
    onSave: (MountCalibration) -> Unit,
) {
    val source = remember(controls) { MountedCompassSource(controls) }
    val alignment = remember(source) { AssistedMountCalibration() }
    var aligned by remember { mutableStateOf(false) }
    var consentAt by remember { mutableStateOf<Long?>(null) }
    var ready by remember { mutableStateOf(false) }
    var resumed by remember { mutableStateOf(false) }
    var unavailable by remember { mutableStateOf(false) }
    var invalid by remember { mutableStateOf(false) }
    LifecycleResumeEffect(source) {
        alignment.reset()
        aligned = false
        consentAt = null
        ready = false
        resumed = true
        unavailable = false
        invalid = false
        val failure = source.start { reading, reason ->
            val now = SystemClock.elapsedRealtime()
            unavailable = reason == CompassFailure.ORIENTATION_UNAVAILABLE
            if (reading == null || reading.qualityAt(now) != BearingQuality.RELIABLE) {
                alignment.reset()
                aligned = false
                consentAt = null
                ready = false
            } else if (aligned && consentAt?.let { reading.observedAtMillis >= it } == true) {
                ready = alignment.update(reading, now) != null
                invalid = false
            }
        }
        if (failure != null) {
            unavailable = true
            alignment.reset()
            aligned = false
            consentAt = null
            ready = false
        }
        onPauseOrDispose {
            source.stop()
            alignment.reset()
            aligned = false
            consentAt = null
            ready = false
            resumed = false
        }
    }
    LaunchedEffect(aligned, resumed) {
        if (aligned && resumed) {
            while (true) {
                delay(100)
                ready = alignment.calibrationAt(SystemClock.elapsedRealtime()) != null
            }
        }
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.compass_mount_calibrate)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(stringResource(R.string.compass_mount_calibration_help))
                Row(
                    Modifier.fillMaxWidth().heightIn(min = 48.dp).toggleable(
                        value = aligned,
                        role = Role.Checkbox,
                        enabled = resumed && !unavailable,
                        onValueChange = { checked ->
                            alignment.reset()
                            aligned = checked
                            consentAt = if (checked) SystemClock.elapsedRealtime() else null
                            alignment.setAligned(checked)
                            ready = false
                            invalid = false
                        },
                    ),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Checkbox(checked = aligned, onCheckedChange = null, enabled = resumed && !unavailable)
                    Text(stringResource(R.string.compass_mount_alignment_consent), modifier = Modifier.weight(1f))
                }
                Text(stringResource(when {
                    unavailable -> R.string.compass_mount_no_sensor
                    !aligned -> R.string.compass_mount_consent_needed
                    ready -> R.string.compass_mount_ready_to_calibrate
                    else -> R.string.compass_mount_stabilizing
                }))
                if (invalid) Text(stringResource(R.string.compass_mount_invalid_calibration))
            }
        },
        confirmButton = {
            TextButton(
                enabled = resumed && aligned && ready && !unavailable,
                onClick = {
                    val calibration = if (aligned && resumed && !unavailable &&
                        controls.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)
                    ) alignment.calibrationAt(SystemClock.elapsedRealtime()) else null
                    if (calibration == null) {
                        alignment.reset()
                        aligned = false
                        consentAt = null
                        ready = false
                        invalid = true
                    } else {
                        source.stop()
                        alignment.reset()
                        aligned = false
                        consentAt = null
                        ready = false
                        onSave(calibration)
                    }
                },
            ) { Text(stringResource(R.string.compass_mount_save)) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(android.R.string.cancel)) } },
    )
}
