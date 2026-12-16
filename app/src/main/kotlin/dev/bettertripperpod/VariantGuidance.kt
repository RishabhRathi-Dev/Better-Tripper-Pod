package dev.bettertripperpod

import android.app.Activity
import android.content.Intent
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.bettertripperpod.ble.PodBenchSession
import dev.bettertripperpod.ble.PodHardwareEvidence
import dev.bettertripperpod.ble.PodHardwareService
import dev.bettertripperpod.core.maps.MapsTripPhase
import dev.bettertripperpod.core.maps.MapsTripState
import dev.bettertripperpod.core.model.GuidanceUnavailableReason
import dev.bettertripperpod.core.model.Maneuver
import dev.bettertripperpod.maps.MapsAttachment

@Composable
internal fun VariantGuidance(activity: Activity) {
    val hardware by PodHardwareService.state.collectAsStateWithLifecycle()
    val bench by PodBenchSession.state.collectAsStateWithLifecycle()
    val maps by MapsAttachment.state.collectAsStateWithLifecycle()
    val embeddedAvailable by MapsAttachment.embeddedSourceAvailable.collectAsStateWithLifecycle()
    val status = connectionLabel(hardware, bench)
    val phase = if (hardware.active) hardware.link?.phase else bench?.phase
    val signal = phase?.connectionSignal() ?: if (hardware.active) ConnectionSignal.BUSY else ConnectionSignal.IDLE
    val open = stringResource(R.string.pod_hardware_open)
    EmbeddedMapsTripControls(activity, showAction = !hardware.mirrorArmed)
    LivePodGuidanceControls(
        activity, hardware, bench, maps,
        canArm = PodHardwareService.nearbyGranted(activity) &&
            embeddedAvailable &&
            PodHardwareEvidence.verifiedPeer(activity) != null,
    )
    Surface(
        onClick = { activity.startActivity(Intent(activity, PodHardwareActivity::class.java)) },
        modifier = Modifier.fillMaxWidth().semantics { contentDescription = open },
        shape = MaterialTheme.shapes.large,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.28f)),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().heightIn(min = 70.dp).padding(horizontal = 16.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(
                    open,
                    modifier = Modifier.clearAndSetSemantics {},
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                )
                ConnectionReadout(status, signal)
            }
            ForwardGlyph()
        }
    }
}

@Composable
internal fun guidanceStatus(state: MapsTripState): String {
    return stringResource(when (state.phase) {
        MapsTripPhase.IDLE -> R.string.guidance_idle
        MapsTripPhase.LISTENER_UNAVAILABLE -> R.string.maps_embedded_waiting
        MapsTripPhase.NO_ACTIVE_TRIP -> R.string.guidance_no_active_trip
        MapsTripPhase.AMBIGUOUS_SOURCE -> R.string.guidance_ambiguous
        MapsTripPhase.UNREADABLE_SOURCE -> when (state.unavailableReason) {
            GuidanceUnavailableReason.PHONE_APPROVAL_REQUIRED -> R.string.guidance_phone_review_required
            GuidanceUnavailableReason.STALE -> R.string.guidance_phone_review_stale
            GuidanceUnavailableReason.UNKNOWN_MANEUVER -> R.string.guidance_unknown_maneuver
            GuidanceUnavailableReason.MISSING_DISTANCE, GuidanceUnavailableReason.INVALID_DISTANCE ->
                R.string.guidance_unreadable_distance
            else -> R.string.guidance_unreadable
        }
        MapsTripPhase.WAITING_FOR_FRESH_GUIDANCE -> when (state.unavailableReason) {
            GuidanceUnavailableReason.PHONE_APPROVAL_REQUIRED -> R.string.guidance_attached_review_required
            GuidanceUnavailableReason.UNKNOWN_MANEUVER -> R.string.guidance_attached_unknown_maneuver
            GuidanceUnavailableReason.MISSING_DISTANCE, GuidanceUnavailableReason.INVALID_DISTANCE ->
                R.string.guidance_attached_unreadable_distance
            GuidanceUnavailableReason.UNSUPPORTED_LAYOUT -> R.string.guidance_attached_unsupported_layout
            GuidanceUnavailableReason.STALE -> R.string.guidance_stale
            else -> R.string.guidance_attached_waiting
        }
        MapsTripPhase.GUIDING -> R.string.guidance_waiting
        MapsTripPhase.RECOVERING -> when (state.unavailableReason) {
            GuidanceUnavailableReason.PHONE_APPROVAL_REQUIRED -> R.string.guidance_attached_review_required
            GuidanceUnavailableReason.SOURCE_LOST -> R.string.guidance_source_lost
            GuidanceUnavailableReason.STALE -> R.string.guidance_stale
            else -> R.string.guidance_recovering
        }
        MapsTripPhase.PAUSED_AT_STOP -> R.string.guidance_paused_at_stop
        MapsTripPhase.TRIP_ENDED -> R.string.guidance_ended
        MapsTripPhase.REATTACH_REQUIRED -> R.string.guidance_reattach
    })
}

@Composable
internal fun maneuverLabel(maneuver: Maneuver): String = when (maneuver) {
    Maneuver.STRAIGHT -> stringResource(R.string.guidance_straight)
    Maneuver.LEFT -> stringResource(R.string.guidance_left)
    Maneuver.RIGHT -> stringResource(R.string.guidance_right)
    Maneuver.DESTINATION -> stringResource(R.string.guidance_destination)
    else -> maneuver.displayLabel
}
