package com.heforgor.moneynote.ledger

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.heforgor.moneynote.ui.EmptyState
import com.heforgor.moneynote.ui.Glyph
import com.heforgor.moneynote.ui.LedgerUnderlineTabs
import com.heforgor.moneynote.ui.LineIcon
import com.heforgor.moneynote.ui.theme.MoneyNoteText
import java.math.BigInteger
import java.time.LocalDate
import java.time.YearMonth

@Composable
internal fun LedgerStatisticsScreen(model: LedgerModel) {
    val colors = MaterialTheme.colorScheme
    val snapshot = model.snapshot
    var period by rememberSaveable { mutableStateOf(StatisticsPeriod.MONTH) }
    var anchorDay by rememberSaveable { mutableLongStateOf(LocalDate.now().toEpochDay()) }
    var firstDay by rememberSaveable { mutableStateOf<Long?>(null) }
    var lastDay by rememberSaveable { mutableStateOf<Long?>(null) }
    var kind by rememberSaveable { mutableStateOf(TradeKind.EXPENSE) }
    var groupKey by rememberSaveable { mutableStateOf<String?>(null) }
    var childKey by rememberSaveable { mutableStateOf(STATS_ALL) }
    var previousColorIndex by rememberSaveable { mutableIntStateOf(0) }
    val mainScroll = rememberLazyListState()
    val query = remember(period, anchorDay, firstDay, lastDay) {
        StatisticsRange(period, LocalDate.ofEpochDay(anchorDay),
            firstDay?.let(LocalDate::ofEpochDay), lastDay?.let(LocalDate::ofEpochDay))
    }
    val index = remember(snapshot.trades, snapshot.categories) { StatisticsIndex(snapshot.trades, snapshot.categories) }
    val summary = remember(index, query) { index.summary(query.range) }
    val mainGroups = summary.groups(kind)
    val group = groupKey?.let { index.groupInfo(it, kind) }
    val back: () -> Unit = { groupKey = null; childKey = STATS_ALL }
    BackHandler(enabled = group != null, onBack = back)

    fun changeRange(value: StatisticsRange) {
        firstDay = value.customStart?.toEpochDay()
        lastDay = value.customEnd?.toEpochDay()
        anchorDay = value.anchor.toEpochDay()
        period = value.period
    }

    Column(Modifier.fillMaxSize().background(colors.surface)) {
        StatisticsHeader(query, group, ::changeRange, back)
        if (!model.ready) {
            Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                if (model.busy) CircularProgressIndicator()
                else TextButton(onClick = model::connect) { Text("다시 시도") }
            }
            LedgerError(model)
        } else if (group == null) {
            val modes = listOf(TradeKind.INCOME, TradeKind.EXPENSE)
            LedgerUnderlineTabs(modes.map { it.label }, modes.indexOf(kind), onSelect = { kind = modes[it] }) { tab, label, tint ->
                val amount = if (tab == 0) summary.total.income else summary.total.expense
                StatisticsTabLabel(label, amount, tint)
            }
            LazyColumn(state = mainScroll, modifier = Modifier.weight(1f).fillMaxWidth()) {
                if (mainGroups.isEmpty()) {
                    item { EmptyState(Modifier.fillMaxWidth().heightIn(min = 220.dp), Glyph.Chart) }
                } else {
                    val chartSafe = statisticsPiePossible(mainGroups)
                    val total = if (kind == TradeKind.INCOME) summary.total.income else summary.total.expense
                    item {
                        if (chartSafe) key(query, kind) { StatisticsPie(mainGroups, total) }
                        else Text("현재 금액 구성은 원형 그래프로 표시할 수 없습니다. 분류별 실제 금액을 확인하세요.",
                            Modifier.padding(EntryGutter), style = MoneyNoteText.Supporting, color = colors.onSurfaceVariant)
                    }
                    item { Spacer(Modifier.fillMaxWidth().height(8.dp).background(colors.surfaceVariant)) }
                    items(mainGroups.size, key = { mainGroups[it].key }) { position ->
                        val item = mainGroups[position]
                        StatisticsGroupRow(item, total, statisticsColor(position), chartSafe) {
                            previousColorIndex = position
                            childKey = STATS_ALL
                            groupKey = item.key
                        }
                    }
                }
            }
        } else {
            val currentRank = mainGroups.indexOfFirst { it.key == group.key }
            val lineColor = statisticsColor(if (currentRank >= 0) currentRank else previousColorIndex)
            val showChildren = snapshot.showSubcategories(kind)
            val detail = remember(index, query, kind, group.key, childKey, showChildren) {
                index.detail(query, kind, group.key, childKey, showChildren)
            }
            LaunchedEffect(detail.activeChild) { childKey = detail.activeChild }
            LedgerError(model)
            StatisticsDetailBody(query, kind, detail, lineColor, model) { childKey = it }
        }
    }
}

