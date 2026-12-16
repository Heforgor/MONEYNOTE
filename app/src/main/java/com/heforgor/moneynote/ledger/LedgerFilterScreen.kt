package com.heforgor.moneynote.ledger

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.heforgor.moneynote.ui.AmountSummary
import com.heforgor.moneynote.ui.EmptyState
import com.heforgor.moneynote.ui.Glyph
import com.heforgor.moneynote.ui.LedgerQuickActions
import com.heforgor.moneynote.ui.LedgerUnderlineTabs
import com.heforgor.moneynote.ui.MoneyNoteButton
import com.heforgor.moneynote.ui.theme.MoneyNotePalette
import com.heforgor.moneynote.ui.theme.MoneyNoteText
import java.math.BigInteger
import java.time.LocalDate
import java.time.YearMonth
import kotlin.math.roundToInt

@Composable
internal fun LedgerFilterScreen(model: LedgerModel, initialMonth: YearMonth, onClose: () -> Unit) {
    val snapshot = model.snapshot
    val colors = MaterialTheme.colorScheme
    var period by rememberSaveable { mutableStateOf(initialMonth.toString()) }
    var assetIds by rememberSaveable { mutableStateOf<List<String>>(arrayListOf()) }
    var incomeIds by rememberSaveable { mutableStateOf<List<String>>(arrayListOf()) }
    var expenseIds by rememberSaveable { mutableStateOf<List<String>>(arrayListOf()) }
    var selectedTab by rememberSaveable { mutableIntStateOf(2) }
    var resultTab by rememberSaveable { mutableIntStateOf(0) }
    var results by rememberSaveable { mutableStateOf(false) }
    var detail by rememberSaveable { mutableStateOf<String?>(null) }
    var showMemos by rememberSaveable { mutableStateOf(false) }
    val holder = rememberSaveableStateHolder()
    val month = YearMonth.parse(period)
    val range = remember(month) { monthRange(month) }
    val parents = remember(snapshot.categories) { snapshot.categories.associate { it.id to it.parentId } }
    val assetSet = remember(assetIds) { assetIds.toSet() }
    val incomeSet = remember(incomeIds) { incomeIds.toSet() }
    val expenseSet = remember(expenseIds) { expenseIds.toSet() }
    val hasFilter = assetSet.isNotEmpty() || incomeSet.isNotEmpty() || expenseSet.isNotEmpty()
    val filtered = remember(snapshot.trades, assetSet, incomeSet, expenseSet, parents) {
        filterLedger(snapshot.trades, assetSet, incomeSet, expenseSet, parents)
    }
    val monthAll = remember(snapshot.trades, range) { snapshot.trades.filter { it.day in range } }
    val monthFiltered = remember(filtered, range) { filtered.filter { it.day in range } }
    val monthly = remember(monthFiltered) { totals(monthFiltered) }
    val base = remember(monthAll) { totals(monthAll) }
    val memos = remember(snapshot.memos, range) { snapshot.memos.filter { it.day in range } }
    val selections = remember(snapshot.assets, snapshot.categories, assetSet, incomeSet, expenseSet) {
        val assets = snapshot.assets.filter { it.id in assetSet }.map(Asset::name)
        assets + snapshot.categories.filter { it.id in incomeSet || it.id in expenseSet }.map(Category::name)
    }

    BackHandler(enabled = !model.quickOpen) {
        if (detail != null) detail = null else onClose()
    }
    Column(Modifier.fillMaxSize().background(colors.surface)) {
        val offset = if (results && resultTab == 2) 12L else 1L
        Row(Modifier.fillMaxWidth().background(if (results) colors.surfaceVariant else colors.surface),
            verticalAlignment = Alignment.CenterVertically) {
            EditorIcon("이전 기간", Glyph.Left, true) { period = month.minusMonths(offset).toString() }
            Text(if (results && resultTab == 2) "${month.year}년" else "${month.year}년 ${month.monthValue}월",
                style = MoneyNoteText.ScreenTitle)
            EditorIcon("다음 기간", Glyph.Right, true) { period = month.plusMonths(offset).toString() }
            Spacer(Modifier.weight(1f))
            EditorIcon("필터 닫기", Glyph.Close, true, onClose)
        }
        if (!results) {
            Row(Modifier.fillMaxWidth().background(colors.surfaceVariant).padding(horizontal = 12.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(if (hasFilter) selections.joinToString(", ") else "필터링 할 항목을 선택하세요",
                    Modifier.weight(1f), style = MoneyNoteText.Body)
                if (hasFilter) MoneyNoteButton("내역보기", {
                    results = true
                    holder.removeState("filter-results")
                }, emphasized = true)
            }
            Row(Modifier.fillMaxWidth().padding(vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                FilterDonut("수입", monthly.income, if (hasFilter) filterRatio(monthly.income, base.income) else 0f,
                    MoneyNotePalette.Sky, Modifier.weight(1f))
                FilterDonut("지출", monthly.expense, if (hasFilter) filterRatio(monthly.expense, base.expense) else 0f,
                    MoneyNotePalette.Red, Modifier.weight(1f))
                Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
                    Text("합계", style = MoneyNoteText.Body)
                    Text("${formatMoney(monthly.net)}원", style = MoneyNoteText.Amount)
                }
            }
            val labels = listOf("수입", "지출", "자산")
            val marked = listOf(incomeSet.isNotEmpty(), expenseSet.isNotEmpty(), assetSet.isNotEmpty())
            LedgerUnderlineTabs(labels, selectedTab, onSelect = { selectedTab = it }) { index, label, tint ->
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(label, color = tint, style = MoneyNoteText.Button)
                    if (marked[index]) Box(Modifier.size(5.dp).background(colors.primary, androidx.compose.foundation.shape.CircleShape))
                }
            }
            val ids = when (selectedTab) { 0 -> incomeSet; 1 -> expenseSet; else -> assetSet }
            val kind = if (selectedTab == 0) TradeKind.INCOME else TradeKind.EXPENSE
            val historicalAssets = remember(monthAll) { monthAll.flatMap { listOfNotNull(it.assetId, it.destinationId) }.toSet() }
            val selectableAssets = remember(snapshot.assets, snapshot.assetSettings, historicalAssets, assetSet) {
                snapshot.assets.filter { snapshot.assetSettings.visible(it) || it.id in historicalAssets || it.id in assetSet }
            }
            val groups = remember(snapshot.assetSettings, selectableAssets) {
                snapshot.assetSettings.visibleGroups(selectableAssets).map { group ->
                    group to selectableAssets.filter { snapshot.assetSettings.groupFor(it) == group.id }
                }.filter { it.second.isNotEmpty() }
            }
            val showChildren = snapshot.showSubcategories(kind)
            val categoryById = remember(snapshot.categories) { snapshot.categories.associateBy(Category::id) }
            val categories = remember(snapshot.categories, kind, monthAll, ids, showChildren, categoryById) {
                val historical = monthAll.mapNotNull(Trade::categoryId).toSet()
                val historicalParents = (historical + ids).mapNotNull { parents[it] }.toSet()
                val available = snapshot.categories.filter { it.kind == kind }
                val roots = available.filter { it.parentId == null &&
                    (it.active || it.id in ids || it.id in historical || it.id in historicalParents) }
                val children = available.filter { it.parentId != null &&
                    (it.id in ids || (showChildren && (it.id in historical || it.selectable(categoryById[it.parentId]))))
                }.groupBy(Category::parentId)
                roots.flatMap { listOf(it) + children[it.id].orEmpty() }
            }
            val all = if (selectedTab == 2) selectableAssets.map(Asset::id).toSet() else categories.map(Category::id).toSet()
            fun select(next: Set<String>) {
                when (selectedTab) {
                    0 -> incomeIds = ArrayList(next)
                    1 -> expenseIds = ArrayList(next)
                    else -> assetIds = ArrayList(next)
                }
            }
            val selectionState = when {
                all.isEmpty() || all.none(ids::contains) -> ToggleableState.Off
                all.all(ids::contains) -> ToggleableState.On
                else -> ToggleableState.Indeterminate
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                TriStateCheckbox(selectionState, onClick = { select(if (selectionState == ToggleableState.On) emptySet() else all) },
                    enabled = all.isNotEmpty())
                Text("전체 선택", style = MoneyNoteText.Body)
            }
            val assetTotals = remember(monthAll) { buildAssetFilterSummaries(monthAll) }
            val selectedAssets = remember(monthAll, assetSet) { monthAll.filter { assetMatches(it, assetSet) } }
            val categoryTotals = remember(monthAll, parents) { filterCategoryAmounts(monthAll, parents) }
            val selectedCategoryTotals = remember(selectedAssets, parents) { filterCategoryAmounts(selectedAssets, parents) }
            LazyColumn(Modifier.weight(1f)) {
                if (selectedTab == 2) {
                    for ((group, assets) in groups) {
                        item(key = group.id) { Text(group.name, Modifier.fillMaxWidth().background(colors.surfaceVariant).padding(10.dp)) }
                        items(assets, key = Asset::id) { asset ->
                            val total = assetTotals[asset.id] ?: FilterAssetSummary()
                            FilterCheckRow(asset.name, asset.id in ids,
                                "수입 ${formatMoney(total.income)} · 지출 ${formatMoney(total.expense)}\n이체입금 ${formatMoney(total.incoming)} · 이체출금 ${formatMoney(total.outgoing)}") {
                                select(if (asset.id in ids) ids - asset.id else ids + asset.id)
                            }
                        }
                    }
                } else items(categories, key = Category::id) { category ->
                    val total = categoryTotals[category.id] ?: BigInteger.ZERO
                    val matching = selectedCategoryTotals[category.id] ?: BigInteger.ZERO
                    val amount = if (assetSet.isEmpty()) "${formatMoney(total)}원" else
                        "전체 ${formatMoney(total)}원 · 선택 자산 ${formatMoney(matching)}원"
                    val label = category.parentId?.let { categoryById[it]?.name }
                        ?.let { "${category.name} ($it)" } ?: category.name
                    FilterCheckRow("${category.icon} $label".trim(), category.id in ids, amount) {
                        select(if (category.id in ids) ids - category.id else ids + category.id)
                    }
                }
            }
        } else holder.SaveableStateProvider("filter-results") {
            LedgerUnderlineTabs(listOf("일일", "달력", "월별"), resultTab, onSelect = { resultTab = it })
            val summary = if (resultTab == 2) remember(filtered, month.year) {
                totals(filtered.filter { it.day in yearRange(month.year) })
            } else monthly
            AmountSummary("수입", "지출", MoneyNotePalette.Sky, MoneyNotePalette.Red,
                listOf(summary.income, summary.expense, summary.net).map(::formatMoney), flat = true)
            when (resultTab) {
                1 -> LedgerCalendar(month, snapshot.copy(trades = filtered), detail?.let(LocalDate::parse), Modifier.weight(1f),
                    onMonth = { period = it.toString() }) { day ->
                    detail = day.toString()
                    showMemos = false
                }
                2 -> YearlyLedger(month.year, filtered, Modifier.weight(1f)) {
                    period = it.toString()
                    resultTab = 0
                }
                else -> if (monthFiltered.isEmpty() && memos.isEmpty()) EmptyState(Modifier.weight(1f).fillMaxWidth(), Glyph.EmptyBook)
                else DailyTrades(monthFiltered, memos, snapshot, Modifier.weight(1f), { model.openMemo(LocalDate.ofEpochDay(it.day), it) }) {
                    model.open(it.id)
                }
            }
            LedgerQuickActions(model)
            Row(Modifier.fillMaxWidth().background(colors.surfaceVariant).padding(horizontal = 12.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically) {
                Text(selections.joinToString(", "), Modifier.weight(1f), maxLines = 2, overflow = TextOverflow.Ellipsis)
                TextButton(onClick = { results = false }) { Text("수정") }
            }
        }
    }
    val selectedDay = detail?.let(LocalDate::parse)
    if (selectedDay != null && results && !model.quickOpen) {
        Dialog(onDismissRequest = { detail = null }, properties = DialogProperties(usePlatformDefaultWidth = false)) {
            Box(Modifier.fillMaxWidth().fillMaxHeight(0.91f).padding(horizontal = 6.dp)) {
                CalendarDayPanel(selectedDay, model, true, showMemos, { showMemos = !showMemos }, onDay = {
                    detail = it.toString()
                    period = YearMonth.from(it).toString()
                }, onClose = { detail = null }, onAddMemo = { showMemos = true; model.openMemo(it) },
                    snapshot = snapshot.copy(trades = filtered))
            }
        }
    }
}

@Composable
private fun FilterCheckRow(title: String, selected: Boolean, amount: String, onClick: () -> Unit) {
    Row(Modifier.fillMaxWidth().clickable(onClick = onClick).padding(end = 12.dp, top = 4.dp, bottom = 4.dp),
        verticalAlignment = Alignment.CenterVertically) {
        Checkbox(selected, onCheckedChange = null, modifier = Modifier.padding(horizontal = 14.dp))
        Text(title, Modifier.weight(1f).padding(end = 6.dp), style = MoneyNoteText.Body)
        Text(amount, style = MoneyNoteText.Supporting, color = if (selected) MaterialTheme.colorScheme.onSurface
            else MaterialTheme.colorScheme.onSurfaceVariant)
    }
    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
}

@Composable
private fun FilterDonut(label: String, amount: BigInteger, ratio: Float, color: Color, modifier: Modifier) {
    Column(modifier, horizontalAlignment = Alignment.CenterHorizontally) {
        Text(label, style = MoneyNoteText.Body)
        Box(Modifier.size(62.dp), contentAlignment = Alignment.Center) {
            Canvas(Modifier.matchParentSize()) {
                val stroke = 7.dp.toPx()
                val ring = Size(size.width - stroke, size.height - stroke)
                val inset = Offset(stroke / 2, stroke / 2)
                drawArc(color.copy(alpha = .24f), -90f, 360f, false, topLeft = inset, size = ring, style = Stroke(stroke))
                if (ratio > 0f) drawArc(color, -90f, ratio * 360f, false, topLeft = inset, size = ring, style = Stroke(stroke))
            }
            Text("${(ratio * 100f).roundToInt()}%", style = MoneyNoteText.Supporting)
        }
        Text("${formatMoney(amount)}원", color = color, style = MoneyNoteText.Amount)
    }
}

private data class FilterAssetSummary(
    val income: BigInteger = BigInteger.ZERO, val expense: BigInteger = BigInteger.ZERO,
    val incoming: BigInteger = BigInteger.ZERO, val outgoing: BigInteger = BigInteger.ZERO
)

private fun buildAssetFilterSummaries(trades: List<Trade>): Map<String, FilterAssetSummary> {
    val summaries = mutableMapOf<String, FilterAssetSummary>()
    fun update(id: String, transform: (FilterAssetSummary) -> FilterAssetSummary) {
        summaries[id] = transform(summaries[id] ?: FilterAssetSummary())
    }
    for (trade in trades) {
        val amount = trade.amount.toBigInteger()
        when (trade.kind) {
            TradeKind.INCOME -> update(trade.assetId) { it.copy(income = it.income + amount) }
            TradeKind.EXPENSE -> update(trade.assetId) { it.copy(expense = it.expense + amount) }
            TradeKind.TRANSFER -> {
                update(trade.assetId) { it.copy(outgoing = it.outgoing + amount) }
                trade.destinationId?.let { id -> update(id) { it.copy(incoming = it.incoming + amount) } }
            }
        }
    }
    return summaries
}

private fun filterCategoryAmounts(entries: List<Trade>, parents: Map<String, String?>): Map<String, BigInteger> =
    buildMap {
        for (trade in entries) {
            if (trade.kind == TradeKind.TRANSFER) continue
            val id = trade.categoryId ?: continue
            val amount = trade.amount.toBigInteger()
            put(id, getOrDefault(id, BigInteger.ZERO) + amount)
            parents[id]?.let { parent -> put(parent, getOrDefault(parent, BigInteger.ZERO) + amount) }
        }
    }
