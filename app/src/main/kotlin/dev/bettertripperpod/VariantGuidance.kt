package dev.bettertripperpod

import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.Intent
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.bettertripperpod.ble.PodBenchSession
import dev.bettertripperpod.ble.PodHardwareEvidence
import dev.bettertripperpod.ble.PodHardwareService
import dev.bettertripperpod.core.maps.MapsTripPhase
import dev.bettertripperpod.core.maps.MapsTripState
import dev.bettertripperpod.core.model.GuidanceUnavailableReason
import dev.bettertripperpod.core.model.Maneuver
import dev.bettertripperpod.maps.MapsAttachment
import dev.bettertripperpod.maps.MapsProbe
import dev.bettertripperpod.maps.TargetMapsApproval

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
    MapsTripControls(activity, showAction = !hardware.mirrorArmed)
    LivePodGuidanceControls(
        activity, hardware, bench, maps,
        canArm = PodHardwareService.nearbyGranted(activity) &&
            (if (MapsAttachment.isEmbedded) embeddedAvailable else MapsProbe.hasGuidanceAccess(activity)) &&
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
internal fun MapsTripControls(activity: Activity, showAction: Boolean = true) {
    if (dev.bettertripperpod.integration.PodEnvironment.isEmbedded()) {
        EmbeddedMapsTripControls(activity, showAction)
        return
    }
    val state by MapsAttachment.state.collectAsStateWithLifecycle()
    var hasAccess by remember { mutableStateOf(MapsProbe.hasGuidanceAccess(activity)) }
    var settingsUnavailable by remember { mutableStateOf(false) }
    var review by remember { mutableStateOf<TargetMapsApproval.Review?>(null) }
    var reviewChanged by remember { mutableStateOf(false) }
    LifecycleResumeEffect(activity) {
        MapsAttachment.refresh()
        hasAccess = MapsProbe.hasGuidanceAccess(activity)
        onPauseOrDispose {}
    }

    val title = stringResource(R.string.guidance_preview_heading)
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        ManeuverCard(
            title,
            guidance = state.guidance.takeIf { hasAccess && !settingsUnavailable },
            unavailable = when {
                settingsUnavailable -> stringResource(R.string.maps_settings_unavailable)
                !hasAccess -> stringResource(R.string.guidance_access_required)
                reviewChanged && state.unavailableReason == GuidanceUnavailableReason.PHONE_APPROVAL_REQUIRED ->
                    stringResource(R.string.maps_phone_review_changed)
                else -> guidanceStatus(state)
            },
        )
        if (showAction) FilledTonalButton(
            modifier = Modifier.fillMaxWidth(),
            onClick = {
                hasAccess = MapsProbe.hasGuidanceAccess(activity)
                reviewChanged = false
                when {
                    !hasAccess -> try {
                        activity.startActivity(MapsProbe.notificationAccessIntent())
                        settingsUnavailable = false
                    } catch (_: ActivityNotFoundException) {
                        settingsUnavailable = true
                    }
                    state.generation != null -> MapsAttachment.stop()
                    else -> review = MapsAttachment.attach(activity)
                }
            },
        ) {
            Text(stringResource(when {
                !hasAccess -> R.string.maps_notification_access
                state.generation != null -> R.string.stop_mirroring
                else -> R.string.mirror_maps_trip
            }))
        }
        if (hasAccess && state.generation != null &&
            state.unavailableReason == GuidanceUnavailableReason.PHONE_APPROVAL_REQUIRED
        ) {
            TextButton(onClick = {
                review = MapsAttachment.currentTurnForReview(activity)
                reviewChanged = review == null
            }) { Text(stringResource(R.string.maps_phone_review)) }
        }
        val needsProbe = when (state.unavailableReason) {
            GuidanceUnavailableReason.UNKNOWN_MANEUVER, GuidanceUnavailableReason.MISSING_DISTANCE,
            GuidanceUnavailableReason.INVALID_DISTANCE, GuidanceUnavailableReason.UNSUPPORTED_LAYOUT -> true
            else -> state.phase == MapsTripPhase.NO_ACTIVE_TRIP || state.phase == MapsTripPhase.AMBIGUOUS_SOURCE
        }
        if (hasAccess && needsProbe) {
            TextButton(onClick = {
                activity.startActivity(Intent(activity, MapsProbeActivity::class.java))
            }) { Text(stringResource(R.string.route_gps_open_probe)) }
        }
        MapsTripOptions(activity)
    }
    review?.let { offered ->
        PhoneTurnDialog(offered, onClose = { review = null }) {
            review = null
            if (MapsAttachment.confirmPhoneTurn(activity, offered)) {
                reviewChanged = false
                if (MapsAttachment.state.value.generation == null) review = MapsAttachment.attach(activity)
            } else {
                reviewChanged = true
            }
        }
    }
}

internal fun stopVariantGuidance() = MapsAttachment.stop()

@Composable
internal fun guidanceStatus(state: MapsTripState): String {
    return stringResource(when (state.phase) {
        MapsTripPhase.IDLE -> R.string.guidance_idle
        MapsTripPhase.LISTENER_UNAVAILABLE -> R.string.guidance_listener_unavailable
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
