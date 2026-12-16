package dev.bettertripperpod

import android.app.Activity
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.bettertripperpod.ble.PodBenchTransport
import dev.bettertripperpod.ble.PodHardwareEvidence
import dev.bettertripperpod.ble.PodHardwareService
import dev.bettertripperpod.core.model.Guidance
import dev.bettertripperpod.core.model.GuidanceUnavailableReason
import dev.bettertripperpod.core.model.Maneuver
import dev.bettertripperpod.maps.EmbeddedTripAction
import dev.bettertripperpod.maps.EmbeddedTurnReview
import dev.bettertripperpod.maps.MapsAttachment
import dev.bettertripperpod.maps.MapsProbe
import dev.bettertripperpod.maps.TripOffer
import dev.bettertripperpod.ui.AppScreen

@Composable
internal fun EmbeddedMapsTripControls(activity: Activity, showAction: Boolean) {
    val state by MapsAttachment.state.collectAsStateWithLifecycle()
    val following by MapsAttachment.following.collectAsStateWithLifecycle()
    val offer by MapsAttachment.tripOffer.collectAsStateWithLifecycle()
    val hardware by PodHardwareService.state.collectAsStateWithLifecycle()
    val startAction = if (offer == TripOffer.ATTACH && hardware.active && hardware.link?.phase == PodBenchTransport.Phase.READY &&
        PodHardwareService.nearbyGranted(activity) && PodHardwareEvidence.verifiedPeer(activity) != null
    ) EmbeddedTripAction.SEND_TO_POD else EmbeddedTripAction.PREVIEW
    var review by remember { mutableStateOf<EmbeddedTurnReview?>(null) }
    var changed by remember(offer, state.generation) { mutableStateOf(false) }
    LifecycleResumeEffect(activity) {
        MapsAttachment.refresh()
        onPauseOrDispose { review = null }
    }
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        ManeuverCard(
            stringResource(R.string.guidance_preview_heading), state.guidance,
            when (offer) {
                TripOffer.WAITING -> stringResource(R.string.maps_embedded_waiting)
                TripOffer.WATCH_NEXT -> stringResource(R.string.maps_watch_offer)
                TripOffer.CANCEL_WATCH -> stringResource(R.string.maps_watching_next_trip)
                TripOffer.ATTACH -> stringResource(R.string.maps_trip_available)
                TripOffer.DETACH -> if (changed) stringResource(R.string.maps_phone_review_changed) else guidanceStatus(state)
            },
        )
        if (following != null) {
            Text(stringResource(R.string.maps_embedded_following, maneuverLabel(checkNotNull(following).maneuver)))
        } else if (state.generation != null) {
            Text(stringResource(R.string.maps_embedded_following_unavailable), style = MaterialTheme.typography.bodySmall)
        }
        // Dispose any gesture in progress if the label, trip, or output permission changes.
        if (showAction) key(offer, state.generation, startAction) {
            val displayed = offer
            val generation = state.generation
            FilledTonalButton(
                onClick = click@{
                    if (MapsAttachment.tripOffer.value != displayed ||
                        MapsAttachment.state.value.generation != generation
                    ) return@click
                    changed = false
                    when (displayed) {
                        TripOffer.WAITING -> Unit
                        TripOffer.WATCH_NEXT -> MapsAttachment.watchNextTrip()
                        TripOffer.CANCEL_WATCH -> MapsAttachment.cancelNextTripWatch()
                        TripOffer.DETACH -> MapsAttachment.stop()
                        TripOffer.ATTACH -> {
                            startAction.start(MapsAttachment::attachEmbeddedTrip) { PodHardwareService.arm(it) }
                            if (MapsAttachment.state.value.unavailableReason == GuidanceUnavailableReason.PHONE_APPROVAL_REQUIRED) {
                                review = MapsAttachment.embeddedCurrentTurnForReview()
                            }
                        }
                    }
                },
                modifier = Modifier.fillMaxWidth(),
                enabled = displayed != TripOffer.WAITING,
            ) {
                Text(stringResource(when (displayed) {
                    TripOffer.WATCH_NEXT -> R.string.maps_watch_next_trip
                    TripOffer.CANCEL_WATCH -> R.string.maps_cancel_watch
                    TripOffer.DETACH -> R.string.stop_mirroring
                    TripOffer.ATTACH -> if (startAction == EmbeddedTripAction.SEND_TO_POD) {
                        R.string.maps_embedded_send_trip
                    } else R.string.mirror_maps_trip
                    TripOffer.WAITING -> R.string.mirror_maps_trip
                }))
            }
        }
        if (state.unavailableReason == GuidanceUnavailableReason.PHONE_APPROVAL_REQUIRED) {
            TextButton(onClick = {
                review = MapsAttachment.embeddedCurrentTurnForReview()
                changed = review == null
            }) { Text(stringResource(R.string.maps_phone_review)) }
        }
        MapsTripOptions(activity)
    }
    review?.let { offered ->
        EmbeddedTurnDialog(offered, onDismiss = { review = null }) { selected ->
            changed = !MapsAttachment.confirmEmbeddedTurn(offered, selected)
            review = null
        }
    }
}

