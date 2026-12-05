package dev.bettertripperpod

import android.app.Activity
import android.content.Intent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp

@Composable
internal fun VariantTools(activity: Activity) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        HorizontalDivider()
        SectionTitle(stringResource(R.string.probe_heading))
        OutlinedButton(
            onClick = { activity.startActivity(Intent(activity, RouteTestActivity::class.java)) },
            modifier = Modifier.fillMaxWidth(),
        ) {
            Text(stringResource(R.string.route_test_title))
        }
        OutlinedButton(
            onClick = { activity.startActivity(Intent(activity, MapsProbeActivity::class.java)) },
            modifier = Modifier.fillMaxWidth(),
        ) {
            Text(stringResource(R.string.maps_probe_title))
        }
        OutlinedButton(
            onClick = { activity.startActivity(Intent(activity, PodBenchActivity::class.java)) },
            modifier = Modifier.fillMaxWidth(),
        ) {
            Text(stringResource(R.string.pod_probe_title))
        }
        OutlinedButton(
            onClick = { activity.startActivity(Intent(activity, PodHardwareActivity::class.java)) },
            modifier = Modifier.fillMaxWidth(),
        ) {
            Text(stringResource(R.string.pod_hardware_title))
        }
        OutlinedButton(
            onClick = { activity.startActivity(Intent(activity, PodDisplayPreviewActivity::class.java)) },
            modifier = Modifier.fillMaxWidth(),
        ) {
            Text(stringResource(R.string.pod_display_preview_title))
        }
        OutlinedButton(
            onClick = { activity.startActivity(Intent(activity, PodSessionPreviewActivity::class.java)) },
            modifier = Modifier.fillMaxWidth(),
        ) {
            Text(stringResource(R.string.session_preview_title))
        }
    }
}