@Composable
private fun StatisticsHeader(
    query: StatisticsRange, group: StatisticsGroup?, onRange: (StatisticsRange) -> Unit, onBack: () -> Unit
) {
    val colors = MaterialTheme.colorScheme
    var showMenu by remember { mutableStateOf(false) }
    var pickMonth by remember { mutableStateOf(false) }
    var pickStart by remember { mutableStateOf<Boolean?>(null) }
    var headerHeight by remember { mutableIntStateOf(0) }
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val inlineTitle = group != null && query.period != StatisticsPeriod.CUSTOM &&
            maxWidth >= (if (query.period == StatisticsPeriod.WEEK) 430.dp else 390.dp)
        Column(Modifier.fillMaxWidth().onSizeChanged { headerHeight = it.height }) {
            if (group != null && !inlineTitle) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    StatisticsArrow("뒤로가기", Glyph.Left, onBack)
                    Text("${group.icon} ${group.name}".trim(), Modifier.weight(1f), style = MoneyNoteText.ScreenTitle)
                }
            }
            Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).padding(end = 6.dp),
                verticalAlignment = Alignment.CenterVertically) {
                if (group != null && inlineTitle) {
                    StatisticsArrow("뒤로가기", Glyph.Left, onBack)
                    Text("${group.icon} ${group.name}".trim(), Modifier.weight(0.9f), style = MoneyNoteText.ScreenTitle)
                }
                if (query.period == StatisticsPeriod.CUSTOM) {
                    val dates = query.range
                    Row(Modifier.weight(1f), horizontalArrangement = Arrangement.SpaceEvenly,
                        verticalAlignment = Alignment.CenterVertically) {
                        StatisticsDateButton(dates.first, "시작일", Modifier.weight(1f)) { pickStart = true }
                        Text("~", color = colors.onSurfaceVariant)
                        StatisticsDateButton(dates.last, "종료일", Modifier.weight(1f)) { pickStart = false }
                    }
                } else {
                    Box(Modifier.weight(if (inlineTitle) 1.45f else 1f)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            StatisticsArrow("이전 기간", Glyph.Left) { onRange(query.step(-1)) }
                            val dateModifier = Modifier.weight(1f, fill = false)
                            val selectable = if (query.period == StatisticsPeriod.MONTH) dateModifier.clickable(
                                role = Role.Button, onClickLabel = "연·월 선택"
                            ) { pickMonth = true } else dateModifier
                            Text(query.label, selectable.padding(vertical = 6.dp), style = MoneyNoteText.InputValue,
                                textAlign = TextAlign.Center)
                            StatisticsArrow("다음 기간", Glyph.Right) { onRange(query.step(1)) }
                        }
                    }
                }
                Box {
                    OutlinedButton(onClick = { showMenu = true }, contentPadding = PaddingValues(horizontal = 8.dp),
                        colors = ButtonDefaults.outlinedButtonColors(contentColor = colors.onSurface),
                        border = androidx.compose.foundation.BorderStroke(com.heforgor.moneynote.ui.theme.MoneyNoteDesign.ControlBorderWidth, colors.outline),
                        shape = MaterialTheme.shapes.small) {
                        Text(query.period.label, style = MoneyNoteText.Supporting)
                        LineIcon(Glyph.Down, colors.onSurface, 16)
                    }
                    DropdownMenu(expanded = showMenu, onDismissRequest = { showMenu = false }) {
                        StatisticsPeriod.entries.forEach { mode ->
                            DropdownMenuItem(text = { Text(mode.label, style = MoneyNoteText.Body) }, onClick = {
                                showMenu = false
                                onRange(query.select(mode))
                            })
                        }
                    }
                }
            }
        }
        if (pickMonth) LedgerMonthPicker(YearMonth.from(query.anchor), headerHeight, onSelect = {
            onRange(query.copy(anchor = it.atDay(1)))
            pickMonth = false
        }) { pickMonth = false }
    }
    val date = pickStart
    if (date != null) {
        val custom = query.range
        TradeDateDialog(
            if (date) custom.first else custom.last, onDismiss = { pickStart = null },
            minimum = custom.first.takeUnless { date }, maximum = custom.last.takeIf { date }
        ) { selected ->
            query.withCustomDate(date, selected)?.let(onRange)
            pickStart = null
        }
    }
}

@Composable
private fun StatisticsArrow(label: String, glyph: Glyph, onClick: () -> Unit) {
    IconButton(onClick, Modifier.size(40.dp).semantics { contentDescription = label }) {
        LineIcon(glyph, MaterialTheme.colorScheme.onSurface, 22)
    }
}

