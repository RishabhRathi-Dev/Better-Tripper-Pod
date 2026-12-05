package dev.bettertripperpod

import android.app.Activity
import android.content.Intent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.SecondaryTabRow
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import dev.bettertripperpod.ble.PodHardwareService
import dev.bettertripperpod.ui.AppScreen

private enum class HomeTab(val label: Int) {
    POD_CONTROLS(R.string.pod_controls_tab),
    DIAGNOSTICS(R.string.pod_diagnostics_tab),
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun VariantHome(activity: Activity, podContent: @Composable ColumnScope.() -> Unit) {
    var selectedTab by rememberSaveable { mutableStateOf(HomeTab.POD_CONTROLS) }
    val podScroll = rememberScrollState()
    val diagnosticsScroll = rememberScrollState()

    LifecycleResumeEffect(activity) {
        PodHardwareService.foreground(activity)
        onPauseOrDispose {}
    }

    AppScreen(
        title = stringResource(R.string.app_name),
        scrollState = if (selectedTab == HomeTab.POD_CONTROLS) podScroll else diagnosticsScroll,
        fixedHeader = {
            Box(modifier = Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                SecondaryTabRow(
                    selectedTabIndex = selectedTab.ordinal,
                    modifier = Modifier.widthIn(max = 560.dp).fillMaxWidth(),
                ) {
                    for (tab in HomeTab.entries) {
                        Tab(
                            selected = selectedTab == tab,
                            onClick = { selectedTab = tab },
                            text = { Text(stringResource(tab.label)) },
                        )
                    }
                }
            }
        },
    ) {
        when (selectedTab) {
            HomeTab.POD_CONTROLS -> podContent()
            HomeTab.DIAGNOSTICS -> DiagnosticsTools(activity)
        }
    }
}

@Composable
private fun DiagnosticsTools(activity: Activity) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        ToolButton(activity, PodBenchActivity::class.java, R.string.pod_probe_title)
        ToolButton(activity, MapsProbeActivity::class.java, R.string.maps_probe_title)
        ToolButton(activity, PodConnectionLogActivity::class.java, R.string.pod_connection_log_title)
        ToolButton(activity, RouteTestActivity::class.java, R.string.route_test_title)
        ToolButton(activity, PodDisplayPreviewActivity::class.java, R.string.pod_display_preview_title)
        ToolButton(activity, PodSessionPreviewActivity::class.java, R.string.session_preview_title)
    }
}

@Composable
private fun ToolButton(activity: Activity, screen: Class<out Activity>, label: Int) {
    OutlinedButton(
        onClick = { activity.startActivity(Intent(activity, screen)) },
        modifier = Modifier.fillMaxWidth(),
    ) {
        Text(stringResource(label))
    }
}

@Composable
internal fun VariantPodStatus() = Unit
