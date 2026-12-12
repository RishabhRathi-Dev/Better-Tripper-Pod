package dev.bettertripperpod

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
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
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.Lifecycle
import android.os.SystemClock
import dev.bettertripperpod.ble.PodDisplayPreferences
import dev.bettertripperpod.ble.PodHardwareService
import dev.bettertripperpod.core.display.MountCalibration
import dev.bettertripperpod.core.display.AssistedMountCalibration
import dev.bettertripperpod.core.display.BearingQuality
import dev.bettertripperpod.diagnostics.CompassSetupAction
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
    val status by PodHardwareService.compassState.collectAsStateWithLifecycle()
    LifecycleResumeEffect(ready, status) {
        calibration = preferences.mountCalibration
        confirmed = course.authorized()
        authorizationChanged()
        onPauseOrDispose {}
    }
    Text(stringResource(R.string.compass_mount_description), style = MaterialTheme.typography.bodyMedium)
    Text(stringResource(R.string.compass_mount_carry_warning), style = MaterialTheme.typography.bodyMedium)
    Text(stringResource(R.string.compass_mount_landscape_update), style = MaterialTheme.typography.bodyMedium)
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
            PodHardwareService.recordCompassSetup(controls, CompassSetupAction.CALIBRATION_RESET)
            course.revokeMountConfirmation()
            calibration = null
            confirmed = false
            authorizationChanged()
        }) { Text(stringResource(R.string.compass_mount_reset)) }
    }
    if (calibrating) MountCalibrationDialog(
        controls,
        useCompassOnSave = ready && preferences.idleCompass,
        onDismiss = { calibrating = false },
    ) { saved, startCompass ->
        preferences.mountCalibration = saved
        PodHardwareService.recordCompassSetup(controls, CompassSetupAction.CALIBRATION_SAVED)
        calibration = saved
        calibrating = false
        // Saving stable readings already follows the rider's explicit secured-mount assertion.
        // The service rechecks the live link and source choice before granting this connection.
        confirmed = startCompass && PodHardwareService.confirmMountedCompass(controls)
        authorizationChanged()
    }
}

@Composable
private fun MountCalibrationDialog(
    controls: ComponentActivity,
    useCompassOnSave: Boolean,
    onDismiss: () -> Unit,
    onSave: (MountCalibration, Boolean) -> Unit,
) {
    val source = remember(controls) { MountedCompassSource(controls) }
    var screenRotation by remember(controls) { mutableStateOf(controls.display?.rotation ?: 0) }
    var forwardEdge by remember { mutableStateOf(0) }
    val sensorQuarterTurns = MountCalibration.basisForScreenEdge(screenRotation, forwardEdge)
    val alignment = remember(source, sensorQuarterTurns) { AssistedMountCalibration(sensorQuarterTurns) }
    var aligned by remember { mutableStateOf(false) }
    var consentAt by remember { mutableStateOf<Long?>(null) }
    var ready by remember { mutableStateOf(false) }
    var resumed by remember { mutableStateOf(false) }
    var unavailable by remember { mutableStateOf(false) }
    var invalid by remember { mutableStateOf(false) }
    // Capture a fixed physical edge. Rotation-lock users can choose a side edge explicitly.
    // Changing the choice or screen orientation restarts consent and the stable sample window.
    LaunchedEffect(controls) {
        while (true) {
            delay(250)
            controls.display?.rotation?.let { screenRotation = it }
        }
    }
    LifecycleResumeEffect(source, sensorQuarterTurns) {
        alignment.reset()
        aligned = false
        consentAt = null
        ready = false
        resumed = true
        unavailable = false
        invalid = false
        val failure = source.start(sensorQuarterTurns) { reading, reason ->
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
        modifier = Modifier.widthIn(max = 760.dp).fillMaxWidth(.94f),
        properties = DialogProperties(usePlatformDefaultWidth = false),
        title = { Text(stringResource(R.string.compass_mount_calibrate)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(stringResource(R.string.compass_mount_diagram_intro))
                MountCalibrationGuide(forwardEdge, onForwardEdgeChange = { forwardEdge = it })
                Text(stringResource(R.string.compass_mount_calibration_help))
                Text(stringResource(R.string.compass_mount_hold_step), style = MaterialTheme.typography.titleSmall)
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
                Surface(
                    color = if (ready) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceContainerHigh,
                    shape = MaterialTheme.shapes.medium,
                ) {
                    Row(Modifier.fillMaxWidth().padding(12.dp), horizontalArrangement = Arrangement.spacedBy(12.dp),
                        verticalAlignment = Alignment.CenterVertically) {
                        if (aligned && !ready && !unavailable) {
                            CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
                        }
                        Text(stringResource(when {
                            unavailable -> R.string.compass_mount_no_sensor
                            !aligned -> R.string.compass_mount_consent_needed
                            ready -> R.string.compass_mount_ready_to_calibrate
                            else -> R.string.compass_mount_stabilizing
                        }), modifier = Modifier.weight(1f).semantics { liveRegion = LiveRegionMode.Polite })
                    }
                }
                if (invalid) Text(stringResource(R.string.compass_mount_invalid_calibration))
            }
        },
        confirmButton = {
            TextButton(
                enabled = resumed && aligned && ready && !unavailable,
                onClick = {
                    // Do not trust the polling/recomposition timing at the commit boundary.
                    val liveRotation = controls.display?.rotation
                    val liveBasis = liveRotation?.let { MountCalibration.basisForScreenEdge(it, forwardEdge) }
                    val calibration = if (aligned && resumed && !unavailable &&
                        liveRotation == screenRotation && liveBasis != null &&
                        controls.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)
                    ) alignment.calibrationAt(SystemClock.elapsedRealtime(), liveBasis) else null
                    if (calibration == null) {
                        if (liveRotation != null) screenRotation = liveRotation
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
                        onSave(calibration, useCompassOnSave)
                    }
                },
            ) { Text(stringResource(if (useCompassOnSave) R.string.compass_mount_save_and_start else R.string.compass_mount_save)) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(android.R.string.cancel)) } },
    )
}
