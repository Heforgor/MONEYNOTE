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
import androidx.compose.ui.AbsoluteAlignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.Constraints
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

private val statisticsPalette = com.heforgor.moneynote.ui.theme.MoneyNotePalette.Chart

internal fun statisticsColor(rank: Int): Color = statisticsPalette[rank % statisticsPalette.size]

internal data class StatisticsSlice(val group: StatisticsGroup, val rank: Int, val start: Double, val sweep: Double) {
    val mid: Double get() = start + (sweep / 2)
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

private val pieLabelStyle = MoneyNoteText.Supporting.copy(
    fontSize = 12.sp, lineHeight = 15.sp, fontWeight = FontWeight.Normal,
)

internal data class PieLabel(val slice: StatisticsSlice, val top: Dp, val right: Boolean)

internal fun pieLabels(slices: List<StatisticsSlice>, height: Dp, radius: Dp, row: Dp): List<PieLabel> {
    val margin = 6.dp
    val limit = ((height - margin * 2) / row).toInt().coerceAtLeast(1)
    return listOf(false, true).flatMap { right ->
        val ordered = slices.asSequence().filter { it.sweep >= 9.0 && (direction(it.mid).x >= 0f) == right }
            .take(limit).toList().sortedBy { direction(it.mid).y }
        var minimum = margin
        ordered.mapIndexed { index, slice ->
            val maximum = (height - margin - row * (ordered.size - index)).coerceAtLeast(margin)
            val ideal = height / 2 + (radius + 24.dp) * direction(slice.mid).y - row / 2
            // Dp rounding can put the lower bound fractionally above the last available slot.
            val top = ideal.coerceIn(minimum.coerceAtMost(maximum), maximum)
            minimum = top + row
            PieLabel(slice, top, right)
        }
    }
}

internal fun pieLabelLeft(label: PieLabel, width: Dp, height: Dp, radius: Dp, row: Dp, labelWidth: Dp): Dp {
    val safeRadius = (radius + 10.dp).value
    val nearestY = (kotlin.math.abs((label.top + row / 2 - height / 2).value) - row.value / 2)
        .coerceAtLeast(0f)
    val clearance = kotlin.math.sqrt((safeRadius * safeRadius - nearestY * nearestY).coerceAtLeast(0f)).dp
    val preferred = (radius + 15.dp) * kotlin.math.abs(direction(label.slice.mid).x)
    val maxOffset = (width / 2 - labelWidth - 4.dp).coerceAtLeast(0.dp)
    val offset = maxOf(3.dp, clearance, preferred).coerceAtMost(maxOffset)
    return if (label.right) width / 2 + offset else width / 2 - offset - labelWidth
}

@Composable
internal fun StatisticsPie(groups: List<StatisticsGroup>, total: BigInteger) {
    val colors = MaterialTheme.colorScheme
    val slices = remember(groups, total) { statisticsSlices(groups, total) }
    if (slices.isEmpty()) return
    var selected by rememberSaveable { mutableStateOf<String?>(null) }
    val displaced = slices.map { slice ->
        key(slice.group.key) {
            val fraction by animateFloatAsState(
                targetValue = if (slice.group.key == selected) 1f else 0f,
                animationSpec = tween(MoneyNoteDesign.SELECTION_DURATION_MILLIS),
                label = "통계 조각 선택",
            )
            fraction
        }
    }
    val textMeasurer = rememberTextMeasurer()
    val nameStyle = pieLabelStyle.copy(fontWeight = FontWeight.Bold, textAlign = TextAlign.Left)
    val percentStyle = pieLabelStyle.copy(textAlign = TextAlign.Left)
    val currentOffsets by rememberUpdatedState(displaced)
    val currentSelection by rememberUpdatedState(selected)
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val availableWidth = maxWidth
        if (availableWidth < 44.dp) return@BoxWithConstraints
        val originalDiameter = minOf(222.dp, availableWidth * if (availableWidth >= 275.dp) 0.53f else 0.67f)
        val diameter = originalDiameter * 0.77f
        val radius = diameter / 2
        val chartHeight = (originalDiameter + 60.dp).coerceAtLeast(194.dp) * 1.2f
        val sideSpace = (availableWidth - diameter) / 2 - 23.dp
        val labelWidth = (sideSpace - (sideSpace - 52.dp).coerceIn(0.dp, 14.dp)).coerceAtLeast(0.dp)
        val density = LocalDensity.current
        val labelRow = 42.dp * density.fontScale.coerceAtLeast(1f)
        val labels = if (labelWidth >= 52.dp && labelRow <= chartHeight - 12.dp) {
            remember(slices, chartHeight, radius, labelRow) { pieLabels(slices, chartHeight, radius, labelRow) }
        } else emptyList()
        val captions = remember(labels, availableWidth, chartHeight, radius, labelRow, labelWidth, total, density, textMeasurer) {
            with(density) {
                val padding = 2.dp.roundToPx()
                val textWidth = (labelWidth.roundToPx() - 2 * padding).coerceAtLeast(0)
                val rowHeight = labelRow.roundToPx()
                labels.map { label ->
                    val name = "${label.slice.group.icon} ${label.slice.group.name}".trim()
                    val percent = "${statisticsPercent(label.slice.group.amount, total, 1)?.toPlainString()}%"
                    val textConstraints = Constraints(maxWidth = textWidth)
                    val nameLayout = textMeasurer.measure(
                        name, nameStyle, overflow = TextOverflow.Ellipsis,
                        maxLines = 1, constraints = textConstraints,
                    )
                    val percentLayout = textMeasurer.measure(
                        percent, percentStyle, maxLines = 1, constraints = textConstraints,
                    )
                    val height = (nameLayout.size.height + percentLayout.size.height).coerceAtMost(rowHeight)
                    val width = maxOf(nameLayout.getLineRight(0), percentLayout.getLineRight(0))
                        .coerceIn(1f, textWidth.toFloat().coerceAtLeast(1f))
                    val left = pieLabelLeft(label, availableWidth, chartHeight, radius, labelRow, labelWidth)
                        .roundToPx() + padding
                    val top = label.top.roundToPx() + (rowHeight - height) / 2
                    Triple(name, percent, Rect(left.toFloat(), top.toFloat(), left + width, (top + height).toFloat()))
                }
            }
        }
        Box(Modifier.fillMaxWidth().height(chartHeight)) {
            Canvas(
                Modifier.matchParentSize().semantics {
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
                },
            ) {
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
                labels.forEachIndexed { captionIndex, label ->
                    val index = slices.indexOf(label.slice)
                    val vector = direction(label.slice.mid)
                    val start = origin + vector * (circle + 8.dp.toPx() * displaced[index])
                    val textBounds = captions[captionIndex].third
                    val fromLabel = start - textBounds.center
                    val edge = maxOf(
                        kotlin.math.abs(fromLabel.x) / (textBounds.width / 2),
                        kotlin.math.abs(fromLabel.y) / (textBounds.height / 2).coerceAtLeast(0.5f),
                        1f,
                    )
                    val contact = textBounds.center + fromLabel / edge
                    val towardPoint = start - contact
                    val distance = towardPoint.getDistance()
                    if (distance < 1f) return@forEachIndexed
                    val end = contact + towardPoint * (minOf(2.dp.toPx(), distance / 2) / distance)
                    val travel = end - start
                    val reach = minOf(8.dp.toPx(), travel.getDistance() / 4)
                    val tangent = Offset(
                        vector.x.coerceIn(minOf(0f, travel.x / reach), maxOf(0f, travel.x / reach)),
                        vector.y.coerceIn(minOf(0f, travel.y / reach), maxOf(0f, travel.y / reach)),
                    )
                    val first = start + travel * 0.28f + tangent * (reach * 0.4f)
                    val second = end - travel * 0.24f
                    val connector = Path().apply {
                        moveTo(start.x, start.y)
                        cubicTo(first.x, first.y, second.x, second.y, end.x, end.y)
                    }
                    drawPath(connector, statisticsColor(label.slice.rank), style = Stroke(1.35.dp.toPx()))
                }
            }
            labels.forEachIndexed { index, positioned ->
                val (name, percent) = captions[index]
                val left = pieLabelLeft(positioned, availableWidth, chartHeight, radius, labelRow, labelWidth)
                Column(Modifier.align(AbsoluteAlignment.TopLeft).absoluteOffset(left, positioned.top)
                    .width(labelWidth).height(labelRow).padding(horizontal = 2.dp),
                    verticalArrangement = Arrangement.Center) {
                    Text(name, Modifier.fillMaxWidth(), style = nameStyle, color = colors.onSurface,
                        maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(percent, Modifier.fillMaxWidth(), style = percentStyle, color = colors.onSurface, maxLines = 1)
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
