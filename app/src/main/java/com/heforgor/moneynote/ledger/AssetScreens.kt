package com.heforgor.moneynote.ledger

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.heforgor.moneynote.ui.AmountSummary
import com.heforgor.moneynote.ui.EmptyState
import com.heforgor.moneynote.ui.Glyph
import com.heforgor.moneynote.ui.LineIcon
import com.heforgor.moneynote.ui.MoneyNoteDialog
import com.heforgor.moneynote.ui.theme.MoneyNoteText
import com.heforgor.moneynote.ui.theme.MoneyNoteDesign
import java.math.BigInteger
import java.time.LocalDate
import java.time.YearMonth
import java.time.format.DateTimeFormatter

internal const val AssetHome = "asset-home"

@Composable
internal fun AssetWorkspace(model: LedgerModel, initial: String = AssetHome, onExit: () -> Unit = {}) {
    var page by rememberSaveable(initial) { mutableStateOf(initial) }
    var selected by rememberSaveable(initial) { mutableStateOf<String?>(null) }
    var editingFrom by rememberSaveable(initial) { mutableStateOf(initial) }
    var performanceFrom by rememberSaveable(initial) { mutableStateOf(initial) }
    var monthKey by rememberSaveable(initial) { mutableStateOf(YearMonth.now().toString()) }
    var tab by rememberSaveable(initial) { mutableIntStateOf(0) }
    var chart by rememberSaveable(initial) { mutableStateOf(false) }
    val month = YearMonth.parse(monthKey)
    val asset = model.snapshot.assets.firstOrNull { it.id == selected }
    fun close() {
        when {
            page == "edit" && page != initial -> page = editingFrom
            page == "performance" && page != initial -> page = performanceFrom
            page == initial -> onExit()
            else -> page = initial
        }
    }
    BackHandler(page != AssetHome) { if (!model.busy) close() }
    when (page) {
        AssetHome -> AssetOverview(model, onStats = { page = "stats"; monthKey = YearMonth.now().toString() },
            onMenu = { page = it; if (it == "edit") { selected = null; editingFrom = AssetHome } },
            onAsset = { item ->
                selected = item.id
                monthKey = YearMonth.now().toString()
                tab = 0
                chart = false
                page = "detail"
            })
        "stats" -> {
            val today = LocalDate.now()
            val snapshot = model.snapshot
            val points = remember(snapshot, month, today) { assetPoints(monthPeriods(month), snapshot, null, today) }
            Column(Modifier.fillMaxSize()) {
                AssetPeriodHeader("전체통계", month.toString(), ::close) { monthKey = month.plusMonths(it).toString() }
                AssetCharts(points, overall = true, Modifier.weight(1f).verticalScroll(rememberScrollState()))
            }
        }
        "detail" -> if (asset != null) AssetDetail(
            model, asset, month, tab, chart, ::close,
            onMonth = { monthKey = it.toString() }, onTab = { tab = it }, onChart = { chart = !chart },
            onEdit = { editingFrom = "detail"; page = "edit" },
            onPerformance = { performanceFrom = "detail"; page = "performance" }
        ) else EmptyState(Modifier.fillMaxWidth(), Glyph.Coins)
        "edit" -> AssetInfoEditor(model, asset, onBack = ::close)
        "performance" -> CardPerformanceSettings(model, ::close)
        "groups", "deletedGroups" -> AssetGroupManager(model, page == "deletedGroups", ::close)
        else -> AssetListManager(model, page, ::close) { item ->
            selected = item?.id
            editingFrom = page
            page = "edit"
        }
    }
}

