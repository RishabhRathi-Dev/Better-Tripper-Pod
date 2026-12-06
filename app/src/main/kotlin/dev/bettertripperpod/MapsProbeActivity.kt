package dev.bettertripperpod

import android.content.ActivityNotFoundException
import android.os.Bundle
import android.widget.Toast
import dev.bettertripperpod.integration.PodComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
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
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.bettertripperpod.maps.MapsAttachment
import dev.bettertripperpod.maps.MapsProbe
import dev.bettertripperpod.maps.MapsProbeSnapshot
import dev.bettertripperpod.maps.MapsProbeTimeline
import dev.bettertripperpod.maps.TargetMapsApproval
import dev.bettertripperpod.ui.AppScreen
import dev.bettertripperpod.ui.AppTheme

class MapsProbeActivity : PodComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            AppTheme {
                if (dev.bettertripperpod.integration.PodEnvironment.isEmbedded()) {
                    EmbeddedMapsProbe(this, ::finish)
                    return@AppTheme
                }
                val status by MapsProbe.state.collectAsStateWithLifecycle()
                var showSnapshot by remember { mutableStateOf(false) }
                var timeline by remember(status.running) { mutableStateOf<MapsProbeTimeline?>(null) }
                var review by remember { mutableStateOf<TargetMapsApproval.Review?>(null) }
                LifecycleEventEffect(Lifecycle.Event.ON_STOP) {
                    timeline = null
                    review = null
                }
                AppScreen(title = stringResource(R.string.maps_probe_title), onBack = ::finish) {
                    Text(stringResource(R.string.maps_probe_description))
                    OutlinedButton(onClick = ::openNotificationAccess, modifier = Modifier.fillMaxWidth()) {
                        Text(stringResource(R.string.maps_notification_access))
                    }
                    Button(
                        onClick = ::startProbe,
                        enabled = status.listenerConnected && !status.running,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text(stringResource(R.string.maps_probe_start))
                    }
                    OutlinedButton(
                        onClick = { showSnapshot = inspectActiveNotifications() },
                        enabled = status.running && !status.inspectingActiveNotifications,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text(stringResource(R.string.maps_probe_inspect_active))
                    }
                    OutlinedButton(
                        onClick = {
                            review = MapsAttachment.currentTurnForReview(this@MapsProbeActivity)
                            if (review == null) showMessage(R.string.maps_phone_review_unavailable)
                        },
                        enabled = status.running,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text(stringResource(R.string.maps_phone_review))
                    }
                    OutlinedButton(
                        onClick = {
                            timeline = MapsProbe.readTimeline()
                            if (timeline == null) {
                                Toast.makeText(
                                    this@MapsProbeActivity,
                                    R.string.maps_probe_timeline_unavailable,
                                    Toast.LENGTH_SHORT,
                                ).show()
                            }
                        },
                        enabled = status.running,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text(stringResource(R.string.maps_probe_view_timeline))
                    }
                    OutlinedButton(
                        onClick = MapsProbe::stop,
                        enabled = status.running,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text(stringResource(R.string.maps_probe_stop))
                    }
                    Diagnostics(status.diagnosticText)
                }
                if (showSnapshot) {
                    SnapshotDialog(status.activeSnapshot) {
                        showSnapshot = false
                        MapsProbe.dismissActiveSnapshot()
                    }
                }
                timeline?.let { TimelineDialog(it) { timeline = null } }
                review?.let { offered ->
                    PhoneTurnDialog(offered, onClose = { review = null }) {
                        val accepted = MapsAttachment.confirmPhoneTurn(this@MapsProbeActivity, offered)
                        showMessage(if (accepted) R.string.maps_phone_review_confirmed else R.string.maps_phone_review_changed)
                        review = null
                    }
                }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        MapsProbe.checkExpiration()
    }

    private fun openNotificationAccess() {
        try {
            startActivity(MapsProbe.notificationAccessIntent())
        } catch (_: ActivityNotFoundException) {
            Toast.makeText(this, R.string.maps_settings_unavailable, Toast.LENGTH_LONG).show()
        }
    }

    private fun startProbe() {
        if (!MapsProbe.start(this)) {
            Toast.makeText(this, R.string.maps_probe_wait, Toast.LENGTH_LONG).show()
        }
    }

    private fun showMessage(message: Int) {
        Toast.makeText(this, message, Toast.LENGTH_SHORT).show()
    }

    private fun inspectActiveNotifications(): Boolean {
        val started = MapsProbe.inspectActiveNotifications(this)
        if (!started) {
            Toast.makeText(this, R.string.maps_probe_snapshot_unavailable, Toast.LENGTH_SHORT).show()
        }
        return started
    }
}

