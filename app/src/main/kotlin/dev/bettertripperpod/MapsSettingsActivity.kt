package dev.bettertripperpod

import android.os.Bundle
import dev.bettertripperpod.integration.PodComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.bettertripperpod.core.model.Guidance
import dev.bettertripperpod.core.model.Maneuver
import dev.bettertripperpod.maps.CustomMapsSymbols
import dev.bettertripperpod.maps.MapsAttachment
import dev.bettertripperpod.ui.AppScreen
import dev.bettertripperpod.ui.AppTheme

/** Observations stay in memory; saved corrections contain no route text or destination. */
class MapsSettingsActivity : PodComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent { AppTheme { Settings() } }
    }

    @Composable
    private fun Settings() {
        if (dev.bettertripperpod.integration.PodEnvironment.isEmbedded()) {
            EmbeddedMapsSettings(this, ::finish)
            return
        }
        var revision by remember { mutableIntStateOf(0) }
        var message by remember { mutableStateOf<Int?>(null) }
        var offered by remember { mutableStateOf<CustomMapsSymbols.Review?>(null) }
        val watching by MapsAttachment.watchingNextTrip.collectAsStateWithLifecycle()
        val mappings = remember(revision) { CustomMapsSymbols.mappings(this) }
        LifecycleResumeEffect(Unit) {
            MapsAttachment.refresh()
            revision++
            onPauseOrDispose {}
        }
        AppScreen(stringResource(R.string.maps_settings_title), onBack = ::finish) {
            Text(stringResource(R.string.maps_next_trip_description))
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text(stringResource(R.string.maps_watch_next_trip), Modifier.weight(1f))
                Switch(checked = watching, onCheckedChange = { enabled ->
                    if (!enabled) MapsAttachment.cancelNextTripWatch()
                    else if (!MapsAttachment.watchNextTrip(this@MapsSettingsActivity)) message = R.string.maps_watch_unavailable
                })
            }
            HorizontalDivider()
            Text(stringResource(R.string.maps_custom_symbols_title), style = MaterialTheme.typography.titleMedium)
            Text(stringResource(R.string.maps_custom_symbols_description))
            Button(onClick = {
                offered = MapsAttachment.customSymbolForReview(this@MapsSettingsActivity)
                message = if (offered == null) R.string.maps_symbol_unavailable else null
            }, modifier = Modifier.fillMaxWidth()) { Text(stringResource(R.string.maps_capture_symbol)) }
            if (mappings.isEmpty()) Text(stringResource(R.string.maps_no_custom_symbols))
            mappings.forEach { mapping ->
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(maneuverLabel(mapping.maneuver), style = MaterialTheme.typography.titleSmall)
                    Text(stringResource(R.string.maps_saved_symbol, mapping.key.width, mapping.key.height, mapping.key.digest.take(12)))
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(stringResource(R.string.maps_mapping_enabled), Modifier.weight(1f))
                        Switch(checked = mapping.enabled, onCheckedChange = {
                            CustomMapsSymbols.setEnabled(this@MapsSettingsActivity, mapping.key, it)
                            revision++
                        })
                        TextButton(onClick = {
                            CustomMapsSymbols.remove(this@MapsSettingsActivity, mapping.key)
                            revision++
                        }) { Text(stringResource(R.string.maps_remove_symbol)) }
                    }
                }
                HorizontalDivider()
            }
            OutlinedButton(onClick = {
                CustomMapsSymbols.reset(this@MapsSettingsActivity)
                revision++
            }, enabled = mappings.isNotEmpty(), modifier = Modifier.fillMaxWidth()) {
                Text(stringResource(R.string.maps_reset_symbols))
            }
            message?.let { Text(stringResource(it)) }
        }
        offered?.let { review ->
            CustomSymbolDialog(review, onDismiss = { offered = null }) { maneuver ->
                val saved = MapsAttachment.saveCustomSymbol(this, review, maneuver)
                offered = null
                message = if (saved) R.string.maps_symbol_saved else R.string.maps_symbol_changed
                revision++
            }
        }
    }
}

@Composable
private fun CustomSymbolDialog(review: CustomMapsSymbols.Review, onDismiss: () -> Unit, onSave: (Maneuver) -> Unit) {
    var selected by remember(review) { mutableStateOf<Maneuver?>(null) }
    var menu by remember { mutableStateOf(false) }
    var confirmed by remember(review) { mutableStateOf(false) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.maps_compare_symbol)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Image(review.image.thumbnail.asImageBitmap(), stringResource(R.string.maps_captured_arrow), Modifier.size(96.dp))
                Text(stringResource(R.string.maps_observed_distance, review.distanceMeters))
                Column {
                    OutlinedButton(onClick = { menu = true }) {
                        Text(selected?.let { maneuverLabel(it) } ?: stringResource(R.string.maps_choose_symbol))
                    }
                    DropdownMenu(expanded = menu, onDismissRequest = { menu = false }, modifier = Modifier.heightIn(max = 320.dp)) {
                        Maneuver.entries.forEach { maneuver ->
                            DropdownMenuItem(text = { Text(maneuverLabel(maneuver)) }, onClick = {
                                selected = maneuver
                                confirmed = false
                                menu = false
                            })
                        }
                    }
                }
                selected?.let {
                    ManeuverCard(stringResource(R.string.maps_symbol_preview), Guidance(it, review.distanceMeters), "")
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(checked = confirmed, onCheckedChange = { confirmed = it })
                    Text(stringResource(R.string.maps_symbol_confirmation))
                }
                Text(stringResource(R.string.maps_symbol_pod_gate))
            }
        },
        confirmButton = {
            TextButton(onClick = { selected?.let(onSave) }, enabled = confirmed && selected != null) {
                Text(stringResource(R.string.maps_save_symbol))
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.maps_symbol_cancel)) } },
    )
}