@Composable
internal fun EmbeddedMapsSettings(activity: Activity, onBack: () -> Unit) {
    var revision by remember { mutableIntStateOf(0) }
    var review by remember { mutableStateOf<EmbeddedTurnReview?>(null) }
    var message by remember { mutableStateOf<Int?>(null) }
    val watching by MapsAttachment.watchingNextTrip.collectAsStateWithLifecycle()
    val mappings = remember(revision) { MapsAttachment.embeddedMappings() }
    val defaults = remember(revision) { MapsAttachment.embeddedDefaultManeuvers() }
    LifecycleResumeEffect(activity) {
        MapsAttachment.refresh()
        revision++
        onPauseOrDispose { review = null }
    }
    AppScreen(stringResource(R.string.maps_settings_title), onBack = onBack) {
        Text(stringResource(R.string.maps_embedded_defaults_title, defaults.size), style = MaterialTheme.typography.titleMedium)
        Text(stringResource(R.string.maps_embedded_defaults_status))
        defaults.chunked(2).forEach { pair ->
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                pair.forEach { maneuver ->
                    Row(Modifier.weight(1f).heightIn(min = 44.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                        TurnGlyph(maneuver, MaterialTheme.colorScheme.primary, Modifier.size(24.dp))
                        Text(maneuverLabel(maneuver), style = MaterialTheme.typography.bodyMedium)
                    }
                }
            }
        }
        HorizontalDivider()
        Text(stringResource(R.string.maps_embedded_corrections_title), style = MaterialTheme.typography.titleMedium)
        Text(stringResource(R.string.maps_embedded_symbols_description))
        Button(onClick = {
            review = MapsAttachment.embeddedCurrentTurnForReview()
            message = if (review == null) R.string.maps_symbol_unavailable else null
        }, modifier = Modifier.fillMaxWidth()) { Text(stringResource(R.string.maps_capture_symbol)) }
        if (mappings.isEmpty()) Text(stringResource(R.string.maps_embedded_no_corrections))
        mappings.forEachIndexed { index, mapping ->
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(stringResource(R.string.maps_embedded_saved_symbol, index + 1, maneuverLabel(mapping.maneuver)),
                    style = MaterialTheme.typography.titleSmall)
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(stringResource(R.string.maps_mapping_enabled), Modifier.weight(1f))
                    Switch(checked = mapping.enabled, onCheckedChange = {
                        if (!MapsAttachment.setEmbeddedMappingEnabled(mapping.symbolKey, it)) message = R.string.maps_symbol_changed
                        revision++
                    })
                    TextButton(onClick = {
                        if (!MapsAttachment.removeEmbeddedMapping(mapping.symbolKey)) message = R.string.maps_symbol_changed
                        revision++
                    }) { Text(stringResource(R.string.maps_remove_symbol)) }
                }
            }
            HorizontalDivider()
        }
        OutlinedButton(onClick = {
            if (!MapsAttachment.resetEmbeddedMappings()) message = R.string.maps_symbol_changed
            revision++
        }, enabled = mappings.isNotEmpty(), modifier = Modifier.fillMaxWidth()) {
            Text(stringResource(R.string.maps_reset_symbols))
        }
        message?.let { Text(stringResource(it)) }
        HorizontalDivider()
        Text(stringResource(R.string.maps_next_trip_description))
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(stringResource(R.string.maps_watch_next_trip), Modifier.weight(1f))
            Switch(checked = watching, onCheckedChange = { enabled ->
                message = null
                if (!enabled) MapsAttachment.cancelNextTripWatch()
                else if (!MapsAttachment.watchNextTrip()) message = R.string.maps_watch_unavailable
            })
        }
    }
    review?.let { offered ->
        EmbeddedTurnDialog(offered, onDismiss = { review = null }) { selected ->
            message = if (MapsAttachment.confirmEmbeddedTurn(offered, selected)) R.string.maps_symbol_saved else R.string.maps_symbol_changed
            review = null
            revision++
        }
    }
}

