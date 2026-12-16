package com.heforgor.moneynote.ledger

import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import java.math.BigInteger
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import com.heforgor.moneynote.ui.theme.MoneyNotePalette
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.heforgor.moneynote.ui.theme.MoneyNoteText
import com.heforgor.moneynote.ui.Glyph
import com.heforgor.moneynote.ui.LineIcon
import java.time.DayOfWeek
import java.time.format.DateTimeFormatter
import java.util.Locale
import java.time.LocalDate
import java.time.LocalTime

@Composable
internal fun DailyTrades(
    entries: List<Trade>, memos: List<DayMemo>, snapshot: LedgerSnapshot, modifier: Modifier,
    onMemo: (DayMemo) -> Unit, onOpen: (Trade) -> Unit
) {
    val tradesByDay = remember(entries) {
        entries.groupBy { it.day }.mapValues { (_, dayEntries) ->
            val ids = dayEntries.mapTo(hashSetOf()) { it.id }
            val fees = dayEntries.filter { it.transferId in ids }.groupBy { it.transferId }
            dayEntries.filterNot { it.transferId in ids }.flatMap { listOf(it) + fees[it.id].orEmpty() }
        }
    }
    val memosByDay = remember(memos) { memos.groupBy { it.day } }
    val days = remember(tradesByDay, memosByDay) { (tradesByDay.keys + memosByDay.keys).sortedDescending() }
    val categoryById = remember(snapshot.categories) { snapshot.categories.associateBy { it.id } }
    val assetById = remember(snapshot.assets) { snapshot.assets.associateBy { it.id } }

    LazyColumn(
        modifier.fillMaxWidth(),
        contentPadding = PaddingValues(bottom = 6.dp)
    ) {
        for ((index, day) in days.withIndex()) {
            val trades = tradesByDay[day].orEmpty()
            item(key = "day-$day") {
                val total = remember(trades) { totals(trades) }
                DailyDateHeader(LocalDate.ofEpochDay(day), total, separated = index > 0)
            }
            items(memosByDay[day].orEmpty(), key = { "memo-${it.id}" }) { memo ->
                DailyMemoLine(memo, Modifier.animateItem()) { onMemo(memo) }
            }
            items(trades, key = { it.id }) { entry ->
                DailyTradeRow(
                    entry, categoryById[entry.categoryId], assetById,
                    Modifier.animateItem(fadeInSpec = tween(160), fadeOutSpec = tween(120)),
                    dailyStyle = true
                ) { onOpen(entry) }
            }
        }
    }
}

@Composable
internal fun DailyMemoLine(memo: DayMemo, modifier: Modifier = Modifier, onOpen: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    Row(modifier.fillMaxWidth().clickable(role = Role.Button, onClick = onOpen)
        .padding(horizontal = EntryGutter, vertical = 5.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically
    ) {
        Box(Modifier.size(6.dp).border(1.dp, colors.primary, CircleShape))
        Text(memo.title.ifBlank { memo.body }, maxLines = 1, overflow = TextOverflow.Ellipsis,
            style = MoneyNoteText.Supporting)
    }
}

private val dayOfWeekLabel = DateTimeFormatter.ofPattern("EEE", Locale.KOREAN)

@Composable
internal fun DailyDateHeader(
    day: LocalDate, total: Totals, positiveLabel: String = "수입", negativeLabel: String = "지출",
    separated: Boolean = false, modifier: Modifier = Modifier
) {
    val colors = MaterialTheme.colorScheme
    val badge = when (day.dayOfWeek) {
        DayOfWeek.SATURDAY -> MoneyNotePalette.Sky
        DayOfWeek.SUNDAY -> colors.primary
        else -> colors.onSurfaceVariant
    }
    if (separated) Spacer(Modifier.fillMaxWidth().height(6.dp).background(colors.surfaceVariant))
    Surface(modifier.fillMaxWidth(), color = colors.surface) {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Text(day.dayOfMonth.toString(), style = MoneyNoteText.DayNumber)
            Surface(shape = MaterialTheme.shapes.small, color = badge.copy(alpha = 0.14f)) {
                Text(day.format(dayOfWeekLabel), Modifier.padding(horizontal = 4.dp, vertical = 2.dp),
                    color = colors.onSurface, style = MaterialTheme.typography.labelMedium)
            }
            Text("${day.year}.${day.monthValue}", color = colors.onSurfaceVariant, style = MoneyNoteText.Supporting)
            Spacer(Modifier.weight(0.12f))
            Text("${formatMoney(total.income)}원", color = MoneyNotePalette.Sky, style = MoneyNoteText.Amount,
                modifier = Modifier.weight(1f).semantics { contentDescription = "$positiveLabel ${formatMoney(total.income)}원" }, textAlign = TextAlign.End)
            Text("${formatMoney(total.expense)}원", color = MoneyNotePalette.Red, style = MoneyNoteText.Amount,
                modifier = Modifier.weight(1f).semantics { contentDescription = "$negativeLabel ${formatMoney(total.expense)}원" }, textAlign = TextAlign.End)
        }
    }
}

