package dev.bettertripperpod

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp

/** Display-relative guidance only: selection still uses the existing saved sensor basis. */
@Composable
internal fun MountCalibrationGuide(forwardEdge: Int, onForwardEdgeChange: (Int) -> Unit) {
    val labels = listOf(R.string.compass_mount_edge_top, R.string.compass_mount_edge_right,
        R.string.compass_mount_edge_bottom, R.string.compass_mount_edge_left)
    val windowSize = LocalWindowInfo.current.containerSize
    val landscape = windowSize.width > windowSize.height
    val selectedLabel = stringResource(labels[forwardEdge])
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        if (maxWidth >= 520.dp) {
            Row(horizontalArrangement = Arrangement.spacedBy(20.dp), verticalAlignment = Alignment.CenterVertically) {
                MountCalibrationIllustration(forwardEdge, landscape, selectedLabel, Modifier.weight(1f))
                MountForwardEdgeChoices(forwardEdge, labels, onForwardEdgeChange, Modifier.weight(1f))
            }
        } else {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                MountCalibrationIllustration(forwardEdge, landscape, selectedLabel, Modifier.fillMaxWidth())
                MountForwardEdgeChoices(forwardEdge, labels, onForwardEdgeChange, Modifier.fillMaxWidth())
            }
        }
    }
}

@Composable
private fun MountForwardEdgeChoices(
    forwardEdge: Int,
    labels: List<Int>,
    onForwardEdgeChange: (Int) -> Unit,
    modifier: Modifier,
) {
    Column(modifier.selectableGroup()) {
        Text(stringResource(R.string.compass_mount_forward_edge), style = MaterialTheme.typography.titleSmall)
        labels.forEachIndexed { index, label ->
            Row(
                Modifier.fillMaxWidth().heightIn(min = 48.dp).selectable(
                    selected = forwardEdge == index,
                    role = Role.RadioButton,
                    onClick = { onForwardEdgeChange(index) },
                ),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                RadioButton(selected = forwardEdge == index, onClick = null)
                Text(stringResource(label), modifier = Modifier.weight(1f))
            }
        }
    }
}

@Composable
private fun MountCalibrationIllustration(
    forwardEdge: Int,
    landscape: Boolean,
    selectedLabel: String,
    modifier: Modifier,
) {
    val colors = MaterialTheme.colorScheme
    val description = stringResource(R.string.compass_mount_diagram_description, selectedLabel)
    Surface(modifier, color = colors.surfaceContainerHigh, shape = RoundedCornerShape(16.dp)) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Box(contentAlignment = Alignment.Center) {
                Canvas(
                    Modifier.fillMaxWidth().height(if (landscape) 176.dp else 216.dp)
                        .semantics { contentDescription = description; role = Role.Image },
                ) {
                    val margin = 44.dp.toPx()
                    val aspect = if (landscape) 1.8f else 0.64f
                    val phoneHeight = minOf(size.height - margin * 2, (size.width - margin * 2) / aspect)
                        .coerceAtLeast(24.dp.toPx())
                    val phoneWidth = phoneHeight * aspect
                    val left = center.x - phoneWidth / 2
                    val top = center.y - phoneHeight / 2
                    val right = left + phoneWidth
                    val bottom = top + phoneHeight
                    val corner = 10.dp.toPx()
                    drawRoundRect(colors.surface, Offset(left, top), Size(phoneWidth, phoneHeight), CornerRadius(corner))
                    drawRoundRect(colors.outline, Offset(left, top), Size(phoneWidth, phoneHeight), CornerRadius(corner),
                        style = Stroke(2.dp.toPx()))
                    // Text-like lines keep the diagram's top tied to displayed content.
                    drawLine(colors.outlineVariant, Offset(left + phoneWidth * .24f, top + phoneHeight * .2f),
                        Offset(right - phoneWidth * .24f, top + phoneHeight * .2f), 3.dp.toPx(), StrokeCap.Round)
                    for (line in 0..1) {
                        val y = center.y + 17.dp.toPx() + line * 6.dp.toPx()
                        drawLine(colors.outlineVariant, Offset(left + phoneWidth * .24f, y),
                            Offset(right - phoneWidth * (.24f + line * .12f), y), 2.dp.toPx(), StrokeCap.Round)
                    }
                    val edgeStart: Offset
                    val edgeEnd: Offset
                    val outward: Offset
                    when (forwardEdge) {
                        0 -> { edgeStart = Offset(left + corner, top); edgeEnd = Offset(right - corner, top); outward = Offset(0f, -1f) }
                        1 -> { edgeStart = Offset(right, top + corner); edgeEnd = Offset(right, bottom - corner); outward = Offset(1f, 0f) }
                        2 -> { edgeStart = Offset(left + corner, bottom); edgeEnd = Offset(right - corner, bottom); outward = Offset(0f, 1f) }
                        else -> { edgeStart = Offset(left, top + corner); edgeEnd = Offset(left, bottom - corner); outward = Offset(-1f, 0f) }
                    }
                    drawLine(colors.primary, edgeStart, edgeEnd, 6.dp.toPx(), StrokeCap.Round)
                    val edgeCenter = (edgeStart + edgeEnd) / 2f
                    val shaft = edgeCenter + outward * 10.dp.toPx()
                    val tip = edgeCenter + outward * 35.dp.toPx()
                    val perpendicular = Offset(-outward.y, outward.x)
                    val head = tip - outward * 10.dp.toPx()
                    drawLine(colors.primary, shaft, tip, 4.dp.toPx(), StrokeCap.Round)
                    drawLine(colors.primary, tip, head + perpendicular * 7.dp.toPx(), 4.dp.toPx(), StrokeCap.Round)
                    drawLine(colors.primary, tip, head - perpendicular * 7.dp.toPx(), 4.dp.toPx(), StrokeCap.Round)
                }
                Text(stringResource(R.string.compass_mount_diagram_screen), style = MaterialTheme.typography.labelMedium,
                    color = colors.onSurface, modifier = Modifier.clearAndSetSemantics {})
            }
            Text(stringResource(R.string.compass_mount_diagram_front), modifier = Modifier.fillMaxWidth(),
                style = MaterialTheme.typography.labelLarge, textAlign = TextAlign.Center)
        }
    }
}