@Composable
private fun StatisticsDateButton(date: LocalDate, label: String, modifier: Modifier, onClick: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    Row(modifier.heightIn(min = 44.dp).clickable(role = Role.Button, onClickLabel = label, onClick = onClick)
        .padding(horizontal = 3.dp), horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically) {
        Text(date.format(statisticsDateFormat), Modifier.weight(1f, fill = false),
            style = MoneyNoteText.Supporting, textAlign = TextAlign.Center)
        Spacer(Modifier.width(2.dp))
        LineIcon(Glyph.Calendar, colors.onSurface, 17)
    }
}

private val statisticsTabStyle = MoneyNoteText.Button.copy(
    fontSize = 17.sp, lineHeight = 21.sp, fontWeight = FontWeight.Bold
)

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun StatisticsTabLabel(label: String, amount: BigInteger, tint: Color) {
    FlowRow(
        Modifier.fillMaxWidth().padding(horizontal = 6.dp, vertical = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterHorizontally)
    ) {
        Text(label, style = statisticsTabStyle, color = tint, textAlign = TextAlign.Center)
        if (amount.signum() != 0) {
            Text(assetWon(amount), style = statisticsTabStyle, color = tint, textAlign = TextAlign.Center)
        }
    }
}
private val statisticsRowStyle = MoneyNoteText.Body.copy(fontSize = 15.sp, fontWeight = FontWeight.Medium)

@Composable
private fun statisticsRowAmountColor(): Color =
    if (MaterialTheme.colorScheme.surface.luminance() < 0.5f) Color(0xFFBDBDBD) else Color(0xFF626262)

@Composable
private fun StatisticsGroupRow(
    group: StatisticsGroup, total: BigInteger, color: Color, chartSafe: Boolean, onClick: () -> Unit
) {
    val colors = MaterialTheme.colorScheme
    val percent = if (chartSafe) statisticsPercent(group.amount, total, 0)?.toPlainString()?.plus("%") else null
    Row(Modifier.fillMaxWidth().heightIn(min = 46.dp).clickable(role = Role.Button, onClick = onClick)
        .padding(horizontal = EntryGutter, vertical = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.width(42.dp).heightIn(min = 27.dp).background(color, MaterialTheme.shapes.extraSmall),
            contentAlignment = Alignment.Center) {
            Text(percent ?: "—", color = Color.White,
                style = MoneyNoteText.Supporting.copy(fontWeight = FontWeight.SemiBold))
        }
        Text("${group.icon} ${group.name}".trim(), Modifier.weight(1f), style = statisticsRowStyle)
        Text(assetWon(group.amount), Modifier.weight(1f), textAlign = TextAlign.End,
            style = statisticsRowStyle, color = statisticsRowAmountColor())
    }
    HorizontalDivider(color = colors.outlineVariant)
}

@Composable
private fun ColumnScope.StatisticsDetailBody(
    query: StatisticsRange, kind: TradeKind, detail: StatisticsDetail, color: Color,
    model: LedgerModel, onChild: (String) -> Unit
) {
    val colors = MaterialTheme.colorScheme
    val totalTitle = when (query.period) {
        StatisticsPeriod.WEEK -> "주간 총액"
        StatisticsPeriod.MONTH -> "월총액"
        StatisticsPeriod.YEAR -> if (kind == TradeKind.INCOME) "연수입" else "연지출"
        StatisticsPeriod.CUSTOM -> "합계"
    }
    val flow = model.snapshot
    val memos = remember(detail.trades, flow.memos) {
        val transactionDays = detail.trades.mapTo(hashSetOf()) { it.day }
        flow.memos.filter { it.day in transactionDays }
    }
    BoxWithConstraints(Modifier.weight(1f).fillMaxWidth()) {
        val graphHeight = (maxHeight * 0.32f).coerceAtMost(156.dp)
        val childHeight = (maxHeight * 0.21f).coerceAtMost(140.dp)
        Column(Modifier.fillMaxSize()) {
            Column(Modifier.fillMaxWidth().padding(horizontal = EntryGutter, vertical = 6.dp)) {
                Text(totalTitle, style = MoneyNoteText.Supporting, color = colors.onSurfaceVariant)
                Text(assetWon(detail.amount), style = MaterialTheme.typography.headlineSmall)
            }
            if (detail.children.isNotEmpty()) StatisticsChildren(detail, childHeight, onChild)
            if (query.period == StatisticsPeriod.CUSTOM && query.range != detail.chartRange) {
                Text("그래프 조회 범위  ${detail.chartRange.statisticsLabel()}",
                    Modifier.fillMaxWidth().padding(horizontal = EntryGutter, vertical = 4.dp),
                    color = colors.onSurfaceVariant, style = MoneyNoteText.Supporting)
            }
            key(query, detail.activeChild) { LedgerAmountLineChart(detail.points, color, graphHeight) }
            Box(Modifier.weight(1f).fillMaxWidth().background(colors.background)) {
                if (detail.trades.isEmpty()) EmptyState(Modifier.align(Alignment.Center).fillMaxWidth(), Glyph.EmptyBook)
                else DailyTrades(detail.trades, memos, flow, Modifier.fillMaxSize(),
                    onMemo = { memo -> model.openMemo(LocalDate.ofEpochDay(memo.day), memo) },
                    onOpen = { model.open(it.id) })
            }
        }
    }
}

