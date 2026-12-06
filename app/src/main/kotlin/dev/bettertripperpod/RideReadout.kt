package dev.bettertripperpod

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.MotionDurationScale
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import dev.bettertripperpod.ble.PodBenchTransport
import dev.bettertripperpod.ble.PodBenchTransport.Phase
import dev.bettertripperpod.ble.PodHardwareState
import dev.bettertripperpod.core.model.Guidance
import dev.bettertripperpod.core.model.Maneuver

@Composable
internal fun ManeuverCard(title: String, guidance: Guidance?, unavailable: String = "") {
    val colors = MaterialTheme.colorScheme
    val dark = colors.surface.luminance() < 0.5f
    val foreground = if (dark) colors.onSurface else colors.inverseOnSurface
    val accent = if (dark) colors.primary else colors.inversePrimary
    Surface(
        modifier = Modifier.fillMaxWidth(),
        color = if (dark) colors.surfaceContainer else colors.inverseSurface,
        contentColor = foreground,
        shape = MaterialTheme.shapes.large,
    ) {
        Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            SectionTitle(title)
            val maneuver = guidance?.maneuver
            val alpha = changeAnimation(maneuver, start = 0.65f, durationMillis = 145)
            val label = maneuver?.let { maneuverLabel(it) }
            val accessibleTurn = if (guidance != null && label != null) {
                stringResource(R.string.guidance_current, label, guidance.distanceMeters)
            } else null
            Row(
                modifier = if (accessibleTurn == null) Modifier else Modifier.clearAndSetSemantics {
                    contentDescription = accessibleTurn
                },
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                Box(
                    modifier = Modifier.size(68.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Canvas(Modifier.matchParentSize()) {
                        drawCircle(accent.copy(alpha = 0.19f), style = Stroke(1.dp.toPx()))
                        drawArc(accent.copy(alpha = 0.55f), 202f, 136f, false, style = Stroke(2.dp.toPx(), cap = StrokeCap.Round))
                    }
                    TurnGlyph(maneuver, accent, Modifier.size(40.dp).graphicsLayer {
                        // The new cue is the only cue in the tree, including during a turn change.
                        this.alpha = if (maneuver == null) 1f else alpha.value
                    })
                }
                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    if (guidance != null && label != null) {
                        Text(label, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                            DistanceGlyph(accent, Modifier.size(20.dp))
                            Text(
                                stringResource(R.string.guidance_distance_meters, guidance.distanceMeters),
                                style = MaterialTheme.typography.headlineLarge.copy(fontFeatureSettings = "tnum"),
                                fontWeight = FontWeight.Bold,
                            )
                        }
                    } else {
                        Text(
                            unavailable,
                            style = MaterialTheme.typography.bodyLarge,
                            modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                        )
                    }
                }
            }
        }
    }
}

@Composable
internal fun TurnGlyph(maneuver: Maneuver?, color: Color, modifier: Modifier) {
    Canvas(modifier) {
        glyphGrid {
            val route = Path()
            when (maneuver) {
                Maneuver.STRAIGHT -> {
                    route.moveTo(12f, 20f)
                    route.lineTo(12f, 4f)
                    route.drawArrowHead(12f, 4f, 7.5f, 8.5f, 16.5f, 8.5f)
                }
                Maneuver.LEFT, Maneuver.RIGHT -> {
                    val direction = if (maneuver == Maneuver.RIGHT) 1f else -1f
                    val stem = 12f - 5f * direction
                    val tip = 12f + 8f * direction
                    route.moveTo(stem, 20f)
                    route.lineTo(stem, 12f)
                    route.quadraticTo(stem, 8f, stem + 4f * direction, 8f)
                    route.lineTo(tip, 8f)
                    route.drawArrowHead(tip, 8f, tip - 4f * direction, 4f, tip - 4f * direction, 12f)
                }
                Maneuver.DESTINATION -> {
                    route.moveTo(6f, 21f)
                    route.lineTo(6f, 4f)
                    route.lineTo(19f, 4f)
                    route.lineTo(19f, 13f)
                    route.lineTo(6f, 13f)
                    drawRect(color, Offset(7f, 5f), Size(5.5f, 3.5f))
                    drawRect(color, Offset(12.5f, 8.5f), Size(5.5f, 3.5f))
                }
                null -> {
                    drawCircle(color, 1.6f, Offset(5f, 18.5f))
                    drawCircle(color, 2.5f, Offset(19f, 5.5f), style = Stroke(1.5f))
                    route.moveTo(9f, 18.5f)
                    route.quadraticTo(12f, 18.5f, 12f, 15.5f)
                    route.lineTo(12f, 8.5f)
                    route.quadraticTo(12f, 5.5f, 14.5f, 5.5f)
                }
                else -> drawExpandedManeuver(maneuver, color, route)
            }
            drawPath(route, color, style = Stroke(if (maneuver == null) 1.8f else 2.2f, cap = StrokeCap.Round, join = StrokeJoin.Round))
        }
    }
}

