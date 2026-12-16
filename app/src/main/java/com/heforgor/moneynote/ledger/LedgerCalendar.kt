package com.heforgor.moneynote.ledger

import androidx.compose.animation.*
import androidx.compose.animation.core.MutableTransitionState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupProperties
import com.heforgor.moneynote.ui.theme.MoneyNoteText
import androidx.compose.ui.BiasAlignment
import kotlin.math.abs
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.heforgor.moneynote.ui.Glyph
import com.heforgor.moneynote.ui.LineIcon
import java.math.BigInteger
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.YearMonth

internal fun calendarDates(month: YearMonth): List<LocalDate> {
    val first = month.atDay(1)
    val sunday = first.minusDays((first.dayOfWeek.value % 7).toLong())
    return List(42) { sunday.plusDays(it.toLong()) }
}

internal enum class CalendarAmountKind { INCOME, EXPENSE, NET }

internal fun calendarAmounts(total: Totals?): List<Pair<CalendarAmountKind, BigInteger>> = buildList {
    if (total == null) return@buildList
    val income = total.income.signum() > 0
    val expense = total.expense.signum() > 0
    if (income) add(CalendarAmountKind.INCOME to total.income)
    if (expense) add(CalendarAmountKind.EXPENSE to total.expense)
    if (income && expense) add(CalendarAmountKind.NET to total.net)
}

@Composable
internal fun LedgerCalendar(
    month: YearMonth, snapshot: LedgerSnapshot, selected: LocalDate?, modifier: Modifier,
    onMonth: (YearMonth) -> Unit, onDate: (LocalDate) -> Unit
) {
    val colors = MaterialTheme.colorScheme
    val today = LocalDate.now()
    val changeMonth by rememberUpdatedState(onMonth)
    Column(modifier.fillMaxWidth()) {
        Row(Modifier.fillMaxWidth().background(colors.surfaceVariant)) {
            for ((index, label) in listOf("일", "월", "화", "수", "목", "금", "토").withIndex()) {
                Text(
                    label, Modifier.weight(1f).padding(vertical = 3.dp), textAlign = TextAlign.Center,
                    color = when (index) { 0 -> colors.primary; 6 -> colors.secondary; else -> colors.onSurfaceVariant },
                    style = MaterialTheme.typography.labelMedium
                )
            }
        }
        HorizontalDivider(color = colors.outlineVariant)
        AnimatedContent(
            targetState = month, modifier = Modifier.weight(1f).fillMaxWidth().clipToBounds()
                .pointerInput(month) {
                    val minimumSwipe = 48.dp.toPx()
                    var distance = 0f
                    detectHorizontalDragGestures(
                        onDragStart = { distance = 0f },
                        onDragEnd = {
                            if (abs(distance) >= minimumSwipe) {
                                changeMonth(month.plusMonths(if (distance < 0f) 1L else -1L))
                            }
                        }
                    ) { change, delta ->
                        change.consume()
                        distance += delta
                    }
                },
            transitionSpec = {
                val direction = if (targetState > initialState) 1 else -1
                slideInHorizontally(tween(180)) { it * direction } togetherWith
                    slideOutHorizontally(tween(180)) { -it * direction }
            },
            label = "달력 월 이동"
        ) { displayed ->
            val dates = remember(displayed) { calendarDates(displayed) }
            val byDay = remember(dates, snapshot.trades) {
                val start = dates.first().toEpochDay()
                val end = dates.last().toEpochDay()
                snapshot.trades.filter { it.day in start..end }.groupBy { it.day }.mapValues { totals(it.value) }
            }
            val noteCounts = remember(snapshot.memos) { snapshot.memos.groupingBy { it.day }.eachCount() }
            BoxWithConstraints(Modifier.fillMaxSize()) {
                val fontScale = LocalDensity.current.fontScale
                val compact = maxWidth < 350.dp || fontScale > 1.2f
                val minimum = (if (compact) 84.dp else 73.dp) * (6 * fontScale.coerceAtLeast(1f))
                val gridHeight = maxHeight.coerceAtLeast(minimum)
                val scroll = if (gridHeight > maxHeight) Modifier.verticalScroll(rememberScrollState()) else Modifier
                Column(Modifier.fillMaxWidth().then(scroll).height(gridHeight)) {
                    for (week in dates.chunked(7)) {
                        Row(Modifier.weight(1f).fillMaxWidth()) {
                            for ((index, day) in week.withIndex()) {
                                if (index > 0) VerticalDivider(color = colors.outlineVariant)
                                CalendarDateCell(
                                    day, displayed, today, selected == day, byDay[day.toEpochDay()],
                                    noteCounts[day.toEpochDay()] ?: 0, compact,
                                    Modifier.weight(1f).fillMaxHeight()
                                ) { onDate(day) }
                            }
                        }
                        HorizontalDivider(color = colors.outlineVariant)
                    }
                }
            }
        }
    }
}

