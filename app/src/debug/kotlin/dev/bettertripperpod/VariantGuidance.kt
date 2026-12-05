package dev.bettertripperpod

import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.Intent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.bettertripperpod.core.maps.MapsTripPhase
import dev.bettertripperpod.core.maps.MapsTripState
import dev.bettertripperpod.core.model.GuidanceUnavailableReason
import dev.bettertripperpod.core.model.Maneuver
import dev.bettertripperpod.maps.MapsAttachment
import dev.bettertripperpod.maps.MapsProbe

@Composable
internal fun VariantGuidance(activity: Activity) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        SectionTitle(stringResource(R.string.pod_status_heading))
        Button(
            onClick = { activity.startActivity(Intent(activity, PodHardwareActivity::class.java)) },
            modifier = Modifier.fillMaxWidth(),
        ) { Text(stringResource(R.string.pod_hardware_open)) }
        MapsTripControls(activity)
        HorizontalDivider()
    }
}

@Composable
internal fun MapsTripControls(activity: Activity, showAction: Boolean = true) {
    val state by MapsAttachment.state.collectAsStateWithLifecycle()
    var hasAccess by remember { mutableStateOf(MapsProbe.hasNotificationAccess(activity)) }
    var settingsUnavailable by remember { mutableStateOf(false) }
    LifecycleResumeEffect(activity) {
        MapsAttachment.refresh()
        hasAccess = MapsProbe.hasNotificationAccess(activity)
        onPauseOrDispose {}
    }

    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        SectionTitle(stringResource(R.string.guidance_preview_heading))
        Text(
            text = when {
                settingsUnavailable -> stringResource(R.string.maps_settings_unavailable)
                !hasAccess -> stringResource(R.string.guidance_access_required)
                else -> guidanceStatus(state)
            },
            modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
        )
        if (showAction) OutlinedButton(
            modifier = Modifier.fillMaxWidth(),
            onClick = {
                hasAccess = MapsProbe.hasNotificationAccess(activity)
                when {
                    !hasAccess -> try {
                        activity.startActivity(MapsProbe.notificationAccessIntent())
                        settingsUnavailable = false
                    } catch (_: ActivityNotFoundException) {
                        settingsUnavailable = true
                    }
                    state.generation != null -> MapsAttachment.stop()
                    else -> MapsAttachment.attach(activity)
                }
            },
        ) {
            Text(stringResource(when {
                !hasAccess -> R.string.maps_notification_access
                state.generation != null -> R.string.stop_mirroring
                else -> R.string.mirror_maps_trip
            }))
        }
    }
}

internal fun stopVariantGuidance() = MapsAttachment.stop()

@Composable
private fun guidanceStatus(state: MapsTripState): String {
    val guidance = state.guidance
    if (guidance != null) {
        return stringResource(R.string.guidance_current, maneuverLabel(guidance.maneuver), guidance.distanceMeters)
    }
    return stringResource(when (state.phase) {
        MapsTripPhase.IDLE -> R.string.guidance_idle
        MapsTripPhase.LISTENER_UNAVAILABLE -> R.string.guidance_listener_unavailable
        MapsTripPhase.NO_ACTIVE_TRIP -> R.string.guidance_no_active_trip
        MapsTripPhase.AMBIGUOUS_SOURCE -> R.string.guidance_ambiguous
        MapsTripPhase.UNREADABLE_SOURCE -> R.string.guidance_unreadable
        MapsTripPhase.WAITING_FOR_FRESH_GUIDANCE -> R.string.guidance_waiting
        MapsTripPhase.GUIDING -> R.string.guidance_waiting
        MapsTripPhase.RECOVERING -> when (state.unavailableReason) {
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
internal fun maneuverLabel(maneuver: Maneuver): String = stringResource(when (maneuver) {
    Maneuver.STRAIGHT -> R.string.guidance_straight
    Maneuver.LEFT -> R.string.guidance_left
    Maneuver.RIGHT -> R.string.guidance_right
    Maneuver.DESTINATION -> R.string.guidance_destination
})
