package com.heforgor.moneynote.ledger

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.material3.HorizontalDivider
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
import androidx.compose.ui.layout.SubcomposeLayout
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Constraints
import kotlin.math.roundToInt
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.heforgor.moneynote.ui.theme.MoneyNoteText
import java.math.BigInteger

@Composable
internal fun AssetCharts(points: List<AssetPoint>, overall: Boolean, modifier: Modifier = Modifier) {
    Column(modifier.fillMaxWidth()) {
        Text("누적잔액  ${assetWon(points.lastOrNull()?.balance ?: BigInteger.ZERO)}",
            Modifier.padding(horizontal = EntryGutter, vertical = 10.dp), style = MoneyNoteText.ScreenTitle)
        LedgerValueChart(points.map { it.label }, points.map { it.balance }, emptyList(), overall)
        Text(if (overall) "수입 · 지출" else "입금 · 출금",
            Modifier.padding(horizontal = EntryGutter, vertical = 10.dp), style = MoneyNoteText.ScreenTitle)
        LedgerValueChart(points.map { it.label }, null, points.map { it.flow }, overall)
    }
}

@Composable
internal fun LedgerAmountLineChart(points: List<StatisticsPoint>, color: Color, height: Dp) {
    LedgerValueChart(points.map { it.label }, points.map { it.amount }, emptyList(),
        overall = false, requestedHeight = height, requestedLineColor = color, showValues = false)
}