@Composable
private fun StatisticsChildren(detail: StatisticsDetail, maxHeight: Dp, onChild: (String) -> Unit) {
    val colors = MaterialTheme.colorScheme
    val duplicateOther = detail.children.any { it.group.key != STATS_UNASSIGNED_CHILD && it.group.name == "기타" }
    fun name(group: StatisticsGroup) = if (duplicateOther && group.key == STATS_UNASSIGNED_CHILD)
        "기타 (미지정)" else group.name
    fun percent(group: StatisticsGroup) =
        statisticsPercent(group.amount, detail.parentAmount, 0)?.toPlainString()?.plus("%") ?: "—"

    if (maxHeight < 84.dp && detail.children.size > 1) {
        var menu by remember { mutableStateOf(false) }
        val selected = detail.children.firstOrNull { it.group.key == detail.activeChild }?.group
        if (selected != null) Box(Modifier.fillMaxWidth()) {
            StatisticsChildRow(selected, name(selected), percent(selected), selected = true, enabled = true) { menu = true }
            DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                detail.children.forEach { child ->
                    DropdownMenuItem(
                        text = { Text("${name(child.group)}  ${percent(child.group)}  ${assetWon(child.group.amount)}",
                            style = MoneyNoteText.Body) },
                        enabled = child.available,
                        onClick = { menu = false; onChild(child.group.key) }
                    )
                }
            }
        }
        return
    }
    val rowsThatFit = (maxHeight / 44.dp).toInt().coerceAtLeast(1)
    val pageSize = if (rowsThatFit >= detail.children.size) detail.children.size
        else ((maxHeight - 36.dp) / 44.dp).toInt().coerceAtLeast(1)
    val pages = detail.children.chunked(pageSize)
    var page by rememberSaveable { mutableIntStateOf(0) }
    LaunchedEffect(detail.activeChild, pageSize) {
        val selectedIndex = detail.children.indexOfFirst { it.group.key == detail.activeChild }
        if (selectedIndex >= 0) page = selectedIndex / pageSize
    }
    val visiblePage = page.coerceIn(pages.indices)
    Column(Modifier.fillMaxWidth().selectableGroup()) {
        pages[visiblePage].forEach { child ->
            val group = child.group
            StatisticsChildRow(group, name(group), percent(group), group.key == detail.activeChild, child.available) {
                onChild(group.key)
            }
        }
        if (pages.size > 1) {
            Row(Modifier.fillMaxWidth().heightIn(min = 36.dp), horizontalArrangement = Arrangement.End,
                verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = { page = visiblePage - 1 }, enabled = visiblePage > 0,
                    modifier = Modifier.size(36.dp).semantics { contentDescription = "이전 소분류" }) {
                    LineIcon(Glyph.Left, colors.onSurfaceVariant, 18)
                }
                Text("${visiblePage + 1} / ${pages.size}", color = colors.onSurfaceVariant,
                    style = MoneyNoteText.Supporting)
                IconButton(onClick = { page = visiblePage + 1 }, enabled = visiblePage < pages.lastIndex,
                    modifier = Modifier.size(36.dp).semantics { contentDescription = "다음 소분류" }) {
                    LineIcon(Glyph.Right, colors.onSurfaceVariant, 18)
                }
            }
        }
    }
}

@Composable
private fun StatisticsChildRow(
    group: StatisticsGroup, name: String, percent: String, selected: Boolean, enabled: Boolean, onClick: () -> Unit
) {
    val colors = MaterialTheme.colorScheme
    Row(Modifier.fillMaxWidth().heightIn(min = 40.dp)
        .background(if (selected) assetCurrentPeriodColor() else colors.surface)
        .selectable(selected, enabled = enabled, role = Role.RadioButton, onClick = onClick)
        .padding(horizontal = EntryGutter, vertical = 3.dp),
        horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
        Text("${group.icon} $name".trim(), Modifier.weight(1.2f), style = statisticsRowStyle,
            color = if (enabled) colors.onSurface else colors.onSurfaceVariant)
        Text(percent, Modifier.weight(0.48f), textAlign = TextAlign.End,
            style = MoneyNoteText.Supporting, color = colors.onSurfaceVariant)
        Text(assetWon(group.amount), Modifier.weight(1f), textAlign = TextAlign.End,
            style = statisticsRowStyle, color = statisticsRowAmountColor())
    }
    HorizontalDivider(color = colors.outlineVariant)
}
