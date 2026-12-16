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
import dev.bettertripperpod.maps.EmbeddedContinuationReview
import dev.bettertripperpod.maps.MapsAttachment

@Composable
internal fun MapsTripOptions(activity: Activity) {
    val state by MapsAttachment.state.collectAsStateWithLifecycle()
    val generation = state.generation
    var pause by remember(generation) { mutableStateOf(false) }
    var continuation by remember(generation) { mutableStateOf<EmbeddedContinuationReview?>(null) }
    var message by remember(generation) { mutableStateOf<Int?>(null) }
    if (state.phase == MapsTripPhase.GUIDING || state.phase == MapsTripPhase.WAITING_FOR_FRESH_GUIDANCE) {
        TextButton(onClick = { pause = true }) { Text(stringResource(R.string.maps_pause_at_stop)) }
    }
    if (state.phase == MapsTripPhase.PAUSED_AT_STOP || state.phase == MapsTripPhase.RECOVERING) {
        TextButton(onClick = {
            continuation = MapsAttachment.continuationForReview()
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
            if (MapsAttachment.state.value.generation == generation && !MapsAttachment.pauseAtStop()) {
                message = R.string.maps_continuation_unavailable
            }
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
                message = if (MapsAttachment.confirmContinuation(offered)) null else R.string.maps_continuation_changed
            }) { Text(stringResource(R.string.maps_confirm_continuation)) } },
            dismissButton = { TextButton(onClick = { continuation = null }) { Text(stringResource(R.string.maps_symbol_cancel)) } },
        )
    }
}
