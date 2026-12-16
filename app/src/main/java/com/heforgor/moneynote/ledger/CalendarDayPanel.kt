package com.heforgor.moneynote.ledger

import androidx.activity.compose.BackHandler
import androidx.compose.animation.*
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.heforgor.moneynote.ui.Glyph
import com.heforgor.moneynote.ui.LineIcon
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Locale

private val weekDay = DateTimeFormatter.ofPattern("EEEE", Locale.KOREAN)
private val detailMonth = DateTimeFormatter.ofPattern("yyyy.MM", Locale.KOREAN)

@Composable
internal fun CalendarDayPanel(
    day: LocalDate, model: LedgerModel, active: Boolean, showMemos: Boolean, onToggleMemos: () -> Unit,
    onDay: (LocalDate) -> Unit, onClose: () -> Unit, onAddMemo: (LocalDate) -> Unit,
    snapshot: LedgerSnapshot = model.snapshot
) {
    val colors = MaterialTheme.colorScheme
    val enabled = active && model.ready && !model.busy
    BackHandler(active) { if (!model.busy) onClose() }
    Surface(Modifier.fillMaxSize(), shape = MaterialTheme.shapes.large, color = colors.surface) {
        Column(Modifier.fillMaxSize()) {
            AnimatedContent(
                targetState = day, modifier = Modifier.fillMaxWidth().weight(1f).clipToBounds(),
                transitionSpec = {
                    val direction = if (targetState > initialState) 1 else -1
                    (slideInHorizontally(tween(150)) { it / 6 * direction } + fadeIn(tween(140))) togetherWith
                        (slideOutHorizontally(tween(150)) { -it / 6 * direction } + fadeOut(tween(120)))
                }, label = "상세 날짜 전환"
            ) { displayed ->
                val trades = remember(displayed, snapshot.trades) {
                    snapshot.trades.filter { it.day == displayed.toEpochDay() }
                }
                val notes = remember(displayed, snapshot.memos) {
                    snapshot.memos.filter { it.day == displayed.toEpochDay() }
                }
                Column(Modifier.fillMaxSize()) {
                    DayHeader(displayed, totals(trades), showMemos, enabled, onToggleMemos)
                    HorizontalDivider(color = colors.outlineVariant)
                    LedgerError(model)
                    Crossfade(showMemos, modifier = Modifier.fillMaxWidth().weight(1f),
                        animationSpec = tween(150), label = "거래와 메모 전환") { memosShown ->
                        if (memosShown) {
                            DayMemoList(notes, enabled) { model.openMemo(displayed, it) }
                        } else {
                            DayTradeList(trades, snapshot, enabled) { model.open(it.id) }
                        }
                    }
                }
            }
            Row(
                Modifier.fillMaxWidth().background(if (showMemos) colors.surfaceVariant else colors.surface)
                    .padding(horizontal = EntryGutter, vertical = 6.dp),
                horizontalArrangement = Arrangement.spacedBy(10.dp, Alignment.End),
                verticalAlignment = Alignment.CenterVertically
            ) {
                MemoAddButton(enabled) { onAddMemo(day) }
                Surface(
                    onClick = { model.openForDay(day) }, enabled = enabled,
                    modifier = Modifier.size(54.dp).semantics { contentDescription = "거래 추가" },
                    shape = CircleShape, color = colors.primary
                ) {
                    Box(contentAlignment = Alignment.Center) { LineIcon(Glyph.Add, Color.White, 26) }
                }
            }
            HorizontalDivider(color = colors.outlineVariant)
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 3.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                EditorIcon("이전 날", Glyph.Left, enabled) { onDay(day.minusDays(1)) }
                EditorIcon("다음 날", Glyph.Right, enabled) { onDay(day.plusDays(1)) }
                Spacer(Modifier.weight(1f))
                TextButton(onClick = onClose, enabled = enabled) { Text("닫기", color = colors.onSurface) }
            }
        }
    }
}