private fun DrawScope.drawExpandedManeuver(maneuver: Maneuver, color: Color, path: Path) {
    val clockwise = maneuver.name.startsWith("CLOCKWISE_")
    when {
        "ROUNDABOUT" in maneuver.name -> {
            drawArc(color, 90f, if (clockwise) 285f else -285f, false,
                Offset(4f, 4f), Size(16f, 16f), style = Stroke(2f, cap = StrokeCap.Round))
            val x = if (clockwise) 19.7f else 4.3f
            path.drawArrowHead(x, 13.5f, x - 3f, 11.5f, x + 1f, 10f)
            val paint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
                this.color = color.toArgb(); textSize = 9f; textAlign = android.graphics.Paint.Align.CENTER
                typeface = android.graphics.Typeface.DEFAULT_BOLD
            }
            drawContext.canvas.nativeCanvas.drawText(maneuver.name.substringAfterLast('_'), 12f, 15f, paint)
        }
        "U_TURN" in maneuver.name -> {
            val sign = if (clockwise) 1f else -1f
            val start = 12f - 5f * sign
            val end = 12f + 5f * sign
            path.moveTo(start, 21f); path.lineTo(start, 10f)
            path.cubicTo(start, 2f, end, 2f, end, 10f); path.lineTo(end, 16f)
            path.drawArrowHead(end, 16f, end - 3f, 12f, end + 3f, 12f)
        }
        else -> {
            val sign = if (maneuver.name.endsWith("LEFT")) -1f else 1f
            val sharp = maneuver.name.startsWith("SHARP")
            val tipX = 12f + 8f * sign
            val tipY = if (sharp) 15f else 4f
            path.moveTo(12f, 21f); path.lineTo(12f, 12f); path.lineTo(tipX, tipY)
            path.drawArrowHead(tipX, tipY, tipX - 4f * sign, tipY, tipX, tipY + if (sharp) -4f else 4f)
            if (maneuver.name.startsWith("KEEP") || maneuver.name.startsWith("EXIT")) {
                drawLine(color.copy(alpha = 0.4f), Offset(12f, 12f), Offset(12f, 3f), 1.6f, StrokeCap.Round)
            }
        }
    }
}

private fun Path.drawArrowHead(tipX: Float, tipY: Float, startX: Float, startY: Float, endX: Float, endY: Float) {
    moveTo(startX, startY)
    lineTo(tipX, tipY)
    lineTo(endX, endY)
}

@Composable
private fun DistanceGlyph(color: Color, modifier: Modifier) {
    Canvas(modifier) {
        glyphGrid {
            drawLine(color, Offset(3f, 16f), Offset(21f, 16f), 1.6f, StrokeCap.Round)
            for (tick in 0..4) {
                val x = 3f + 4.5f * tick
                drawLine(color, Offset(x, if (tick % 2 == 0) 7f else 11f), Offset(x, 16f), 1.6f, StrokeCap.Round)
            }
        }
    }
}

internal enum class ConnectionSignal { IDLE, BUSY, READY, ATTENTION }