@Composable
private fun LedgerValueChart(
    labels: List<String>, lineValues: List<BigInteger>?, bars: List<Totals>,
    overall: Boolean, requestedHeight: Dp = 186.dp, requestedLineColor: Color? = null, showValues: Boolean = true
) {
    if (labels.isEmpty()) return
    val colors = MaterialTheme.colorScheme
    val lineColor = requestedLineColor ?: colors.primary
    var selected by rememberSaveable(labels) { mutableIntStateOf(-1) }
    val values = lineValues ?: bars.flatMap { listOf(it.income, it.expense) }
    val low = (values.minOrNull() ?: BigInteger.ZERO).min(BigInteger.ZERO)
    val high = (values.maxOrNull() ?: BigInteger.ZERO).max(BigInteger.ZERO)
    val span = (high - low).max(BigInteger.ONE)
    fun ratio(amount: BigInteger): Float = if (high == low) 0.5f else (high - amount).toBigDecimal()
        .divide(span.toBigDecimal(), 7, java.math.RoundingMode.HALF_UP).toFloat().coerceIn(0f, 1f)
    val height = requestedHeight
    val chartTop = if (showValues) 42.dp else minOf(42.dp, height * 0.32f)
    val plotHeight = (height - chartTop - (if (showValues) 16.dp else 22.dp)).coerceAtLeast(1.dp)
    val ticks = listOf(high, (high + low) / 2.toBigInteger(), low).distinct()
    Row(Modifier.fillMaxWidth().background(colors.surfaceVariant)) {
        Box(Modifier.width(47.dp).height(height)) {
            ticks.forEach { tick ->
                Text(axisValue(tick), Modifier.fillMaxWidth().offset(y = chartTop + plotHeight * ratio(tick) - 8.dp)
                    .padding(end = 2.dp), textAlign = TextAlign.End, style = MaterialTheme.typography.labelSmall,
                    color = colors.onSurfaceVariant, maxLines = 1)
            }
        }
        BoxWithConstraints(Modifier.weight(1f).height(height).padding(end = 6.dp)) {
            val column = maxWidth / labels.size
            Canvas(Modifier.matchParentSize()) {
                val top = chartTop.toPx()
                val plot = plotHeight.toPx()
                val width = size.width / labels.size
                fun x(index: Int) = width * (index + 0.5f)
                fun y(value: BigInteger) = top + ratio(value) * plot
                ticks.forEach { drawLine(colors.outlineVariant, Offset(0f, y(it)), Offset(size.width, y(it)), 1.dp.toPx()) }
                if (lineValues != null) {
                    lineValues.zipWithNext().forEachIndexed { index, (from, to) ->
                        drawLine(lineColor, Offset(x(index), y(from)), Offset(x(index + 1), y(to)), 2.dp.toPx())
                    }
                    lineValues.forEachIndexed { index, amount ->
                        val center = Offset(x(index), y(amount))
                        if (selected == index) {
                            drawCircle(lineColor.copy(alpha = 0.16f), 10.dp.toPx(), center)
                            drawCircle(Color.White, 8.dp.toPx(), center)
                            drawCircle(lineColor, 8.dp.toPx(), center, style = Stroke(1.5.dp.toPx()))
                        } else {
                            drawCircle(lineColor, 3.dp.toPx(), center)
                        }
                    }
                } else {
                    val base = y(BigInteger.ZERO)
                    val bar = width * 0.24f
                    bars.forEachIndexed { index, point ->
                        val alpha = if (selected < 0 || selected == index) 1f else 0.32f
                        for ((pair, offset) in listOf((point.income to colors.secondary) to -1.1f,
                            (point.expense to colors.primary) to 0.1f)) {
                            val end = y(pair.first)
                            if (base > end) drawRect(pair.second.copy(alpha = alpha),
                                Offset(x(index) + bar * offset, end), Size(bar, base - end))
                        }
                    }
                }
            }
            Row(Modifier.matchParentSize()) {
                labels.forEachIndexed { index, label ->
                    Box(Modifier.weight(1f).fillMaxHeight()
                        .selectable(selected == index, role = Role.Button) { selected = index },
                        contentAlignment = Alignment.BottomCenter) {
                        Text(label, style = MaterialTheme.typography.labelSmall, maxLines = 1)
                    }
                }
            }
            if (selected in labels.indices) {
                val x = column * (selected + 0.5f)
                if (lineValues != null) {
                    val amount = lineValues[selected]
                    BalanceBubble(assetWon(amount), x, chartTop + plotHeight * ratio(amount),
                        Modifier.matchParentSize())
                } else {
                    val point = bars[selected]
                    val leftSpace = x - column / 2
                    val rightSpace = maxWidth - x - column / 2
                    val width = minOf(148.dp, maxOf(leftSpace, rightSpace))
                    val left = if (rightSpace >= leftSpace) x + column / 2 else leftSpace - width
                    Surface(Modifier.offset(left, height - 65.dp).width(width),
                        color = colors.surface, shape = MaterialTheme.shapes.small) {
                        Column(Modifier.padding(horizontal = 6.dp, vertical = 4.dp)) {
                            Text(assetWon(point.income), color = colors.secondary, style = MoneyNoteText.Supporting)
                            Text(assetWon(point.expense), color = colors.primary, style = MoneyNoteText.Supporting)
                        }
                    }
                }
            }
        }
    }
    if (showValues) labels.forEachIndexed { index, label ->
        Row(Modifier.fillMaxWidth().padding(horizontal = EntryGutter, vertical = 3.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(label, Modifier.weight(0.55f), style = MoneyNoteText.Supporting, color = colors.onSurfaceVariant)
            if (lineValues != null) Text(assetWon(lineValues[index]), Modifier.weight(2f), textAlign = TextAlign.End,
                style = MoneyNoteText.Supporting)
            else {
                val point = bars[index]
                Text("${if (overall) "수입" else "입금"} ${assetWon(point.income)}", Modifier.weight(1f),
                    color = colors.secondary, style = MoneyNoteText.Supporting, textAlign = TextAlign.End)
                Text("${if (overall) "지출" else "출금"} ${assetWon(point.expense)}", Modifier.weight(1f),
                    color = colors.primary, style = MoneyNoteText.Supporting, textAlign = TextAlign.End)
            }
        }
    }
    HorizontalDivider(color = colors.outlineVariant)
}

@Composable
private fun BalanceBubble(label: String, pointX: Dp, pointY: Dp, modifier: Modifier) {
    val color = MaterialTheme.colorScheme.primary
    SubcomposeLayout(modifier) { constraints ->
        val width = constraints.maxWidth
        val height = constraints.maxHeight
        val x = pointX.toPx()
        val y = pointY.toPx()
        val gap = 12.dp.roundToPx()
        val tail = 7.dp.roundToPx()
        val aboveSpace = (y.toInt() - gap).coerceAtLeast(0)
        val belowSpace = (height - y.toInt() - gap).coerceAtLeast(0)
        val text = subcompose("amount") {
            Text(label, Modifier.padding(horizontal = 6.dp, vertical = 3.dp),
                style = MoneyNoteText.Supporting.copy(fontWeight = FontWeight.SemiBold),
                color = Color.White, textAlign = TextAlign.Center)
        }.single().measure(Constraints(maxWidth = width, maxHeight = (maxOf(aboveSpace, belowSpace) - tail).coerceAtLeast(0)))
        val bubbleHeight = text.height + tail
        val above = bubbleHeight <= aboveSpace || aboveSpace >= belowSpace
        val left = (x - text.width / 2f).roundToInt().coerceIn(0, width - text.width)
        val top = (if (above) y - gap - bubbleHeight else y + gap).roundToInt()
            .coerceIn(0, (height - bubbleHeight).coerceAtLeast(0))
        val tip = (x - left).coerceIn(0f, text.width.toFloat())
        val background = subcompose("shape") {
            Canvas(Modifier.fillMaxSize()) {
                val body = size.height - tail
                val radius = minOf(5.dp.toPx(), size.width / 4, body / 2)
                val halfTail = minOf(5.dp.toPx(), size.width / 4)
                val inset = radius + halfTail
                val base = tip.coerceIn(inset, size.width - inset)
                fun vertical(value: Float) = if (above) value else size.height - value
                drawPath(Path().apply {
                    moveTo(radius, vertical(0f))
                    lineTo(size.width - radius, vertical(0f))
                    quadraticTo(size.width, vertical(0f), size.width, vertical(radius))
                    lineTo(size.width, vertical(body - radius))
                    quadraticTo(size.width, vertical(body), size.width - radius, vertical(body))
                    lineTo(base + halfTail, vertical(body))
                    lineTo(tip, vertical(size.height))
                    lineTo(base - halfTail, vertical(body))
                    lineTo(radius, vertical(body))
                    quadraticTo(0f, vertical(body), 0f, vertical(body - radius))
                    lineTo(0f, vertical(radius))
                    quadraticTo(0f, vertical(0f), radius, vertical(0f))
                    close()
                }, color)
            }
        }.single().measure(Constraints.fixed(text.width, bubbleHeight))
        layout(width, height) {
            background.place(left, top)
            text.place(left, top + if (above) 0 else tail)
        }
    }
}

internal fun axisValue(value: BigInteger): String {
    val units = listOf("만" to 4, "억" to 8, "조" to 12, "경" to 16)
    val absolute = value.abs()
    val unit = units.lastOrNull { (_, exponent) -> absolute >= BigInteger.TEN.pow(exponent) }
    return if (unit == null) formatMoney(value) else {
        val divisor = BigInteger.TEN.pow(unit.second)
        val display = value.toBigDecimal().divide(divisor.toBigDecimal(), 1, java.math.RoundingMode.DOWN)
        display.stripTrailingZeros().toPlainString() + unit.first
    }
}

internal fun assetWon(amount: BigInteger): String = "${formatMoney(amount)}원"