@Composable
internal fun MemoAddButton(enabled: Boolean, onClick: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    Surface(
        onClick = onClick, enabled = enabled,
        modifier = Modifier.size(54.dp).semantics { contentDescription = "메모 추가" },
        shape = CircleShape, color = colors.surface, border = BorderStroke(com.heforgor.moneynote.ui.theme.MoneyNoteDesign.ControlBorderWidth, colors.primary)
    ) {
        Box(contentAlignment = Alignment.Center) { LineIcon(Glyph.MemoAdd, colors.primary, 25) }
    }
}

@Composable
private fun DayHeader(
    day: LocalDate, amounts: Totals, showMemos: Boolean, enabled: Boolean, onToggleMemos: () -> Unit
) {
    val colors = MaterialTheme.colorScheme
    Row(
        Modifier.fillMaxWidth().padding(start = 12.dp).heightIn(min = 54.dp),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(day.dayOfMonth.toString(), style = EntryText.Title)
        Column(Modifier.weight(0.9f)) {
            Text(day.format(weekDay), style = MaterialTheme.typography.labelMedium, color = colors.onSurface)
            Text(day.format(detailMonth), style = MaterialTheme.typography.labelSmall, color = colors.onSurfaceVariant)
        }
        Text("${formatMoney(amounts.income)}원", Modifier.weight(1f), color = colors.secondary,
            textAlign = TextAlign.End, style = MaterialTheme.typography.bodyMedium)
        Text("${formatMoney(amounts.expense)}원", Modifier.weight(1f), color = colors.primary,
            textAlign = TextAlign.End, style = MaterialTheme.typography.bodyMedium)
        IconButton(
            onClick = onToggleMemos, enabled = enabled,
            modifier = Modifier.semantics { contentDescription = if (showMemos) "거래 보기" else "메모 보기"; selected = showMemos }
        ) {
            LineIcon(Glyph.MemoList, if (showMemos) colors.primary else colors.onSurfaceVariant)
        }
    }
}

@Composable
private fun DayTradeList(trades: List<Trade>, snapshot: LedgerSnapshot, enabled: Boolean, onOpen: (Trade) -> Unit) {
    if (trades.isEmpty()) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { PanelEmpty() }
        return
    }
    val categories = remember(snapshot.categories) { snapshot.categories.associateBy { it.id } }
    val assets = remember(snapshot.assets) { snapshot.assets.associateBy { it.id } }
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(horizontal = 4.dp)) {
        items(trades, key = { it.id }) { trade ->
            DailyTradeRow(
                trade, categories[trade.categoryId], assets, modifier = Modifier.animateItem(),
                separateCategory = true, enabled = enabled
            ) { onOpen(trade) }
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
        }
    }
}

@Composable
private fun DayMemoList(notes: List<DayMemo>, enabled: Boolean, onOpen: (DayMemo) -> Unit) {
    val colors = MaterialTheme.colorScheme
    if (notes.isEmpty()) {
        Box(Modifier.fillMaxSize().background(colors.surfaceVariant), contentAlignment = Alignment.Center) {
            Text("저장된 메모가 없습니다.", color = colors.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium)
        }
        return
    }
    LazyColumn(
        Modifier.fillMaxSize().background(colors.surfaceVariant),
        contentPadding = PaddingValues(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        items(notes, key = { it.id }) { memo ->
            Surface(
                onClick = { onOpen(memo) }, enabled = enabled, modifier = Modifier.fillMaxWidth().animateItem(),
                shape = LedgerShape, color = memoSurface(memo.color, colors)
            ) {
                Row(
                    Modifier.fillMaxWidth().padding(12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.Top
                ) {
                    Column(Modifier.weight(1f)) {
                        Text(memo.title.ifBlank { memo.body }, style = EntryText.Label,
                            maxLines = 2, overflow = TextOverflow.Ellipsis)
                        if (memo.title.isNotBlank() && memo.body.isNotBlank()) {
                            Text(memo.body, maxLines = 2, overflow = TextOverflow.Ellipsis,
                                color = colors.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium)
                        }
                    }
                    if (memo.pinned) {
                        Box(Modifier.semantics { contentDescription = "고정됨" }) {
                            LineIcon(Glyph.MemoPin, colors.primary, 18)
                        }
                    }
                }
            }
        }
    }
}
