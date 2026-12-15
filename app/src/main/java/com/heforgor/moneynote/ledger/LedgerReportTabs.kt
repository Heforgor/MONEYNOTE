package com.heforgor.moneynote.ledger

import androidx.compose.animation.*
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.heforgor.moneynote.ui.theme.MoneyNoteText
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import com.heforgor.moneynote.ui.Glyph
import com.heforgor.moneynote.ui.LineIcon
import java.time.LocalDate
import java.time.YearMonth
import java.time.format.DateTimeFormatter
import java.util.Locale

@Composable
internal fun assetCurrentPeriodColor(): Color =
    if (MaterialTheme.colorScheme.surface.luminance() < 0.5f) Color(0xFF402E28) else Color(0xFFFCEEE7)

private val weekDate = DateTimeFormatter.ofPattern("MM.dd", Locale.KOREAN)
private val memoGroupDate = DateTimeFormatter.ofPattern("MM.dd (E)", Locale.KOREAN)

@Composable
internal fun <T : Comparable<T>> LedgerPeriodTransition(
    period: T, modifier: Modifier, content: @Composable (T) -> Unit
) {
    AnimatedContent(
        targetState = period, modifier = modifier.clipToBounds(),
        transitionSpec = {
            val direction = if (targetState > initialState) 1 else -1
            slideInHorizontally(tween(180)) { it * direction } togetherWith
                slideOutHorizontally(tween(180)) { -it * direction }
        }, label = "가계부 기간 전환"
    ) { shown -> content(shown) }
}

