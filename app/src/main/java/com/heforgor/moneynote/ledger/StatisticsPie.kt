package com.heforgor.moneynote.ledger

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.heforgor.moneynote.ui.theme.MoneyNoteDesign
import com.heforgor.moneynote.ui.theme.MoneyNoteText
import java.math.BigInteger
import java.math.MathContext
import kotlin.math.PI
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin

private val statisticsPalette = listOf(
    Color(0xFFF26770), Color(0xFFFA9859), Color(0xFFF8D44D), Color(0xFFF7EB32),
    Color(0xFFB8E951), Color(0xFF78D96D), Color(0xFF61DFCC), Color(0xFF73BCE3),
    Color(0xFFA587D9), Color(0xFFE374CD), Color(0xFFD861A0)
)

internal fun statisticsColor(rank: Int): Color = statisticsPalette[rank % statisticsPalette.size]

internal data class StatisticsSlice(val group: StatisticsGroup, val rank: Int, val start: Double, val sweep: Double) {
    val mid: Double get() = start + sweep / 2
}

internal fun statisticsSlices(groups: List<StatisticsGroup>, total: BigInteger): List<StatisticsSlice> {
    if (!statisticsPiePossible(groups) || total.signum() <= 0) return emptyList()
    var cumulative = BigInteger.ZERO
    fun angle(amount: BigInteger) = amount.toBigDecimal().divide(total.toBigDecimal(), MathContext.DECIMAL128)
        .multiply(360.toBigDecimal()).toDouble()
    return groups.mapIndexedNotNull { rank, group ->
        if (group.amount.signum() == 0) return@mapIndexedNotNull null
        val start = angle(cumulative)
        cumulative += group.amount
        StatisticsSlice(group, rank, start, angle(group.amount))
    }
}

private fun direction(angle: Double): Offset {
    val radians = (angle - 90.0) * PI / 180.0
    return Offset(cos(radians).toFloat(), sin(radians).toFloat())
}

internal data class PieLabel(val slice: StatisticsSlice, val top: Dp, val right: Boolean)

internal fun pieLabels(slices: List<StatisticsSlice>, height: Dp, radius: Dp, row: Dp): List<PieLabel> {
    val margin = 6.dp
    val limit = ((height - margin * 2) / row).toInt().coerceAtLeast(1)
    return listOf(false, true).flatMap { right ->
        val ordered = slices.filter { it.sweep >= 9.0 && (direction(it.mid).x >= 0f) == right }
            .take(limit).sortedBy { direction(it.mid).y }
        var minimum = margin
        ordered.mapIndexed { index, slice ->
            val maximum = (height - margin - row * (ordered.size - index)).coerceAtLeast(margin)
            val ideal = height / 2 + radius * direction(slice.mid).y - row / 2
            // Dp rounding can put the lower bound fractionally above the last available slot.
            val top = ideal.coerceIn(minimum.coerceAtMost(maximum), maximum)
            minimum = top + row
            PieLabel(slice, top, right)
        }
    }
}