@Composable
private fun CalendarDateCell(
    day: LocalDate, month: YearMonth, today: LocalDate, selected: Boolean, total: Totals?,
    noteCount: Int, compact: Boolean, modifier: Modifier, onClick: () -> Unit
) {
    val colors = MaterialTheme.colorScheme
    val outsideMonth = YearMonth.from(day) != month
    val isToday = day == today
    val dateColor = when {
        isToday -> Color.White
        outsideMonth -> colors.onSurfaceVariant
        day.dayOfWeek == DayOfWeek.SUNDAY -> colors.primary
        day.dayOfWeek == DayOfWeek.SATURDAY -> colors.secondary
        else -> colors.onSurface
    }
    val amounts = calendarAmounts(total)
    val dateStyle = MoneyNoteText.Supporting.copy(fontSize = 13.sp, lineHeight = 17.sp)
    Box(
        modifier.clipToBounds()
            .background(if (outsideMonth) colors.surfaceVariant else colors.surface)
            .clickable(role = Role.Button, onClick = onClick)
            .semantics {
                contentDescription = day.displayDate() + if (noteCount > 0) ", 메모 ${noteCount}개" else ""
                this.selected = selected
            }
    ) {
        if (amounts.isNotEmpty()) {
            Box(Modifier.fillMaxSize().padding(top = if (compact && noteCount > 0) 32.dp else 21.dp, bottom = 2.dp),
                contentAlignment = BiasAlignment(0f, 0.45f)) {
                Column(Modifier.fillMaxWidth().padding(horizontal = 1.dp)) {
                    for ((kind, value) in amounts) {
                        CalendarAmountText(value, when (kind) {
                            CalendarAmountKind.INCOME -> colors.secondary
                            CalendarAmountKind.EXPENSE -> colors.primary
                            CalendarAmountKind.NET -> colors.onSurface
                        })
                    }
                }
            }
        }
        Column(Modifier.align(Alignment.TopStart).fillMaxWidth()) {
            Row(
                Modifier.fillMaxWidth()
                    .background(if (isToday) CalendarNavy else Color.Transparent)
                    .padding(horizontal = 3.dp, vertical = if (isToday) 0.dp else 2.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = if (isToday) Alignment.CenterVertically else Alignment.Top
            ) {
                val date = if (day.dayOfMonth == 1) "${day.monthValue}.1" else day.dayOfMonth.toString()
                Text(
                    date,
                    Modifier.then(if (selected && !isToday) Modifier.border(
                        1.dp, colors.primary, MaterialTheme.shapes.extraSmall
                    ) else Modifier).padding(horizontal = 2.dp),
                    color = dateColor, style = dateStyle, maxLines = 1
                )
                if (!compact && noteCount > 0) MemoMarkers(noteCount)
            }
            if (compact && noteCount > 0) {
                Box(Modifier.fillMaxWidth().padding(end = 3.dp), contentAlignment = Alignment.CenterEnd) {
                    MemoMarkers(noteCount)
                }
            }
        }
    }
}

private val CalendarNavy = Color(0xFF424471)

@Composable
private fun CalendarAmountText(value: BigInteger, color: Color) {
    val full = formatMoney(value)
    val style = MoneyNoteText.Supporting.copy(fontSize = 13.sp, lineHeight = 16.sp)
    val measurer = rememberTextMeasurer()
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val widthPx = with(LocalDensity.current) { maxWidth.roundToPx() }
        val minimum = style.copy(fontSize = 11.sp)
        fun fits(text: String, font: androidx.compose.ui.text.TextStyle) = !measurer.measure(
            text, font, softWrap = false, maxLines = 1, constraints = Constraints(maxWidth = widthPx)
        ).hasVisualOverflow
        val exactStyle = (13 downTo 11).map { style.copy(fontSize = it.sp) }.firstOrNull { fits(full, it) }
        val shown = if (exactStyle != null) full else compactCalendarAmounts(value)
            .firstOrNull { fits(it, minimum) }.orEmpty()
        Text(shown, Modifier.fillMaxWidth().semantics { contentDescription = full },
            color = color, style = exactStyle ?: minimum, textAlign = TextAlign.End, maxLines = 1, softWrap = false)
    }
}

