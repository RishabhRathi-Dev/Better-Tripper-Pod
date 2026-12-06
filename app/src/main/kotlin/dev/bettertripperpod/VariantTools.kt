package dev.bettertripperpod

import android.app.Activity
import android.content.Intent
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SecondaryTabRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import dev.bettertripperpod.ble.PodHardwareService
import dev.bettertripperpod.core.model.Maneuver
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
        onBack = if (dev.bettertripperpod.integration.PodEnvironment.isEmbedded()) ({ activity.finish() }) else null,
        titleIcon = {
            val colors = MaterialTheme.colorScheme
            Surface(color = colors.primary, shape = RoundedCornerShape(9.dp)) {
                TurnGlyph(Maneuver.RIGHT, colors.onPrimary, Modifier.padding(5.dp).size(22.dp))
            }
        },
        actions = {
            TextButton(onClick = { activity.startActivity(Intent(activity, MapsSettingsActivity::class.java)) }) {
                Text(stringResource(R.string.maps_preferences))
            }
            AppearanceAction()
        },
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
    DiagnosticsSection(activity, R.string.pod_diagnostics_pod, listOf(
        Tool.BENCH, Tool.LOG, Tool.DISPLAY, Tool.SESSION,
    ))
    DiagnosticsSection(activity, R.string.pod_diagnostics_maps, listOf(Tool.DRIVE, Tool.MAPS))
}

private enum class Tool(val screen: Class<out Activity>, val label: Int, val description: Int) {
    BENCH(PodBenchActivity::class.java, R.string.pod_probe_title, R.string.pod_diagnostics_bench_summary),
    LOG(PodConnectionLogActivity::class.java, R.string.pod_connection_log_title, R.string.pod_diagnostics_log_summary),
    DISPLAY(PodDisplayPreviewActivity::class.java, R.string.pod_display_preview_title, R.string.pod_diagnostics_display_summary),
    SESSION(PodSessionPreviewActivity::class.java, R.string.session_preview_title, R.string.pod_diagnostics_session_summary),
    DRIVE(RouteTestActivity::class.java, R.string.route_test_title, R.string.pod_diagnostics_drive_summary),
    MAPS(MapsProbeActivity::class.java, R.string.maps_probe_title, R.string.pod_diagnostics_maps_summary),
}

@Composable
private fun DiagnosticsSection(activity: Activity, title: Int, tools: List<Tool>) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        SectionTitle(stringResource(title))
        val colors = MaterialTheme.colorScheme
        Surface(
            modifier = Modifier.fillMaxWidth(),
            shape = MaterialTheme.shapes.large,
            border = BorderStroke(1.dp, colors.outline.copy(alpha = 0.28f)),
        ) {
            Column {
                tools.forEachIndexed { index, tool ->
                    val label = stringResource(tool.label)
                    if (index > 0) HorizontalDivider(
                        modifier = Modifier.padding(start = 64.dp, end = 14.dp),
                        color = colors.outline.copy(alpha = 0.22f),
                    )
                    Surface(
                        onClick = { activity.startActivity(Intent(activity, tool.screen)) },
                        modifier = Modifier.semantics { contentDescription = label },
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth().heightIn(min = 66.dp).padding(horizontal = 14.dp, vertical = 9.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            Surface(color = colors.primaryContainer, shape = MaterialTheme.shapes.small) {
                                Box(Modifier.size(36.dp), contentAlignment = Alignment.Center) { ToolIcon(tool) }
                            }
                            Column(Modifier.weight(1f)) {
                                Text(
                                    label,
                                    modifier = Modifier.clearAndSetSemantics {},
                                    style = MaterialTheme.typography.titleSmall,
                                    fontWeight = FontWeight.SemiBold,
                                )
                                Text(
                                    stringResource(tool.description),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = colors.onSurfaceVariant,
                                )
                            }
                            ForwardGlyph()
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ToolIcon(tool: Tool) {
    val color = MaterialTheme.colorScheme.primary
    if (tool == Tool.DRIVE || tool == Tool.MAPS) {
        TurnGlyph(if (tool == Tool.DRIVE) Maneuver.RIGHT else null, color, Modifier.size(20.dp))
        return
    }
    Canvas(Modifier.size(22.dp)) {
        glyphGrid {
            when (tool) {
                Tool.BENCH -> {
                    drawCircle(color, 8f, Offset(12f, 12f), style = Stroke(1.6f))
                    drawCircle(color, 2f, Offset(12f, 15.5f))
                    drawLine(color, Offset(12f, 15.5f), Offset(16f, 8f), 1.6f, StrokeCap.Round)
                    drawArc(color, 200f, 140f, false, Offset(6.8f, 6.8f), Size(10.4f, 10.4f), style = Stroke(1.4f))
                }
                Tool.LOG -> {
                    for (i in 0..2) {
                        val y = 7f + i * 5f
                        drawCircle(color, 1.1f, Offset(5f, y))
                        drawLine(color, Offset(9f, y), Offset(19f - i * 2f, y), 1.7f, StrokeCap.Round)
                    }
                }
                Tool.DISPLAY -> {
                    drawCircle(color, 8f, Offset(12f, 12f), style = Stroke(1.6f))
                    val needle = Path().apply {
                        moveTo(9f, 15f)
                        lineTo(11f, 11f)
                        lineTo(15f, 9f)
                        lineTo(13f, 13f)
                        close()
                    }
                    drawPath(needle, color, style = Stroke(1.5f, join = StrokeJoin.Round))
                }
                Tool.SESSION -> {
                    drawCircle(color, 2.3f, Offset(6.5f, 12f), style = Stroke(1.6f))
                    drawCircle(color, 2.3f, Offset(17.5f, 12f), style = Stroke(1.6f))
                    drawLine(color, Offset(9f, 12f), Offset(15f, 12f), 1.6f, StrokeCap.Round)
                }
                Tool.DRIVE, Tool.MAPS -> Unit
            }
        }
    }
}

@Composable
internal fun ForwardGlyph() {
    val color = MaterialTheme.colorScheme.onSurfaceVariant
    Canvas(Modifier.size(16.dp)) {
        glyphGrid {
            val forward = if (layoutDirection == LayoutDirection.Ltr) 1f else -1f
            val chevron = Path().apply {
                moveTo(12f - 3f * forward, 6f)
                lineTo(12f + 3f * forward, 12f)
                lineTo(12f - 3f * forward, 18f)
            }
            drawPath(chevron, color, style = Stroke(2f, cap = StrokeCap.Round, join = StrokeJoin.Round))
        }
    }
}
