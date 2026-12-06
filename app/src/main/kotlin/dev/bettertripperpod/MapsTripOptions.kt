package dev.bettertripperpod

import android.app.Activity
import android.content.Intent
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.bettertripperpod.core.maps.MapsTripPhase
import dev.bettertripperpod.maps.MapsAttachment

@Composable
internal fun MapsTripOptions(activity: Activity) {
    val state by MapsAttachment.state.collectAsStateWithLifecycle()
    val watching by MapsAttachment.watchingNextTrip.collectAsStateWithLifecycle()
    var pause by remember { mutableStateOf(false) }
    var continuation by remember { mutableStateOf<MapsAttachment.ContinuationReview?>(null) }
    var message by remember { mutableStateOf<Int?>(null) }
    if (watching) {
        Text(stringResource(R.string.maps_watching_next_trip))
        TextButton(onClick = { MapsAttachment.cancelNextTripWatch() }) { Text(stringResource(R.string.maps_cancel_watch)) }
    }
    if (state.phase == MapsTripPhase.GUIDING || state.phase == MapsTripPhase.WAITING_FOR_FRESH_GUIDANCE) {
        TextButton(onClick = { pause = true }) { Text(stringResource(R.string.maps_pause_at_stop)) }
    }
    if (state.phase == MapsTripPhase.PAUSED_AT_STOP || state.phase == MapsTripPhase.RECOVERING) {
        TextButton(onClick = {
            continuation = MapsAttachment.continuationForReview(activity)
            message = if (continuation == null) R.string.maps_continuation_unavailable else null
        }) { Text(stringResource(R.string.maps_review_continuation)) }
    }
    TextButton(onClick = { activity.startActivity(Intent(activity, MapsSettingsActivity::class.java)) }) {
        Text(stringResource(R.string.maps_settings_title))
    }
    message?.let { Text(stringResource(it)) }
    if (pause) AlertDialog(
        onDismissRequest = { pause = false },
        title = { Text(stringResource(R.string.maps_pause_at_stop)) },
        text = { Text(stringResource(R.string.maps_pause_stop_description)) },
        confirmButton = { TextButton(onClick = {
            pause = false
            if (!MapsAttachment.pauseAtStop()) message = R.string.maps_continuation_unavailable
        }) { Text(stringResource(R.string.maps_confirm_stop)) } },
        dismissButton = { TextButton(onClick = { pause = false }) { Text(stringResource(R.string.maps_symbol_cancel)) } },
    )
    continuation?.let { offered ->
        AlertDialog(
            onDismissRequest = { continuation = null },
            title = { Text(stringResource(R.string.maps_review_continuation)) },
            text = { Text(stringResource(R.string.maps_continuation_description, maneuverLabel(offered.guidance.maneuver), offered.guidance.distanceMeters)) },
            confirmButton = { TextButton(onClick = {
                continuation = null
                message = if (MapsAttachment.confirmContinuation(activity, offered)) null else R.string.maps_continuation_changed
            }) { Text(stringResource(R.string.maps_confirm_continuation)) } },
            dismissButton = { TextButton(onClick = { continuation = null }) { Text(stringResource(R.string.maps_symbol_cancel)) } },
        )
    }
}
