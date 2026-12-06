package dev.bettertripperpod

import android.content.Context
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import dev.bettertripperpod.ble.PodBenchTransport
import dev.bettertripperpod.ble.PodHardwareService
import dev.bettertripperpod.ble.PodHardwareState
import dev.bettertripperpod.core.maps.MapsTripState

/** This reports whether Pod output has been enabled, independently of what the phone can read. */
@Composable
internal fun LivePodGuidanceControls(
    context: Context,
    hardware: PodHardwareState,
    bench: PodBenchTransport.State?,
    maps: MapsTripState,
    canArm: Boolean,
) {
    val generation = maps.generation ?: return
    val ready = hardware.active && hardware.link?.phase == PodBenchTransport.Phase.READY
    val status = when {
        !hardware.active && bench?.mode == PodBenchTransport.Mode.BENCH &&
            bench.phase == PodBenchTransport.Phase.READY -> R.string.pod_hardware_attached_needs_switch
        !hardware.active -> R.string.pod_hardware_attached_needs_connection
        hardware.link?.phase == PodBenchTransport.Phase.RETRY_WAIT -> R.string.pod_hardware_attached_reconnecting
        !ready -> R.string.pod_hardware_attached_waiting_connection
        !canArm -> R.string.pod_hardware_arm_unavailable
        !hardware.mirrorArmed -> R.string.pod_hardware_guidance_not_enabled
        hardware.status == R.string.pod_hardware_turn_needed -> R.string.pod_hardware_turn_needed
        maps.guidance == null -> R.string.pod_hardware_guidance_waiting
        else -> R.string.pod_hardware_guidance_on
    }
    Text(
        stringResource(status),
        style = MaterialTheme.typography.bodyMedium,
        modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
    )
    if (hardware.mirrorArmed) {
        OutlinedButton(
            onClick = { PodHardwareService.pause(context) },
            modifier = Modifier.fillMaxWidth(),
        ) { Text(stringResource(R.string.pod_hardware_pause)) }
    } else if (ready && canArm) {
        Button(
            onClick = { PodHardwareService.arm(generation) },
            modifier = Modifier.fillMaxWidth(),
        ) { Text(stringResource(R.string.pod_hardware_arm)) }
    }
}