@Composable
internal fun PhoneTurnDialog(review: TargetMapsApproval.Review, onClose: () -> Unit, onConfirm: () -> Unit) {
    val guidance = review.guidance
    AlertDialog(
        onDismissRequest = onClose,
        title = { Text(stringResource(R.string.maps_phone_review)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(stringResource(R.string.guidance_current, maneuverLabel(guidance.maneuver), guidance.distanceMeters))
                Text(stringResource(R.string.maps_phone_review_instructions))
            }
        },
        confirmButton = { TextButton(onClick = onConfirm) { Text(stringResource(R.string.maps_phone_review_match)) } },
        dismissButton = { TextButton(onClick = onClose) { Text(stringResource(R.string.maps_probe_snapshot_close)) } },
    )
}

@Composable
private fun SnapshotDialog(snapshot: MapsProbeSnapshot?, onClose: () -> Unit) {
    AlertDialog(
        onDismissRequest = onClose,
        title = { Text(stringResource(R.string.maps_probe_snapshot_title)) },
        text = {
            SelectionContainer {
                Column(
                    modifier = Modifier.heightIn(max = 320.dp).verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Text(snapshot?.heading ?: stringResource(R.string.maps_probe_snapshot_unavailable))
                    snapshot?.observations.orEmpty().forEach { observation ->
                        HorizontalDivider()
                        Text(observation.timeline)
                        observation.bitmap?.let { bitmap ->
                            Image(
                                bitmap = remember(bitmap) { bitmap.thumbnail.asImageBitmap() },
                                contentDescription = stringResource(R.string.maps_probe_snapshot_bitmap),
                                modifier = Modifier.size(64.dp)
                                    .background(Color(0xFF7D8280), MaterialTheme.shapes.small)
                                    .padding(4.dp),
                            )
                        }
                        Text((observation.hints + observation.details).joinToString("\n"))
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onClose) { Text(stringResource(R.string.maps_probe_snapshot_close)) }
        },
    )
}

@Composable
private fun TimelineDialog(timeline: MapsProbeTimeline, onClose: () -> Unit) {
    val context = LocalContext.current
    val rows = timeline.events.joinToString(separator = "\n\n") { event ->
        val source = event.source?.let { context.getString(R.string.maps_probe_timeline_source, it) }
            ?: context.getString(R.string.maps_probe_timeline_unknown_source)
        val kind = event.removalReason?.let { context.getString(R.string.maps_probe_timeline_removal, it) }
            ?: context.getString(R.string.maps_probe_timeline_post, event.sameWhenAsPreviousPost?.toString() ?: "—")
        val locus = event.locus?.let { context.getString(R.string.maps_probe_timeline_locus, it) }
            ?: context.getString(R.string.maps_probe_timeline_no_locus)
        context.getString(
            R.string.maps_probe_timeline_row,
            event.sequence, event.elapsedMillis, kind, source, event.screen, event.category, event.flags, locus,
        )
    }
    AlertDialog(
        onDismissRequest = onClose,
        title = { Text(stringResource(R.string.maps_probe_timeline_title)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(stringResource(R.string.maps_probe_timeline_summary, timeline.elapsedMillis, timeline.droppedCallbacks))
                SelectionContainer {
                    Text(
                        text = rows.ifEmpty { stringResource(R.string.maps_probe_timeline_empty) },
                        modifier = Modifier.heightIn(max = 320.dp)
                            .verticalScroll(rememberScrollState(), reverseScrolling = true),
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onClose) { Text(stringResource(R.string.maps_probe_snapshot_close)) }
        },
    )
}

@Composable
private fun Diagnostics(text: String) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.medium,
        color = MaterialTheme.colorScheme.surfaceContainer,
    ) {
        SelectionContainer {
            Text(text = text, modifier = Modifier.padding(16.dp), style = MaterialTheme.typography.bodyMedium)
        }
    }
}