@Composable
internal fun YearlyLedger(year: Int, trades: List<Trade>, modifier: Modifier, onWeek: (YearMonth) -> Unit) {
    val colors = MaterialTheme.colorScheme
    val today = LocalDate.now()
    LedgerPeriodTransition(year, modifier.fillMaxWidth()) { shownYear ->
        var expanded by rememberSaveable(shownYear) {
            mutableIntStateOf(if (today.year == shownYear) today.monthValue else 0)
        }
        val monthly = remember(shownYear, trades) { ledgerMonths(shownYear, trades) }
        val window = remember(shownYear, trades) {
            val first = ledgerWeek(LocalDate.of(shownYear, 1, 1)).first
            val last = ledgerWeek(LocalDate.of(shownYear, 12, 31)).last
            val range = LedgerDateRange(first, last)
            trades.asSequence().filter { it.day in range }
                .groupBy { ledgerWeek(LocalDate.ofEpochDay(it.day)).first }.mapValues { totals(it.value) }
        }
        LazyColumn(Modifier.fillMaxSize().background(colors.surface)) {
            items((12 downTo 1).toList(), key = { it }) { number ->
                val month = YearMonth.of(shownYear, number)
                val open = expanded == number
                Row(
                    Modifier.fillMaxWidth().clickable(role = Role.Button) { expanded = if (open) 0 else number }
                        .semantics { stateDescription = if (open) "펼쳐짐" else "접힘" }
                        .heightIn(min = 51.dp).padding(horizontal = EntryGutter, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Column(Modifier.weight(1.38f)) {
                        Text("${number}월", style = MaterialTheme.typography.titleMedium)
                        if (open) {
                            val range = monthRange(month)
                            Text("${range.first.format(weekDate)} ~ ${range.last.format(weekDate)}",
                                color = colors.onSurfaceVariant, style = MoneyNoteText.Supporting)
                        }
                    }
                    ReportTotals(monthly[month] ?: emptyLedgerTotals, Modifier.weight(2.4f))
                }
                HorizontalDivider(color = colors.outlineVariant)
                AnimatedVisibility(open, enter = expandVertically(tween(170)) + fadeIn(tween(150)),
                    exit = shrinkVertically(tween(160)) + fadeOut(tween(120))) {
                    val dark = colors.surface.luminance() < 0.5f
                    val weekSurface = if (dark) Color(0xFF2C2933) else Color(0xFFF5F3F8)
                    val currentSurface = assetCurrentPeriodColor()
                    Column(Modifier.background(weekSurface)) {
                        for (week in ledgerMonthWeeks(month)) {
                            Row(
                                Modifier.fillMaxWidth()
                                    .background(if (today in week) currentSurface else weekSurface)
                                    .clickable(role = Role.Button, onClickLabel = "${number}월 일일 거래") { onWeek(month) }
                                    .heightIn(min = 44.dp).padding(horizontal = EntryGutter, vertical = 5.dp),
                                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                Text("${week.first.format(weekDate)} ~ ${week.last.format(weekDate)}",
                                    Modifier.weight(1.38f).padding(start = 10.dp), style = MoneyNoteText.Body)
                                ReportTotals(window[week.first] ?: emptyLedgerTotals, Modifier.weight(2.4f))
                            }
                            HorizontalDivider(color = colors.outlineVariant)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ReportTotals(value: Totals, modifier: Modifier) {
    val colors = MaterialTheme.colorScheme
    Row(modifier, horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
        Text("${formatMoney(value.income)}원", Modifier.weight(1f), textAlign = TextAlign.End,
            color = colors.secondary, style = MoneyNoteText.Amount)
        Column(Modifier.weight(1f), horizontalAlignment = Alignment.End) {
            Text("${formatMoney(value.expense)}원", textAlign = TextAlign.End,
                color = colors.primary, style = MoneyNoteText.Amount)
            Text("${formatMoney(value.net)}원", textAlign = TextAlign.End,
                color = colors.onSurfaceVariant, style = MoneyNoteText.Supporting)
        }
    }
}

@Composable
internal fun LedgerMemoTab(month: YearMonth, model: LedgerModel?, modifier: Modifier) {
    val colors = MaterialTheme.colorScheme
    val memos = model?.snapshot?.memos.orEmpty()
    val enabled = model?.ready == true && !model.busy
    LedgerPeriodTransition(month, modifier.fillMaxWidth()) { shown ->
        val pinned = remember(memos) { memos.filter { it.pinned }.sortedByDescending { it.updatedAt } }
        val groups = remember(shown, memos) {
            val range = monthRange(shown)
            memos.filter { !it.pinned && it.day in range }.groupBy { it.day }.toSortedMap(compareByDescending { it })
        }
        Box(Modifier.fillMaxSize().background(colors.background)) {
            if (pinned.isEmpty() && groups.isEmpty()) {
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { PanelEmpty() }
            } else {
                LazyColumn(
                    Modifier.fillMaxSize(), contentPadding = PaddingValues(start = 12.dp, end = 12.dp, top = 8.dp, bottom = 76.dp),
                    verticalArrangement = Arrangement.spacedBy(7.dp)
                ) {
                    items(pinned, key = { it.id }) { memo ->
                        LedgerMemoCard(memo, enabled, Modifier.animateItem()) {
                            model?.openMemo(LocalDate.ofEpochDay(memo.day), memo)
                        }
                    }
                    for ((day, notes) in groups) {
                        item(key = "date-$day") {
                            Text(
                                LocalDate.ofEpochDay(day).format(memoGroupDate),
                                Modifier.padding(start = 4.dp, top = 12.dp, bottom = 2.dp),
                                style = MaterialTheme.typography.titleMedium, color = colors.onSurfaceVariant
                            )
                        }
                        items(notes, key = { it.id }) { memo ->
                            LedgerMemoCard(memo, enabled, Modifier.animateItem()) {
                                model?.openMemo(LocalDate.ofEpochDay(memo.day), memo)
                            }
                        }
                    }
                }
            }
            Box(Modifier.align(Alignment.BottomEnd).padding(EntryGutter)) {
                MemoAddButton(enabled) { model?.openMemo(LocalDate.now()) }
            }
        }
    }
}

@Composable
private fun LedgerMemoCard(memo: DayMemo, enabled: Boolean, modifier: Modifier, onOpen: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    Surface(onClick = onOpen, enabled = enabled, modifier = modifier.fillMaxWidth(),
        shape = LedgerShape, color = memoSurface(memo.color, colors)) {
        Row(Modifier.padding(EntryGutter), horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically) {
            if (memo.pinned) LineIcon(Glyph.MemoPin, colors.primary, 18)
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                if (memo.title.isNotBlank()) Text(memo.title, style = MaterialTheme.typography.titleMedium)
                if (memo.body.isNotBlank()) Text(memo.body, style = MoneyNoteText.Body)
            }
        }
    }
}
