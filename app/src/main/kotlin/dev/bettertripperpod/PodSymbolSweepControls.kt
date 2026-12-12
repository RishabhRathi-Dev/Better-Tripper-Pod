package dev.bettertripperpod

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.Button
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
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
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.res.stringArrayResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import dev.bettertripperpod.ble.PodSymbolSweep
import dev.bettertripperpod.core.model.Maneuver
import dev.bettertripperpod.core.protocol.PodAppearance

@Composable
internal fun PodSymbolSweepControls(
    sweep: PodSymbolSweep.State?,
    report: String?,
    canStart: Boolean,
    onStart: () -> Unit,
    onStop: () -> Unit,
    onMarkFailed: (PodSymbolSweep.Token) -> Unit,
    onCopyReport: (String) -> Unit,
) {
    SectionTitle(stringResource(R.string.pod_sweep_title))
    if (sweep?.active == true) {
        val current = sweep.current
        val position = (sweep.activeIndex ?: 0) + 1
        Text(stringResource(R.string.pod_sweep_progress, position, sweep.results.size))
        LinearProgressIndicator(
            progress = { (position - 1).toFloat() / sweep.results.size.coerceAtLeast(1) },
            modifier = Modifier.fillMaxWidth(),
        )
        current?.let { result ->
            val sample = result.sample
            Surface(
                modifier = Modifier.fillMaxWidth().semantics { liveRegion = LiveRegionMode.Polite },
                color = MaterialTheme.colorScheme.surfaceContainerHigh,
                shape = MaterialTheme.shapes.large,
            ) {
                Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text(sweepSlotLabel(sample.slot), style = MaterialTheme.typography.titleMedium)
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(20.dp)) {
                        TurnGlyph(
                            sample.maneuver ?: Maneuver.STRAIGHT,
                            MaterialTheme.colorScheme.primary,
                            Modifier.size(88.dp).rotate((sample.sector?.ordinal ?: 0) * 45f),
                        )
                        Text(sweepSampleLabel(sample), style = MaterialTheme.typography.headlineSmall)
                    }
                    Text(stringResource(
                        R.string.pod_sweep_appearance,
                        stringResource(if (sweep.appearance == PodAppearance.DAY) R.string.pod_live_display_day else R.string.pod_live_display_night),
                    ))
                    Text(stringResource(when (sample.slot) {
                        PodSymbolSweep.Slot.CURRENT -> R.string.pod_sweep_check_current
                        PodSymbolSweep.Slot.FOLLOWING -> R.string.pod_sweep_check_following
                        PodSymbolSweep.Slot.COMPASS -> R.string.pod_sweep_check_compass
                    }), style = MaterialTheme.typography.bodyMedium)
                    Text(stringResource(if (result.completedAtMillis == null) R.string.pod_sweep_waiting_write
                        else R.string.pod_sweep_check_now), style = MaterialTheme.typography.bodySmall)
                }
            }
            val marked = result.visualOutcome == PodSymbolSweep.VisualOutcome.MISSING_OR_WRONG
            Button(
                onClick = { onMarkFailed(result.token) },
                enabled = result.completedAtMillis != null && !marked,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text(stringResource(if (marked) R.string.pod_sweep_marked else R.string.pod_sweep_mark_missing))
            }
        }
        OutlinedButton(onClick = onStop, modifier = Modifier.fillMaxWidth()) {
            Text(stringResource(R.string.pod_sweep_stop))
        }
        Text(stringResource(R.string.pod_sweep_active_help), style = MaterialTheme.typography.bodySmall)
        return
    }

    Text(stringResource(R.string.pod_sweep_description), style = MaterialTheme.typography.bodyMedium)
    Button(onClick = onStart, enabled = canStart, modifier = Modifier.fillMaxWidth()) {
        Text(stringResource(R.string.pod_sweep_start))
    }
    if (!canStart) Text(stringResource(R.string.pod_sweep_connection_needed), style = MaterialTheme.typography.bodySmall)

    if (sweep != null) {
        Text(stringResource(if (sweep.phase == PodSymbolSweep.Phase.COMPLETED) R.string.pod_sweep_complete
            else R.string.pod_sweep_stopped), style = MaterialTheme.typography.titleMedium)
        sweep.stopReason?.let { reason ->
            Text(stringResource(when (reason) {
                PodSymbolSweep.StopReason.USER_STOPPED -> R.string.pod_sweep_reason_user
                PodSymbolSweep.StopReason.LEFT_BENCH -> R.string.pod_sweep_reason_left
                PodSymbolSweep.StopReason.LINK_LOST -> R.string.pod_sweep_reason_link
                PodSymbolSweep.StopReason.WRITE_FAILED -> R.string.pod_sweep_reason_write
                PodSymbolSweep.StopReason.DEADLINE_EXCEEDED -> R.string.pod_sweep_reason_timeout
                PodSymbolSweep.StopReason.CONNECTION_CHANGED -> R.string.pod_sweep_reason_changed
                PodSymbolSweep.StopReason.CLOCK_INVALID -> R.string.pod_sweep_reason_clock
            }), style = MaterialTheme.typography.bodySmall)
        }
        val writeFailures = sweep.results.filter { it.writeOutcome == PodSymbolSweep.WriteOutcome.FAILED }
        val interrupted = sweep.results.count { it.writeOutcome == PodSymbolSweep.WriteOutcome.INTERRUPTED }
        val marked = sweep.results.filter { it.visualOutcome == PodSymbolSweep.VisualOutcome.MISSING_OR_WRONG }
        val unreviewed = sweep.results.count {
            it.writeOutcome == PodSymbolSweep.WriteOutcome.COMPLETED && it.visualOutcome == PodSymbolSweep.VisualOutcome.NOT_REVIEWED
        }
        val notSent = sweep.results.count { it.writeOutcome == PodSymbolSweep.WriteOutcome.NOT_ATTEMPTED }
        Text(stringResource(R.string.pod_sweep_write_failures, writeFailures.size))
        if (interrupted > 0) Text(stringResource(R.string.pod_sweep_interrupted, interrupted))
        Text(stringResource(R.string.pod_sweep_visual_failures, marked.size))
        Text(stringResource(R.string.pod_sweep_unreviewed, unreviewed))
        if (notSent > 0) Text(stringResource(R.string.pod_sweep_not_sent, notSent))
        for (result in writeFailures) {
            Text(stringResource(R.string.pod_sweep_write_failure_item,
                sweepSlotLabel(result.sample.slot), sweepSampleLabel(result.sample)), style = MaterialTheme.typography.bodySmall)
        }
        for (result in marked) {
            Text(stringResource(R.string.pod_sweep_visual_failure_item,
                sweepSlotLabel(result.sample.slot), sweepSampleLabel(result.sample)), style = MaterialTheme.typography.bodySmall)
        }
    }
    if (report != null) {
        Text(stringResource(R.string.pod_sweep_result_limit), style = MaterialTheme.typography.bodySmall)
        OutlinedButton(onClick = { onCopyReport(report) }, modifier = Modifier.fillMaxWidth()) {
            Text(stringResource(R.string.pod_sweep_copy_report))
        }
        var expanded by remember(report) { mutableStateOf(sweep == null) }
        TextButton(onClick = { expanded = !expanded }) {
            Text(stringResource(if (expanded) R.string.pod_sweep_hide_report else R.string.pod_sweep_show_report))
        }
        if (expanded) SelectionContainer { Text(report, style = MaterialTheme.typography.bodySmall) }
    }
}

@Composable
private fun sweepSlotLabel(slot: PodSymbolSweep.Slot): String = stringResource(when (slot) {
    PodSymbolSweep.Slot.CURRENT -> R.string.pod_sweep_slot_current
    PodSymbolSweep.Slot.FOLLOWING -> R.string.pod_sweep_slot_following
    PodSymbolSweep.Slot.COMPASS -> R.string.pod_sweep_slot_compass
})

@Composable
private fun sweepSampleLabel(sample: PodSymbolSweep.Sample): String = sample.maneuver?.let { maneuverLabel(it) }
    ?: stringArrayResource(R.array.pod_preview_sectors)[checkNotNull(sample.sector).ordinal]