private fun compactCalendarAmounts(value: BigInteger): List<String> {
    val absolute = value.abs()
    val units = listOf("만", "억", "조", "경")
    val index = units.indices.lastOrNull { absolute >= BigInteger.TEN.pow((it + 1) * 4) }
    val sign = if (value.signum() < 0) "−" else ""
    val digits = absolute.toString()
    val scientific = "$sign${digits.first()}e${digits.length - 1}"
    if (index == null) return listOf(scientific)
    val unit = BigInteger.TEN.pow((index + 1) * 4)
    val major = absolute / unit
    val decimal = absolute % unit * BigInteger.TEN / unit
    return listOf("$sign$major.$decimal${units[index]}", "$sign$major${units[index]}", scientific)
}

@Composable
private fun MemoMarkers(count: Int) {
    val color = MaterialTheme.colorScheme.primary
    Row(horizontalArrangement = Arrangement.spacedBy(2.dp), verticalAlignment = Alignment.CenterVertically) {
        repeat(count.coerceAtMost(3)) { Box(Modifier.size(5.dp).border(2.dp, color, CircleShape)) }
        if (count > 3) Text("+${count - 3}", color = color, style = MaterialTheme.typography.labelSmall,
            maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
internal fun LedgerMonthPicker(
    month: YearMonth, anchorHeight: Int, onSelect: (YearMonth) -> Unit, onDismiss: () -> Unit
) {
    var year by rememberSaveable(month) { mutableIntStateOf(month.year) }
    val colors = MaterialTheme.colorScheme
    Popup(
        alignment = Alignment.TopCenter, offset = IntOffset(0, anchorHeight),
        onDismissRequest = onDismiss, properties = PopupProperties(focusable = true)
    ) {
        val visible = remember { MutableTransitionState(false).apply { targetState = true } }
        AnimatedVisibility(
            visibleState = visible, enter = fadeIn(tween(150)) + scaleIn(tween(150), initialScale = 0.96f)
        ) {
            Surface(
                Modifier.widthIn(max = 430.dp).fillMaxWidth().padding(horizontal = EntryGutter),
                shape = LedgerShape, color = colors.surface, tonalElevation = 0.dp
            ) {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    Row(
                        Modifier.fillMaxWidth().background(CalendarNavy).padding(start = EntryGutter),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text("날짜", Modifier.weight(1f), color = Color.White, style = EntryText.Title)
                        TextButton(onClick = { onSelect(YearMonth.now()) },
                            colors = ButtonDefaults.textButtonColors(
                                containerColor = Color(0xFF3A3C64), contentColor = Color.White
                            )) { Text("이번 달", style = MoneyNoteText.Button) }
                        IconButton(onClick = onDismiss, modifier = Modifier.semantics { contentDescription = "닫기" }) {
                            LineIcon(Glyph.Close, Color.White)
                        }
                    }
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        IconButton(onClick = { year-- }, modifier = Modifier.semantics { contentDescription = "전년도" }) {
                            LineIcon(Glyph.Left, colors.onSurface, 22)
                        }
                        Text(year.toString(), Modifier.weight(1f), textAlign = TextAlign.Center, style = EntryText.Title)
                        IconButton(onClick = { year++ }, modifier = Modifier.semantics { contentDescription = "다음 연도" }) {
                            LineIcon(Glyph.Right, colors.onSurface, 22)
                        }
                    }
                    for (start in 1..12 step 4) {
                        Row(Modifier.fillMaxWidth()) {
                            for (number in start until start + 4) {
                                val chosen = year == month.year && number == month.monthValue
                                TextButton(
                                    onClick = { onSelect(YearMonth.of(year, number)) },
                                    modifier = Modifier.weight(1f).heightIn(min = 54.dp)
                                        .semantics { selected = chosen },
                                    colors = ButtonDefaults.textButtonColors(
                                        contentColor = if (chosen) colors.primary else colors.onSurface
                                    )
                                ) { Text("${number}월", style = EntryText.Button) }
                            }
                        }
                    }
                }
            }
        }
    }
}