@Composable
internal fun EmbeddedMapsProbe(activity: Activity, onBack: () -> Unit) {
    val status by MapsProbe.state.collectAsStateWithLifecycle()
    var snapshot by remember(status.running) { mutableStateOf<String?>(null) }
    LifecycleResumeEffect(activity) {
        MapsProbe.checkExpiration()
        onPauseOrDispose { snapshot = null }
    }
    AppScreen(stringResource(R.string.maps_probe_title), onBack = onBack) {
        Text(stringResource(R.string.maps_embedded_probe_description))
        Button(onClick = { MapsProbe.start() }, enabled = !status.running, modifier = Modifier.fillMaxWidth()) {
            Text(stringResource(R.string.maps_probe_start))
        }
        OutlinedButton(onClick = {
            snapshot = MapsProbe.snapshot()
        }, enabled = status.running, modifier = Modifier.fillMaxWidth()) { Text(stringResource(R.string.maps_embedded_snapshot)) }
        OutlinedButton(onClick = {
            snapshot = MapsProbe.readTimeline()?.joinToString("\n") { "${it.elapsedMillis} ms: ${it.category}" }
        }, enabled = status.running, modifier = Modifier.fillMaxWidth()) { Text(stringResource(R.string.maps_probe_view_timeline)) }
        OutlinedButton(onClick = { MapsProbe.stop(); snapshot = null }, enabled = status.running, modifier = Modifier.fillMaxWidth()) {
            Text(stringResource(R.string.maps_probe_stop))
        }
        SelectionContainer { Text(status.diagnosticText) }
    }
    snapshot?.let { text ->
        AlertDialog(onDismissRequest = { snapshot = null },
            title = { Text(stringResource(R.string.maps_embedded_snapshot)) },
            text = { SelectionContainer { Text(text, Modifier.heightIn(max = 320.dp).verticalScroll(rememberScrollState())) } },
            confirmButton = { TextButton(onClick = { snapshot = null }) {
                Text(stringResource(R.string.maps_probe_snapshot_close))
            } },
        )
    }
}

@Composable
private fun EmbeddedTurnDialog(review: EmbeddedTurnReview, onDismiss: () -> Unit, onSave: (Maneuver) -> Unit) {
    var selected by remember(review) { mutableStateOf(review.suggestedManeuver) }
    var menu by remember { mutableStateOf(false) }
    var confirmed by remember(review) { mutableStateOf(false) }
    AlertDialog(onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.maps_compare_symbol)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(stringResource(R.string.maps_embedded_compare))
                Text(stringResource(R.string.maps_observed_distance, review.distanceMeters))
                Column {
                    OutlinedButton(onClick = { menu = true }) {
                        Text(selected?.let { maneuverLabel(it) } ?: stringResource(R.string.maps_choose_symbol))
                    }
                    DropdownMenu(menu, onDismissRequest = { menu = false }, modifier = Modifier.heightIn(max = 320.dp)) {
                        Maneuver.entries.filter(review.step::permitsMapping).forEach { maneuver ->
                            DropdownMenuItem(text = { Text(maneuverLabel(maneuver)) }, onClick = {
                                selected = maneuver; confirmed = false; menu = false
                            })
                        }
                    }
                }
                selected?.let { ManeuverCard(stringResource(R.string.maps_symbol_preview), Guidance(it, review.distanceMeters), "") }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(confirmed, onCheckedChange = { confirmed = it })
                    Text(stringResource(R.string.maps_symbol_confirmation))
                }
                Text(stringResource(R.string.maps_embedded_pod_gate))
            }
        },
        confirmButton = { TextButton(onClick = { selected?.let(onSave) }, enabled = confirmed && selected != null) {
            Text(stringResource(R.string.maps_save_symbol))
        } },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.maps_symbol_cancel)) } },
    )
}