@Composable
internal fun DailyTradeRow(
    entry: Trade, category: Category?, assets: Map<String, Asset>,
    modifier: Modifier = Modifier, separateCategory: Boolean = false, enabled: Boolean = true,
    dailyStyle: Boolean = false, assetDelta: BigInteger? = null, balanceAfter: BigInteger? = null,
    onLongPress: (() -> Unit)? = null, onOpen: () -> Unit
) {
    val colors = MaterialTheme.colorScheme
    val source = assets[entry.assetId]?.name.orEmpty()
    val target = assets[entry.destinationId]?.name
    val direction = if (target == null) source else "$source → $target"
    val categoryName = if (entry.transferId != null) "이체 수수료 · 연결 지출" else category?.name ?: entry.kind.label
    val icon = category?.icon ?: "↔"
    val time = LocalTime.ofSecondOfDay(entry.minute * 60L).displayTime()
    if (dailyStyle) {
        val transfer = entry.kind == TradeKind.TRANSFER
        val title = if (entry.transferId != null) categoryName else
            entry.title.ifBlank { if (transfer) direction.ifBlank { categoryName } else categoryName }
        val prefix = if (assetDelta == null && entry.kind == TradeKind.INCOME) "+" else ""
        Surface(color = colors.surface, modifier = modifier.combinedClickable(
            enabled = enabled, role = Role.Button, onClick = onOpen, onLongClick = onLongPress
        )) {
            Row(
                Modifier.fillMaxWidth().heightIn(min = 44.dp).padding(horizontal = 16.dp, vertical = 3.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Row(Modifier.weight(0.44f), verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    if (transfer) LineIcon(Glyph.Transfer, colors.onSurfaceVariant, 16)
                    Text(if (transfer) categoryName else "$icon $categoryName",
                        style = MoneyNoteText.Supporting, color = colors.onSurfaceVariant,
                        maxLines = 2, overflow = TextOverflow.Ellipsis)
                }
                Column(Modifier.weight(1f)) {
                    Text(title, style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Medium),
                        maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(if (direction.isBlank()) time else "$time  $direction",
                        style = MoneyNoteText.Supporting, color = colors.onSurfaceVariant,
                        maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                Column(Modifier.widthIn(max = 128.dp), horizontalAlignment = Alignment.End) {
                    Text("$prefix${formatMoney(assetDelta?.abs() ?: entry.amount)}원",
                        style = MoneyNoteText.Amount, textAlign = TextAlign.End,
                        color = assetDelta?.let { assetTone(it) }
                            ?: when (entry.kind) {
                                TradeKind.INCOME -> MoneyNotePalette.Sky
                                TradeKind.EXPENSE -> MoneyNotePalette.Red
                                TradeKind.TRANSFER -> colors.onSurface
                            })
                    if (balanceAfter != null) Text(assetWon(balanceAfter), color = colors.onSurfaceVariant,
                        style = MoneyNoteText.Supporting, textAlign = TextAlign.End)
                }
            }
        }
        return
    }
    val sign = when (entry.kind) {
        TradeKind.INCOME -> "+"
        TradeKind.EXPENSE -> "−"
        TradeKind.TRANSFER -> ""
    }
    Surface(
        shape = LedgerShape, color = colors.surface,
        modifier = modifier.then(Modifier.combinedClickable(
            enabled = enabled, role = Role.Button, onClick = onOpen, onLongClick = onLongPress
        ))
    ) {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 9.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            if (separateCategory) {
                Text(
                    "$icon $categoryName", Modifier.weight(0.55f), style = MaterialTheme.typography.labelMedium,
                    color = colors.onSurfaceVariant, maxLines = 2,
                    overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis
                )
            } else {
                Text(icon, style = MaterialTheme.typography.titleMedium)
            }
            Column(Modifier.weight(1f)) {
                if (separateCategory) {
                    Text(entry.title.ifBlank { categoryName }, style = MaterialTheme.typography.bodyMedium)
                } else {
                    Text(categoryName, style = MoneyNoteText.Supporting, color = colors.onSurfaceVariant)
                    if (entry.title.isNotBlank() && entry.transferId == null) Text(entry.title, style = MaterialTheme.typography.titleMedium)
                }
                Text("$time · $direction", color = colors.onSurfaceVariant, style = MaterialTheme.typography.labelMedium)
            }
            Column(Modifier.weight(0.7f), horizontalAlignment = Alignment.End) {
                val displaySign = if (assetDelta != null) "" else sign
                Text(
                    "$displaySign${formatMoney(assetDelta?.abs() ?: entry.amount)}원", textAlign = TextAlign.End,
                    color = assetDelta?.let { assetTone(it) } ?: entry.kind.tint(colors),
                    style = MaterialTheme.typography.bodyMedium
                )
                if (balanceAfter != null) Text(assetWon(balanceAfter), color = colors.onSurfaceVariant,
                    style = MoneyNoteText.Supporting, textAlign = TextAlign.End)
            }
        }
    }
}