internal fun Phase.connectionSignal() = when (this) {
    Phase.IDLE -> ConnectionSignal.IDLE
    Phase.ERROR, Phase.SELECT, Phase.AWAITING_PIN, Phase.PROVISIONAL -> ConnectionSignal.ATTENTION
    Phase.READY -> ConnectionSignal.READY
    else -> ConnectionSignal.BUSY
}

@Composable
internal fun connectionLabel(hardware: PodHardwareState, bench: PodBenchTransport.State?): String = stringResource(
    when {
        hardware.active && hardware.link?.phase == Phase.READY -> R.string.pod_hardware_connected
        hardware.active && hardware.link?.phase == Phase.RETRY_WAIT -> R.string.pod_hardware_reconnecting
        hardware.active -> R.string.pod_hardware_connecting
        bench?.phase == Phase.READY -> R.string.pod_hardware_bench_connected
        bench?.phase == Phase.RETRY_WAIT -> R.string.pod_hardware_reconnecting
        bench?.phase?.connectionSignal() == ConnectionSignal.BUSY -> R.string.pod_hardware_connecting
        bench?.phase?.connectionSignal() == ConnectionSignal.ATTENTION && bench.phase != Phase.ERROR ->
            R.string.pod_hardware_bench_setup
        else -> R.string.pod_hardware_disconnected
    },
)

@Composable
internal fun ConnectionReadout(label: String, signal: ConnectionSignal, modifier: Modifier = Modifier) {
    Row(
        modifier = modifier.semantics { liveRegion = LiveRegionMode.Polite },
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        ConnectionGlyph(signal)
        Text(label, style = MaterialTheme.typography.bodyMedium)
    }
}

@Composable
private fun ConnectionGlyph(signal: ConnectionSignal) {
    val colors = MaterialTheme.colorScheme
    val color = when (signal) {
        ConnectionSignal.IDLE -> colors.onSurfaceVariant
        ConnectionSignal.BUSY, ConnectionSignal.READY -> colors.primary
        ConnectionSignal.ATTENTION -> colors.error
    }
    val emphasis = changeAnimation(signal, start = 0.68f, durationMillis = 200)
    Canvas(Modifier.size(18.dp)) {
        val radius = size.minDimension / 2f
        drawCircle(color.copy(alpha = 0.75f), radius = radius * 0.86f, style = Stroke(1.dp.toPx()))
        when (signal) {
            ConnectionSignal.IDLE -> Unit
            ConnectionSignal.BUSY -> drawArc(
                color, 205f, 85f * emphasis.value, false,
                topLeft = Offset(radius * 0.22f, radius * 0.22f),
                size = Size(radius * 1.56f, radius * 1.56f),
                style = Stroke(2.dp.toPx(), cap = StrokeCap.Round),
            )
            ConnectionSignal.READY -> drawCircle(color, radius = radius * 0.48f * emphasis.value)
            ConnectionSignal.ATTENTION -> drawLine(color, center.copy(y = radius * 0.55f), center, 1.6.dp.toPx(), StrokeCap.Round).also {
                drawCircle(color, radius = 0.8.dp.toPx(), center = center.copy(y = radius * 1.39f))
            }
        }
    }
}

@Composable
private fun <T> changeAnimation(value: T, start: Float, durationMillis: Int): Animatable<Float, *> {
    val fraction = remember { Animatable(1f) }
    var previous by remember { mutableStateOf(value) }
    LaunchedEffect(value) {
        if (value != previous && coroutineContext[MotionDurationScale]?.scaleFactor != 0f) {
            previous = value
            fraction.snapTo(start)
            fraction.animateTo(1f, tween(durationMillis))
        } else {
            previous = value
            fraction.snapTo(1f)
        }
    }
    return fraction
}

internal fun DrawScope.glyphGrid(content: DrawScope.() -> Unit) {
    scale(scaleX = size.width / 24f, scaleY = size.height / 24f, pivot = Offset.Zero, block = content)
}