@Composable
private fun AssetOverview(model: LedgerModel, onStats: () -> Unit, onMenu: (String) -> Unit, onAsset: (Asset) -> Unit) {
    val snapshot = model.snapshot
    val colors = MaterialTheme.colorScheme
    val today = LocalDate.now()
    val total = remember(snapshot, today) { assetTotals(snapshot, today) }
    val visible = snapshot.assets.filter(snapshot.assetSettings::visible)
    val groups = snapshot.assetSettings.visibleGroups(visible)
    var collapsed by rememberSaveable { mutableStateOf(arrayListOf<String>()) }
    var menu by remember { mutableStateOf(false) }
    Column(Modifier.fillMaxSize().background(colors.surface)) {
        Row(Modifier.fillMaxWidth().padding(start = EntryGutter), verticalAlignment = Alignment.CenterVertically) {
            Text("자산", Modifier.weight(1f), style = MoneyNoteText.ScreenTitle)
            EditorIcon("전체통계", Glyph.Chart, model.ready, onStats)
            Box {
                EditorIcon("자산 메뉴", Glyph.Overflow, model.ready) { menu = true }
                DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                    listOf("추가" to "edit", "표시/숨김" to "visibility", "삭제" to "delete", "순서 변경" to "order")
                        .forEach { (label, route) ->
                            DropdownMenuItem(text = { Text(label, style = MoneyNoteText.Body) }, onClick = {
                                menu = false
                                onMenu(route)
                            })
                        }
                }
            }
        }
        AmountSummary("자산", "부채", colors.secondary, colors.primary,
            listOf(total.assets, total.debt, total.net).map(::formatMoney), flat = true)
        LedgerError(model)
        LazyColumn(Modifier.fillMaxSize()) {
            groups.forEach { group ->
                val members = visible.filter { snapshot.assetSettings.groupFor(it) == group.id }
                if (members.isNotEmpty() || group.kind in AssetKind.existingGroups) item(group.id) {
                    val balances = remember(snapshot, members, today) { members.associate { it.id to assetBalance(it, snapshot, today) } }
                    val debts = remember(snapshot, members, today) {
                        if (group.kind == AssetKind.CARD) members.associate { it.id to cardDebt(it, snapshot, today) } else emptyMap()
                    }
                    val open = group.id !in collapsed
                    fun sum(cardValue: (CardDebt) -> BigInteger?): BigInteger? =
                        debts.values.map(cardValue).let { parts ->
                            if (parts.any { it == null }) null else parts.filterNotNull().fold(BigInteger.ZERO, BigInteger::add)
                        }
                    AssetOverviewRow(
                        group.name, balances.values.fold(BigInteger.ZERO, BigInteger::add),
                        if (group.kind == AssetKind.CARD) sum { it.scheduled } to sum { it.unbilled } else null,
                        heading = true, expanded = open
                    ) {
                        collapsed = ArrayList(if (open) collapsed + group.id else collapsed - group.id)
                    }
                    AnimatedVisibility(open, enter = expandVertically(), exit = shrinkVertically()) {
                        Column {
                            members.forEach { asset ->
                                val debt = debts[asset.id]
                                AssetOverviewRow(asset.name, balances.getValue(asset.id),
                                    debt?.let { it.scheduled to it.unbilled }) { onAsset(asset) }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun AssetOverviewRow(
    name: String, balance: BigInteger, card: Pair<BigInteger?, BigInteger?>?, heading: Boolean = false,
    expanded: Boolean = true, onClick: () -> Unit
) {
    val colors = MaterialTheme.colorScheme
    val touch = remember { MutableInteractionSource() }
    val pressed by touch.collectIsPressedAsState()
    val fill by animateColorAsState(
        if (heading || pressed) colors.surfaceVariant else colors.surface,
        tween(MoneyNoteDesign.SELECTION_DURATION_MILLIS), label = "자산 행 배경"
    )
    Row(Modifier.fillMaxWidth().heightIn(min = 48.dp)
        .background(fill)
        .clickable(interactionSource = touch, indication = null, role = Role.Button, onClick = onClick)
        .semantics { if (heading) stateDescription = if (expanded) "펼쳐짐" else "접힘" }
        .padding(horizontal = EntryGutter, vertical = 6.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically
    ) {
        Text(name, Modifier.weight(1.1f), style = if (heading) MaterialTheme.typography.titleMedium else MoneyNoteText.Body)
        if (card == null) Text(assetWon(balance.abs()), Modifier.weight(1f), textAlign = TextAlign.End,
            color = assetTone(balance), style = MoneyNoteText.Amount)
        else listOf("결제예정금액" to card.first, "미결제금액" to card.second).forEach { (label, value) ->
            Column(Modifier.weight(1f), horizontalAlignment = Alignment.End) {
                if (heading) Text(label, textAlign = TextAlign.End, color = colors.onSurfaceVariant,
                    style = MaterialTheme.typography.labelSmall)
                Text(value?.let(::assetWon) ?: "—", textAlign = TextAlign.End,
                    color = if (value != null && value.signum() != 0) colors.primary else colors.onSurface,
                    style = MoneyNoteText.Amount)
            }
        }
    }
    HorizontalDivider(color = colors.outlineVariant)
}

@Composable
internal fun assetTone(amount: BigInteger): androidx.compose.ui.graphics.Color {
    val colors = MaterialTheme.colorScheme
    return when (amount.signum()) { -1 -> colors.onPrimaryContainer; 1 -> colors.secondary; else -> colors.onSurface }
}

private fun monthPeriods(month: YearMonth) = (5L downTo 0L).map {
    val value = month.minusMonths(it)
    "${value.monthValue}월" to monthRange(value)
}

private fun yearPeriods(year: Int) = (year - 5..year).map { "${it}년" to yearRange(it) }
private val shortAssetDate = DateTimeFormatter.ofPattern("yy.M.d")
internal fun assetRange(range: LedgerDateRange) =
    "${range.first.format(shortAssetDate)} ~ ${range.last.format(shortAssetDate)}"

@Composable
private fun AssetPeriodHeader(title: String, period: String, back: () -> Unit, move: (Long) -> Unit) {
    EditorBar(title, back, MoneyNoteText.ScreenTitle) {
        EditorIcon("이전 기간", Glyph.Left) { move(-1L) }
        Text(period, style = MoneyNoteText.InputValue)
        EditorIcon("다음 기간", Glyph.Right) { move(1L) }
    }
}

@Composable
private fun AssetDetail(
    model: LedgerModel, asset: Asset, month: YearMonth, tab: Int, chart: Boolean,
    onBack: () -> Unit, onMonth: (YearMonth) -> Unit, onTab: (Int) -> Unit, onChart: () -> Unit,
    onEdit: () -> Unit, onPerformance: () -> Unit
) {
    val colors = MaterialTheme.colorScheme
    val snapshot = model.snapshot
    val today = LocalDate.now()
    val entries = remember(asset, snapshot) { assetEntries(asset, snapshot) }
    val years = remember(entries, today, snapshot.assetSettings, asset.id) {
        val opening = snapshot.assetSettings.profile(asset.id).openedDay?.let { LocalDate.ofEpochDay(it).year }
        (entries.map { LocalDate.ofEpochDay(it.day).year } + listOfNotNull(opening, today.year)).distinct().sortedDescending()
    }
    val annualRange = LedgerDateRange(LocalDate.of(years.last(), 1, 1), LocalDate.of(years.first(), 12, 31))
    val range = when (tab) { 0 -> monthRange(month); 1 -> yearRange(month.year); else -> annualRange }
    val rows = entries.filter { it.day in range && it.day <= today.toEpochDay() }
    val flow = assetFlow(rows)
    val running = assetBalance(asset, snapshot, minOf(range.last, today))
    val cardMonth = when {
        tab == 0 -> month
        month.year == today.year -> YearMonth.from(today)
        else -> YearMonth.of(month.year, 12)
    }
    val assets = snapshot.assets.associateBy { it.id }
    val categories = snapshot.categories.associateBy { it.id }
    var picked by remember { mutableStateOf<Trade?>(null) }
    var delete by remember { mutableStateOf<Trade?>(null) }
    Column(Modifier.fillMaxSize().background(colors.surface)) {
        AssetPeriodHeader(asset.name, if (tab == 0) month.toString() else "${month.year}년", onBack) {
            onMonth(if (tab == 0) month.plusMonths(it) else month.plusYears(it))
        }
        Row(Modifier.fillMaxWidth()) {
            listOf("일일", "월별", "연별").forEachIndexed { index, label ->
                val selected = tab == index
                Box(Modifier.weight(1f).heightIn(min = 44.dp).selectable(selected, role = Role.Tab) { onTab(index) },
                    contentAlignment = Alignment.Center) {
                    Text(label, style = MoneyNoteText.Button, color = if (selected) colors.onSurface else colors.onSurfaceVariant)
                    if (selected) Box(Modifier.align(Alignment.BottomCenter).fillMaxWidth().height(3.dp).background(colors.primary))
                }
            }
        }
        Row(Modifier.fillMaxWidth().padding(start = EntryGutter), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("사용기간", style = MoneyNoteText.Supporting, color = colors.onSurfaceVariant)
                Text(assetRange(range), style = MoneyNoteText.Supporting)
            }
            EditorIcon(if (chart) "목록" else "그래프", if (chart) Glyph.MemoList else Glyph.Chart, onClick = onChart)
            EditorIcon("자산정보 수정", Glyph.Edit, !model.busy, onEdit)
        }
        AssetFlowSummary(flow, if (tab == 2) null else running)
        if (asset.kind == AssetKind.CARD) {
            CardPerformanceStrip(cardPerformance(asset, snapshot, cardMonth, today), onPerformance)
            val debt = remember(asset, snapshot, today) { cardDebt(asset, snapshot, today) }
            val notice = when {
                debt.scheduled == null -> "연결되지 않은 카드 입출금이 있어 결제 기간별 금액을 확인할 수 없습니다."
                debt.undated.signum() > 0 -> "기간을 확인할 수 없는 부채 ${assetWon(debt.undated)}"
                else -> null
            }
            notice?.let {
                Text(it, Modifier.fillMaxWidth().padding(horizontal = EntryGutter, vertical = 5.dp),
                    style = MoneyNoteText.Supporting, color = colors.onSurfaceVariant)
            }
        }
        LedgerError(model)
        Box(Modifier.weight(1f).fillMaxWidth().background(colors.background)) {
            if (chart) {
                val periods = if (tab == 0) monthPeriods(month) else yearPeriods(month.year)
                val points = remember(periods, snapshot, asset, today) { assetPoints(periods, snapshot, asset, today) }
                AssetCharts(points, false, Modifier.verticalScroll(rememberScrollState()).padding(bottom = 76.dp))
            } else if (tab == 0) {
                val groups = rows.asReversed().groupBy { it.day }
                if (groups.isEmpty()) EmptyState(Modifier.align(Alignment.Center).fillMaxWidth(), Glyph.EmptyBook)
                LazyColumn(contentPadding = PaddingValues(bottom = 76.dp)) {
                    groups.entries.forEachIndexed { index, (day, transactions) ->
                        item("date-$day") {
                            DailyDateHeader(LocalDate.ofEpochDay(day), assetFlow(transactions),
                                positiveLabel = "입금", negativeLabel = "출금", separated = index > 0)
                            snapshot.memos.filter { it.day == day }.forEach { memo ->
                                DailyMemoLine(memo) { model.openMemo(LocalDate.ofEpochDay(day), memo) }
                            }
                        }
                        items(transactions, key = { it.id }) { row ->
                            val trade = row.trade
                            if (trade == null) AdjustmentRow(row)
                            else DailyTradeRow(trade, categories[trade.categoryId], assets,
                                dailyStyle = true,
                                assetDelta = row.delta, balanceAfter = row.running,
                                onLongPress = if (asset.kind == AssetKind.CARD && trade.kind == TradeKind.EXPENSE &&
                                    trade.transferId == null) ({ picked = trade }) else null
                            ) { model.open(trade.id) }
                        }
                    }
                }
            } else {
                val periods = if (tab == 1) (12 downTo 1).map { n ->
                    val current = YearMonth.of(month.year, n)
                    Triple("${n}월", monthRange(current), current)
                } else years.map { year -> Triple("${year}년", yearRange(year), YearMonth.of(year, month.monthValue)) }
                LazyColumn(contentPadding = PaddingValues(bottom = 76.dp)) {
                    items(periods) { (label, period, selected) ->
                        val end = minOf(period.last, today)
                        PeriodAssetRow(label, period, assetFlow(entries.filter { it.day in period && it.day <= end.toEpochDay() }),
                            assetBalance(asset, snapshot, end), today in period) {
                            onMonth(selected)
                            onTab(if (tab == 1) 0 else 1)
                        }
                    }
                }
            }
            Row(Modifier.align(Alignment.BottomEnd).padding(EntryGutter), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (asset.kind == AssetKind.CARD) OutlinedButton(
                    onClick = { model.openForAsset(asset, payment = true) },
                    modifier = Modifier.size(52.dp), shape = CircleShape,
                    contentPadding = PaddingValues(0.dp), border = androidx.compose.foundation.BorderStroke(MoneyNoteDesign.ControlBorderWidth, colors.primary),
                    colors = ButtonDefaults.outlinedButtonColors(containerColor = colors.surface, contentColor = colors.primary)
                ) { Text("결제", style = MoneyNoteText.Supporting) }
                FloatingActionButton(onClick = { model.openForAsset(asset) }, shape = CircleShape,
                    containerColor = colors.primary, contentColor = androidx.compose.ui.graphics.Color.White,
                    elevation = FloatingActionButtonDefaults.elevation(0.dp)) {
                    LineIcon(Glyph.Add, androidx.compose.ui.graphics.Color.White, 24)
                }
            }
        }
    }
    picked?.let { trade ->
        val excluded = trade.id in snapshot.assetSettings.exclusions
        MoneyNoteDialog("카드 거래", { picked = null }, actions = {}) {
            TextButton(onClick = { picked = null; model.open(trade.id) }) { Text("수정") }
            TextButton(onClick = { picked = null; model.cardExclusion(trade.id, !excluded) }) {
                Text(if (excluded) "카드 실적에 포함" else "카드 실적에서 제외")
            }
            TextButton(onClick = { picked = null; delete = trade }) { Text("삭제") }
        }
    }
    delete?.let { trade ->
        ConfirmAction("거래를 삭제할까요?", "카드 실적과 자산 잔액에 반영됩니다.", { delete = null }, "삭제") {
            delete = null
            model.deleteAssetTrade(trade)
        }
    }
}

@Composable
private fun AssetFlowSummary(flow: Totals, running: BigInteger?) {
    val colors = MaterialTheme.colorScheme
    HorizontalDivider(color = colors.outlineVariant)
    Row(Modifier.fillMaxWidth().heightIn(min = 50.dp), verticalAlignment = Alignment.CenterVertically) {
        val items = listOf(Triple("입금", flow.income, colors.secondary), Triple("출금", flow.expense, colors.primary),
            Triple("합계", flow.net, colors.onSurface)) + listOfNotNull(running?.let { Triple("누적잔액", it, assetTone(it)) })
        items.forEach { (label, amount, color) ->
            Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
                Text(label, style = MoneyNoteText.Supporting)
                Text(formatMoney(amount), Modifier.fillMaxWidth(), textAlign = TextAlign.Center, style = MoneyNoteText.Amount, color = color)
            }
        }
    }
    HorizontalDivider(color = colors.outlineVariant)
}

@Composable
private fun PeriodAssetRow(label: String, range: LedgerDateRange, flow: Totals, running: BigInteger, current: Boolean, onClick: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    val background = if (current) assetCurrentPeriodColor() else colors.surface
    Row(Modifier.fillMaxWidth().background(background).clickable(role = Role.Button, onClick = onClick)
        .padding(horizontal = EntryGutter, vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        Column(Modifier.weight(1.12f)) {
            Text(label, style = MaterialTheme.typography.titleMedium)
            Text(assetRange(range), color = colors.onSurfaceVariant, style = MoneyNoteText.Supporting)
        }
        Column(Modifier.weight(1f), horizontalAlignment = Alignment.End) {
            Text(assetWon(flow.income), color = colors.secondary, style = MoneyNoteText.Amount)
            Text(assetWon(flow.net), color = colors.onSurfaceVariant, style = MoneyNoteText.Supporting)
        }
        Column(Modifier.weight(1f), horizontalAlignment = Alignment.End) {
            Text(assetWon(flow.expense), color = colors.primary, style = MoneyNoteText.Amount)
            Text(assetWon(running), color = colors.onSurfaceVariant, style = MoneyNoteText.Supporting)
        }
    }
    HorizontalDivider(color = colors.outlineVariant)
}



@Composable
private fun AdjustmentRow(entry: AssetEntry) {
    val colors = MaterialTheme.colorScheme
    Surface(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 2.dp), shape = LedgerShape) {
        Row(Modifier.padding(12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically) {
            Text("잔액 조정", Modifier.weight(1f), style = MoneyNoteText.Body)
            Column(horizontalAlignment = Alignment.End) {
                Text(assetWon(entry.delta), color = assetTone(entry.delta), style = MoneyNoteText.Amount)
                Text(assetWon(entry.running), color = colors.onSurfaceVariant, style = MoneyNoteText.Supporting)
            }
        }
    }
}