@Composable
internal fun StatisticsPie(groups: List<StatisticsGroup>, total: BigInteger) {
    val colors = MaterialTheme.colorScheme
    val slices = remember(groups, total) { statisticsSlices(groups, total) }
    if (slices.isEmpty()) return
    var selected by rememberSaveable { mutableStateOf<String?>(null) }
    val displaced = slices.map { slice ->
        key(slice.group.key) {
            val fraction by animateFloatAsState(if (slice.group.key == selected) 1f else 0f,
                tween(MoneyNoteDesign.SelectionDurationMillis), label = "통계 조각 선택")
            fraction
        }
    }
    val currentOffsets by rememberUpdatedState(displaced)
    val currentSelection by rememberUpdatedState(selected)
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val availableWidth = maxWidth
        if (availableWidth < 44.dp) return@BoxWithConstraints
        val originalDiameter = minOf(222.dp, availableWidth * if (availableWidth >= 275.dp) 0.53f else 0.67f)
        val diameter = originalDiameter * 0.77f
        val radius = diameter / 2
        val chartHeight = (originalDiameter + 60.dp).coerceAtLeast(194.dp)
        val labelWidth = ((availableWidth - diameter) / 2 - 17.dp).coerceAtLeast(0.dp)
        val labelRow = 42.dp * LocalDensity.current.fontScale.coerceAtLeast(1f)
        val labels = if (labelWidth >= 52.dp && labelRow <= chartHeight - 12.dp) {
            remember(slices, chartHeight, radius, labelRow) { pieLabels(slices, chartHeight, radius, labelRow) }
        } else emptyList()
        Box(Modifier.fillMaxWidth().height(chartHeight)) {
            Canvas(Modifier.matchParentSize().semantics {
                contentDescription = "대분류 원형 그래프"
                customActions = slices.map { slice ->
                    CustomAccessibilityAction("${slice.group.name} ${assetWon(slice.group.amount)}") {
                        selected = slice.group.key
                        true
                    }
                }
            }.pointerInput(slices, radius) {
                detectTapGestures { position ->
                    val origin = Offset(size.width / 2f, size.height / 2f)
                    val ordered = slices.indices.sortedByDescending { slices[it].group.key == currentSelection }
                    val hit = ordered.firstOrNull { index ->
                        val slice = slices[index]
                        val local = position - origin - direction(slice.mid) * (8.dp.toPx() * currentOffsets[index])
                        if (local.getDistance() > radius.toPx()) false
                        else {
                            val degrees = (atan2(local.y, local.x) * 180.0 / PI + 450.0) % 360.0
                            degrees >= slice.start && degrees < slice.start + slice.sweep
                        }
                    }
                    selected = hit?.let { slices[it].group.key }
                }
            }) {
                val origin = center
                val circle = radius.toPx()
                val drawOrder = slices.indices.sortedBy { slices[it].group.key == selected }
                for (index in drawOrder) {
                    val slice = slices[index]
                    val moved = origin + direction(slice.mid) * (8.dp.toPx() * displaced[index])
                    drawArc(
                        color = statisticsColor(slice.rank), startAngle = (slice.start - 90).toFloat(),
                        sweepAngle = slice.sweep.toFloat(), useCenter = true,
                        topLeft = moved - Offset(circle, circle), size = Size(circle * 2, circle * 2)
                    )
                }
                if (slices.size > 1) for (index in drawOrder) {
                    val slice = slices[index]
                    val previous = slices[(index + slices.lastIndex) % slices.size]
                    if (slice.sweep < 1 || previous.sweep < 1) continue
                    val moved = origin + direction(slice.mid) * (8.dp.toPx() * displaced[index])
                    drawLine(colors.surface, moved, moved + direction(slice.start) * circle, 0.8.dp.toPx())
                }
                labels.forEach { label ->
                    val index = slices.indexOf(label.slice)
                    val vector = direction(label.slice.mid)
                    val start = origin + vector * (circle + 8.dp.toPx() * displaced[index])
                    val end = Offset(
                        if (label.right) size.width - labelWidth.toPx() - 4.dp.toPx()
                        else labelWidth.toPx() + 4.dp.toPx(), label.top.toPx() + labelRow.toPx() / 2
                    )
                    val radial = start + vector * 10.dp.toPx()
                    val approach = if (label.right) end.x - 10.dp.toPx() else end.x + 10.dp.toPx()
                    val connector = Path().apply {
                        moveTo(start.x, start.y)
                        cubicTo(radial.x, radial.y, approach, end.y, end.x, end.y)
                    }
                    drawPath(connector, statisticsColor(label.slice.rank), style = Stroke(1.dp.toPx()))
                }
            }
            labels.forEach { positioned ->
                val slice = positioned.slice
                val alignment = if (positioned.right) Alignment.TopEnd else Alignment.TopStart
                val textAlign = if (positioned.right) TextAlign.Start else TextAlign.End
                Column(Modifier.align(alignment).offset(y = positioned.top).width(labelWidth)
                    .padding(horizontal = 2.dp)) {
                    Text("${slice.group.icon} ${slice.group.name}".trim(), Modifier.fillMaxWidth(),
                        style = MoneyNoteText.Supporting.copy(fontWeight = FontWeight.SemiBold), color = colors.onSurface, textAlign = textAlign,
                        maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text("${statisticsPercent(slice.group.amount, total, 1)?.toPlainString()}%", Modifier.fillMaxWidth(),
                        style = MoneyNoteText.Supporting.copy(fontSize = 13.sp), color = colors.onSurface, textAlign = textAlign)
                }
            }
            slices.firstOrNull { it.group.key == selected }?.let { slice ->
                val vector = direction(slice.mid)
                Layout(
                    modifier = Modifier.matchParentSize(),
                    content = {
                        Surface(color = colors.surface, shape = MaterialTheme.shapes.extraSmall,
                            border = BorderStroke(1.dp, statisticsColor(slice.rank))) {
                            Column(Modifier.padding(horizontal = 6.dp, vertical = 3.dp)) {
                                Text(slice.group.name, style = MoneyNoteText.Supporting)
                                Text(assetWon(slice.group.amount), style = MoneyNoteText.Amount)
                            }
                        }
                    }
                ) { measurables, constraints ->
                    val width = constraints.maxWidth
                    val height = constraints.maxHeight
                    val margin = 4.dp.roundToPx()
                    val placeable = measurables.single().measure(constraints.copy(
                        minWidth = 0, minHeight = 0, maxWidth = (width - margin * 2).coerceAtLeast(0),
                        maxHeight = (height - margin * 2).coerceAtLeast(0)
                    ))
                    val distance = (radius + 12.dp).toPx()
                    val x = (width / 2f + distance * vector.x).toInt()
                    val y = (height / 2f + distance * vector.y).toInt()
                    val maxLeft = (width - margin - placeable.width).coerceAtLeast(margin)
                    val maxTop = (height - margin - placeable.height).coerceAtLeast(margin)
                    val side = if (vector.x >= 0f) x + margin else x - margin - placeable.width
                    val left = if (side in margin..maxLeft) side else (x - placeable.width / 2).coerceIn(margin, maxLeft)
                    val vertical = if (vector.y >= 0f) y + margin else y - margin - placeable.height
                    val top = if (side in margin..maxLeft) y - placeable.height / 2 else vertical
                    layout(width, height) { placeable.place(left, top.coerceIn(margin, maxTop)) }
                }
            }
        }
    }
}
