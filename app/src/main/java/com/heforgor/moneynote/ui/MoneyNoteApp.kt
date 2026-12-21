package com.heforgor.moneynote.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.Crossfade
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.ui.draw.clip
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.safeDrawing
import com.heforgor.moneynote.ledger.*
import com.heforgor.moneynote.ui.theme.MoneyNoteDesign
import com.heforgor.moneynote.ui.theme.MoneyNoteText
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.disabled
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import java.time.LocalDate
import java.time.YearMonth
import java.time.format.DateTimeFormatter
import java.util.Locale

private val PanelShape = RoundedCornerShape(12.dp)
private val QuickEntryShape = RoundedCornerShape(14.dp)

private enum class Section(val label: String, val icon: Glyph) {
    Ledger("가계부", Glyph.Book),
    Statistics("통계", Glyph.StatisticsBars),
    Assets("자산", Glyph.Coins),
    More("더보기", Glyph.More)
}

private enum class LedgerTool { Inbox, MessageSettings, MoreMessageSettings, FinancialApps, Favorites, Search, Filter, Pc }

private enum class LedgerTab(val label: String) {
    Daily("일일"), Calendar("달력"), Yearly("월별"), Settlement("결산"), Memo("메모")
}

@Composable
internal fun MoneyNoteApp(versionName: String, ledger: LedgerModel? = null) {
    var tool by rememberSaveable { mutableStateOf<LedgerTool?>(null) }
    var monthKey by rememberSaveable { mutableStateOf(YearMonth.now().toString()) }
    var ledgerTab by rememberSaveable { mutableStateOf(LedgerTab.Daily) }
    var selectedYear by rememberSaveable { mutableStateOf(YearMonth.now().year) }
    var budgetOpen by rememberSaveable { mutableStateOf(false) }
    var section by rememberSaveable { mutableStateOf(Section.Ledger) }
    var selectedDayKey by rememberSaveable { mutableStateOf<String?>(null) }
    var detailOpen by rememberSaveable { mutableStateOf(false) }
    var showMemos by rememberSaveable { mutableStateOf(false) }
    val selectedDay = selectedDayKey?.let(LocalDate::parse)
    val mainState = rememberSaveableStateHolder()
    val editing = ledger?.draft != null || ledger?.memoDraft != null || budgetOpen

    fun moveToDay(day: LocalDate) {
        selectedDayKey = day.toString()
        monthKey = YearMonth.from(day).toString()
    }

    val onSaved: (LocalDate) -> Unit = { day ->
        if (section == Section.Ledger && tool == null) {
            if (detailOpen) moveToDay(day) else monthKey = YearMonth.from(day).toString()
        }
    }
    Box(Modifier.fillMaxSize()) {
        Crossfade(editing, animationSpec = tween(160), label = "가계부 작성 화면") { writing ->
            if (writing && ledger != null) {
                Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)
                    .windowInsetsPadding(WindowInsets.safeDrawing)) {
                    ledger.draft?.let { draft -> key(draft.id) { TradeEditor(ledger, draft, onSaved) } }
                    ledger.memoDraft?.let { memo -> key(memo.id) { DayMemoEditor(ledger, memo) } }
                    if (budgetOpen) BudgetScreen(ledger, navigation = {
                        LedgerBottomNavigation(section) { section = it; budgetOpen = false }
                    }) { budgetOpen = false }
                }
            } else {
                mainState.SaveableStateProvider("main-sections") {
                MainSections(
                    versionName, ledger, YearMonth.parse(monthKey), ledgerTab, selectedYear, selectedDay,
                    section = section, onSection = { section = it; tool = null },
                    tool = tool, onTool = { tool = it },
                    onMonth = { monthKey = it.toString() },
                    onTab = { ledgerTab = it },
                    onYear = { selectedYear = it },
                    onDay = { moveToDay(it); showMemos = false; detailOpen = true },
                    onWeek = { monthKey = it.toString(); ledgerTab = LedgerTab.Daily },
                    onBudget = { budgetOpen = true }
                )
                }
            }
        }
        if (ledger != null && selectedDay != null) {
            val showDetail = detailOpen && tool == null && !editing && !ledger.quickOpen
            AnimatedVisibility(visible = showDetail, enter = EnterTransition.None, exit = ExitTransition.None) {
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.BottomCenter) {
                    Box(
                        Modifier.matchParentSize()
                            .animateEnterExit(enter = fadeIn(tween(180)), exit = fadeOut(tween(160)))
                            .background(MaterialTheme.colorScheme.scrim.copy(alpha = MoneyNoteDesign.DETAIL_SCRIM_ALPHA))
                            .pointerInput(Unit) { awaitPointerEventScope { while (true) awaitPointerEvent() } }
                    )
                    Box(
                        Modifier.windowInsetsPadding(WindowInsets.safeDrawing).fillMaxWidth()
                            .fillMaxHeight(0.91f).padding(horizontal = 6.dp, vertical = 6.dp)
                            .animateEnterExit(
                                enter = slideInVertically(tween(MoneyNoteDesign.PANEL_ENTER_MILLIS)) { it / 2 },
                                exit = slideOutVertically(tween(MoneyNoteDesign.PANEL_EXIT_MILLIS)) { it / 2 }
                            )
                    ) {
                        CalendarDayPanel(
                            selectedDay, ledger, showDetail, showMemos, { showMemos = !showMemos },
                            onDay = ::moveToDay, onClose = { detailOpen = false },
                            onAddMemo = { day -> showMemos = true; ledger.openMemo(day) }
                        )
                    }
                }
            }
        }
        if (ledger != null) {
            val showQuick = ledger.quickOpen && !editing
            AnimatedVisibility(
                visible = showQuick,
                enter = EnterTransition.None,
                exit = ExitTransition.None
            ) {
                Box(Modifier.fillMaxSize()) {
                    Box(
                        Modifier.matchParentSize()
                            .animateEnterExit(enter = fadeIn(tween(MoneyNoteDesign.PANEL_ENTER_MILLIS)),
                                exit = fadeOut(tween(MoneyNoteDesign.PANEL_EXIT_MILLIS)))
                            .background(MaterialTheme.colorScheme.scrim.copy(alpha = MoneyNoteDesign.SLIDE_PANEL_SCRIM_ALPHA))
                            .pointerInput(Unit) { awaitPointerEventScope { while (true) awaitPointerEvent() } }
                    )
                    Box(
                        Modifier.fillMaxSize().animateEnterExit(
                            enter = slideInVertically(tween(MoneyNoteDesign.PANEL_ENTER_MILLIS)) { it },
                            exit = slideOutVertically(tween(MoneyNoteDesign.PANEL_EXIT_MILLIS)) { it }
                        )
                    ) {
                        QuickEntryScreen(ledger, showQuick, onSaved)
                    }
                }
            }
        }
    }
}

@Composable
private fun MainSections(
    versionName: String, ledger: LedgerModel?, selectedMonth: YearMonth, tab: LedgerTab,
    year: Int, selectedDay: LocalDate?, onMonth: (YearMonth) -> Unit, onTab: (LedgerTab) -> Unit,
    onYear: (Int) -> Unit, onDay: (LocalDate) -> Unit, onWeek: (YearMonth) -> Unit, onBudget: () -> Unit,
    section: Section, onSection: (Section) -> Unit,
    tool: LedgerTool?, onTool: (LedgerTool?) -> Unit
) {
    var settingsOpen by rememberSaveable { mutableStateOf(false) }
    var categoriesOpen by rememberSaveable { mutableStateOf(false) }
    if (categoriesOpen && ledger != null) {
        Box(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing)) {
            CategorySettings(ledger) { categoriesOpen = false }
        }
        return
    }
    var backupOpen by rememberSaveable { mutableStateOf(false) }
    if (backupOpen && ledger != null) {
        Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)
            .windowInsetsPadding(WindowInsets.safeDrawing)) {
            LedgerBackupScreen(ledger) { backupOpen = false }
        }
        return
    }

    val colors = MaterialTheme.colorScheme
    Scaffold(
        containerColor = colors.background,
        contentColor = colors.onSurface,
        bottomBar = {
            if (tool == null || tool == LedgerTool.Search || tool == LedgerTool.Favorites) LedgerBottomNavigation(section, onSection)
        }
    ) { padding ->
        Box(Modifier.fillMaxSize().padding(padding).consumeWindowInsets(padding)) {
            if (tool != null && ledger != null) {
                when (tool) {
                    LedgerTool.Inbox -> MessageInbox(ledger, { onTool(LedgerTool.MessageSettings) },
                        { onTool(null) }, onApps = { onTool(LedgerTool.FinancialApps) })
                    LedgerTool.MessageSettings -> MessageSettingsScreen(ledger, { onTool(LedgerTool.Inbox) })
                    LedgerTool.MoreMessageSettings -> MessageSettingsScreen(ledger, { onTool(null) })
                    LedgerTool.FinancialApps -> MessageSettingsScreen(ledger, { onTool(LedgerTool.Inbox) }, startAtApps = true)
                    LedgerTool.Favorites -> FavoriteTradesScreen(ledger) { onTool(null) }
                    LedgerTool.Search -> LedgerSearchScreen(ledger) { onTool(null) }
                    LedgerTool.Filter -> LedgerFilterScreen(ledger, selectedMonth) { onTool(null) }
                    LedgerTool.Pc -> PcLedgerScreen(ledger.pcLedger) { onTool(null) }
                }
            } else when (section) {
                Section.Ledger -> LedgerScreen(
                    selectedMonth, ledger, tab, year, selectedDay, onMonth, onTab, onYear, onDay, onWeek, onBudget, onTool
                )
                Section.Statistics -> if (ledger != null) LedgerStatisticsScreen(ledger)
                    else EmptyState(Modifier.fillMaxWidth(), Glyph.Chart)
                Section.Assets -> if (ledger != null) AssetWorkspace(ledger)
                    else EmptyState(Modifier.fillMaxWidth(), Glyph.Coins)
                Section.More -> if (settingsOpen && ledger != null) MoreSettings(ledger) { settingsOpen = false }
                else MoreScreen(
                    versionName, if (ledger?.ready == true) ({ backupOpen = true }) else null,
                    if (ledger?.ready == true) ({ categoriesOpen = true }) else null,
                    if (ledger?.ready == true) ({ settingsOpen = true }) else null,
                    if (ledger?.ready == true) ({ onTool(LedgerTool.MoreMessageSettings) }) else null,
                    if (ledger?.ready == true) ({ onTool(LedgerTool.Pc) }) else null
                )
            }
        }
    }
}

@Composable
private fun LedgerBottomNavigation(section: Section, onSelect: (Section) -> Unit) {
    val colors = MaterialTheme.colorScheme
    Column(Modifier.background(colors.surface).windowInsetsPadding(WindowInsets.navigationBars)) {
        Row(Modifier.fillMaxWidth().selectableGroup()) {
            Section.entries.forEach { item ->
                val selected = section == item
                val color = if (selected) colors.primary else colors.onSurfaceVariant
                Column(
                    modifier = Modifier.weight(1f)
                        .selectable(selected, role = Role.Tab, onClick = { onSelect(item) })
                        .heightIn(min = 54.dp)
                        .padding(horizontal = 4.dp, vertical = 6.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(3.dp, Alignment.CenterVertically)
                ) {
                    LineIcon(item.icon, color, 23)
                    Text(item.label, color = color, style = MaterialTheme.typography.labelMedium)
                }
            }
        }
    }
}

@Composable
private fun CategorySettings(model: LedgerModel, onBack: () -> Unit) {
    var kind by rememberSaveable { mutableStateOf<TradeKind?>(null) }
    val current = kind
    androidx.activity.compose.BackHandler { if (current == null) onBack() else kind = null }
    if (current != null) {
        CategoryManager(model, current) { kind = null }
    } else {
        Column {
            EditorBar("분류 설정", onBack, MoneyNoteText.ScreenTitle)
            for (item in listOf(TradeKind.INCOME, TradeKind.EXPENSE)) {
                Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).clickable { kind = item }
                    .padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text("${item.label}분류", Modifier.weight(1f), style = MoneyNoteText.Body)
                    LineIcon(Glyph.Right, MaterialTheme.colorScheme.onSurfaceVariant)
                }
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            }
        }
    }
}

@Composable
private fun LedgerScreen(
    month: YearMonth, model: LedgerModel?, tab: LedgerTab, year: Int, selectedDay: LocalDate?,
    onMonth: (YearMonth) -> Unit, onTab: (LedgerTab) -> Unit, onYear: (Int) -> Unit,
    onDay: (LocalDate) -> Unit, onWeek: (YearMonth) -> Unit, onBudget: () -> Unit,
    onTool: (LedgerTool) -> Unit
) {
    val colors = MaterialTheme.colorScheme
    var pickMonth by rememberSaveable { mutableStateOf(false) }
    var monthHeaderHeight by remember { androidx.compose.runtime.mutableIntStateOf(0) }
    val snapshot = model?.snapshot ?: LedgerSnapshot()
    val range = remember(month) { monthRange(month) }
    val entries = remember(snapshot.trades, range) { snapshot.trades.filter { it.day in range } }
    val monthMemos = remember(snapshot.memos, range) { snapshot.memos.filter { it.day in range } }
    val yearly = tab == LedgerTab.Yearly
    val summary = remember(snapshot.trades, entries, yearly, year) {
        if (yearly) {
            val yearBounds = yearRange(year)
            totals(snapshot.trades.filter { it.day in yearBounds })
        } else totals(entries)
    }
    Column(Modifier.fillMaxSize()) {
        Box(Modifier.fillMaxWidth()) {
            Row(Modifier.fillMaxWidth().background(colors.surface).heightIn(min = 44.dp)
                .onSizeChanged { monthHeaderHeight = it.height },
                verticalAlignment = Alignment.CenterVertically) {
                val label = if (yearly) "${year}년" else month.format(DateTimeFormatter.ofPattern("yyyy년 M월", Locale.KOREAN))
                val navWord = if (yearly) "연도" else "달"
                val compactDate = MoneyNoteText.Amount
                IconButton(onClick = { if (yearly) onYear(year - 1) else onMonth(month.minusMonths(1)) },
                    modifier = Modifier.size(34.dp).semantics { contentDescription = "이전 $navWord" }) {
                    LineIcon(Glyph.Left, colors.onSurface, 22)
                }
                Text(label, Modifier.weight(1.2f).then(if (yearly) Modifier else Modifier.clickable(
                    role = Role.Button, onClickLabel = "연월 선택"
                ) { pickMonth = true }), style = compactDate, textAlign = TextAlign.Center)
                IconButton(onClick = { if (yearly) onYear(year + 1) else onMonth(month.plusMonths(1)) },
                    modifier = Modifier.size(34.dp).semantics { contentDescription = "다음 $navWord" }) {
                    LineIcon(Glyph.Right, colors.onSurface, 22)
                }
                Row(Modifier.weight(1.55f), horizontalArrangement = Arrangement.SpaceEvenly) {
                    for ((glyph, name, destination) in listOf(
                        Triple(Glyph.Message, "문자함", LedgerTool.Inbox), Triple(Glyph.Star, "자주 사용하는 내역", LedgerTool.Favorites),
                        Triple(Glyph.Search, "검색", LedgerTool.Search), Triple(Glyph.Filter, "필터", LedgerTool.Filter)
                    )) {
                        IconButton(onClick = { pickMonth = false; onTool(destination) },
                            enabled = model?.ready == true && !model.busy, modifier = Modifier.weight(1f)
                                .semantics { contentDescription = name }) { LineIcon(glyph, colors.onSurface, 24) }
                    }
                }
            }
            if (pickMonth && !yearly) LedgerMonthPicker(month, monthHeaderHeight, onSelect = {
                onMonth(it)
                pickMonth = false
            }) { pickMonth = false }
        }
        LedgerUnderlineTabs(LedgerTab.entries.map { it.label }, tab.ordinal, onSelect = {
            pickMonth = false
            onTab(LedgerTab.entries[it])
        })
        if (tab != LedgerTab.Memo) {
            AmountSummary("수입", "지출",
        com.heforgor.moneynote.ui.theme.MoneyNotePalette.Sky, com.heforgor.moneynote.ui.theme.MoneyNotePalette.Red,
                listOf(formatMoney(summary.income), formatMoney(summary.expense), formatMoney(summary.net)),
                flat = true)
        }
        if (model != null) LedgerError(model)
        when (tab) {
            LedgerTab.Calendar -> LedgerCalendar(month, snapshot, selectedDay, Modifier.weight(1f), onMonth) {
                if (model?.ready == true && !model.busy) onDay(it)
            }
            LedgerTab.Yearly -> YearlyLedger(year, snapshot.trades, Modifier.weight(1f), onWeek)
            LedgerTab.Settlement -> LedgerSettlement(month, model, Modifier.weight(1f), onBudget)
            LedgerTab.Memo -> LedgerMemoTab(month, model, Modifier.weight(1f))
            LedgerTab.Daily -> LedgerPeriodTransition(month, Modifier.weight(1f).fillMaxWidth()) { shown ->
                val shownRange = remember(shown) { monthRange(shown) }
                val shownTrades = remember(snapshot.trades, shownRange) { snapshot.trades.filter { it.day in shownRange } }
                val shownMemos = if (shown == month) monthMemos else snapshot.memos.filter { it.day in shownRange }
                if ((shownTrades.isNotEmpty() || shownMemos.isNotEmpty()) && model != null) {
                    DailyTrades(shownTrades, shownMemos, snapshot, Modifier.fillMaxSize(),
                        onMemo = { model.openMemo(LocalDate.ofEpochDay(it.day), it) }) { model.open(it.id) }
                } else {
                    Column(Modifier.fillMaxSize(), horizontalAlignment = Alignment.CenterHorizontally) {
                        Spacer(Modifier.weight(1f))
                        when {
                            model != null && !model.ready && model.busy ->
                                androidx.compose.material3.CircularProgressIndicator()
                            model != null && !model.ready ->
                                androidx.compose.material3.TextButton(onClick = model::connect) { Text("다시 시도") }
                            else -> EmptyState(Modifier.fillMaxWidth(), icon = Glyph.EmptyBook)
                        }
                        Spacer(Modifier.weight(2f))
                    }
                }
            }
        }
        if (tab != LedgerTab.Memo) LedgerQuickActions(model)
    }

}

@Composable
internal fun LedgerQuickActions(model: LedgerModel?) {
    val colors = MaterialTheme.colorScheme
    Row(
        Modifier.fillMaxWidth().background(colors.surface)
            .padding(horizontal = 12.dp, vertical = 6.dp).height(IntrinsicSize.Min),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            Modifier.weight(1f).heightIn(min = 46.dp).fillMaxHeight()
                .clip(QuickEntryShape).background(colors.surfaceVariant)
                .clickable(enabled = model?.ready == true && !model.busy, role = Role.Button) {
                    model?.openQuick()
                }.padding(horizontal = 12.dp),
            contentAlignment = Alignment.CenterStart
        ) {
            Row(
                Modifier.padding(vertical = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                LineIcon(Glyph.Camera, colors.onSurfaceVariant, 20)
                Text("간편 입력", color = colors.onSurfaceVariant,
                    style = MaterialTheme.typography.bodyMedium)
            }
        }
        Box(
            Modifier.width(46.dp).fillMaxHeight().background(colors.primary, QuickEntryShape)
                .clickable(enabled = model?.ready == true && !model.busy, role = Role.Button) {
                    model?.open()
                }.semantics { contentDescription = "거래 추가" },
            contentAlignment = Alignment.Center
        ) {
            LineIcon(Glyph.Add, Color.White)
        }
    }
}





@Composable
private fun MoreScreen(
    versionName: String, onBackup: (() -> Unit)?, onCategories: (() -> Unit)?, onSettings: (() -> Unit)?,
    onMessages: (() -> Unit)?, onPc: (() -> Unit)?
) {
    val colors = MaterialTheme.colorScheme
    val shortcuts = listOf(
        "설정관리" to Glyph.Settings,
        "문자설정" to Glyph.Message,
        "백업/복원" to Glyph.Restore,
        "도움말" to Glyph.Help,
        "분류 설정" to Glyph.Filter
    )
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
        SettingsHeader {
            Text("버전 $versionName", Modifier.padding(end = 16.dp), color = colors.onSurfaceVariant,
                style = MaterialTheme.typography.bodyMedium)
        }
        Column(
            Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            MoreDestination("로그인 및 동기화", "Google Drive 연동", Glyph.Account, roseIcon = true)
            MoreDestination("PC 가계부", "컴퓨터에서 가계부 이용하기", Glyph.Desktop, roseIcon = false, onClick = onPc)
            Text(
                "가계부 관리", Modifier.padding(start = 2.dp, top = 4.dp),
                color = colors.onSurfaceVariant, style = MaterialTheme.typography.labelLarge
            )
            shortcuts.chunked(2).forEach { row ->
                Row(
                    Modifier.fillMaxWidth().height(IntrinsicSize.Min),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    row.forEach { (label, icon) ->
                        SettingsShortcut(label, icon, Modifier.weight(1f).fillMaxHeight(),
                            onClick = when (label) {
                                "백업/복원" -> onBackup
                                "분류 설정" -> onCategories
                                "설정관리" -> onSettings
                                "문자설정" -> onMessages
                                else -> null
                            })
                    }
                }
            }
        }
    }
}

@Composable
private fun MoreDestination(title: String, description: String, icon: Glyph, roseIcon: Boolean, onClick: (() -> Unit)? = null) {
    val colors = MaterialTheme.colorScheme
    Row(
        Modifier.fillMaxWidth().background(colors.surface, PanelShape)
            .then(if (onClick != null) Modifier.clickable(role = Role.Button, onClick = onClick) else Modifier.semantics { disabled() })
            .padding(horizontal = 14.dp, vertical = 12.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            Modifier.size(40.dp).background(
                if (roseIcon) colors.primaryContainer else colors.surfaceVariant,
                if (roseIcon) CircleShape else PanelShape
            ),
            contentAlignment = Alignment.Center
        ) {
            LineIcon(icon, if (roseIcon) colors.primary else colors.onSurfaceVariant)
        }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(title, style = MaterialTheme.typography.bodyMedium)
            Text(description, color = colors.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
        }
        LineIcon(Glyph.Right, colors.onSurfaceVariant, 16)
    }
}



@Composable
private fun SettingsHeader(actions: @Composable () -> Unit) {
    Row(
        Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surface)
            .heightIn(min = 46.dp).padding(start = 16.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text("설정", Modifier.weight(1f), style = MaterialTheme.typography.titleLarge,
            fontWeight = FontWeight.Medium)
        actions()
    }
}

@Composable
internal fun LedgerUnderlineTabs(
    labels: List<String>, selectedIndex: Int, onSelect: (Int) -> Unit,
    tabContent: (@Composable (Int, String, Color) -> Unit)? = null
) {
    val colors = MaterialTheme.colorScheme
    Row(Modifier.fillMaxWidth().background(colors.surface).selectableGroup()) {
        labels.forEachIndexed { index, label ->
            val selected = index == selectedIndex
            Box(
                Modifier.weight(1f).heightIn(min = 44.dp).selectable(selected, role = Role.Tab) {
                    onSelect(index)
                }, contentAlignment = Alignment.Center
            ) {
                val tint = if (selected) colors.onSurface else colors.onSurfaceVariant
                if (tabContent == null) {
                    Text(label, color = tint, style = MoneyNoteText.Button, textAlign = TextAlign.Center)
                } else tabContent(index, label, tint)
                if (selected) Box(Modifier.align(Alignment.BottomCenter).fillMaxWidth().height(3.dp).background(colors.primary))
            }
        }
    }
}

@Composable
internal fun AmountSummary(
    first: String, second: String, firstColor: Color, secondColor: Color,
    amounts: List<String> = listOf("0", "0", "0"), flat: Boolean = false, third: String = "합계"
) {
    val colors = MaterialTheme.colorScheme
    val typography = MaterialTheme.typography
    val layout = if (flat) {
        Modifier.background(colors.surface).heightIn(min = 48.dp)
    } else {
        Modifier.padding(horizontal = 12.dp, vertical = 5.dp)
            .background(colors.surface, PanelShape).heightIn(min = 56.dp).padding(vertical = 5.dp)
    }
    Column(Modifier.fillMaxWidth()) {
        if (flat) HorizontalDivider(color = colors.outlineVariant)
        Row(Modifier.fillMaxWidth().then(layout), verticalAlignment = Alignment.CenterVertically) {
            listOf(first to firstColor, second to secondColor, third to colors.onSurface)
                .forEachIndexed { index, (label, color) ->
                    Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
                        Text(
                            label, color = if (flat) colors.onSurface else colors.onSurfaceVariant,
                            style = if (flat) typography.bodyMedium else typography.labelMedium,
                            textAlign = TextAlign.Center
                        )
                        Text(
                            amounts[index], color = color,
                            style = if (flat) MoneyNoteText.Amount else typography.bodyLarge,
                            textAlign = TextAlign.Center
                        )
                    }
                }
        }
        if (flat) HorizontalDivider(color = colors.outlineVariant)
    }
}

@Composable
internal fun EmptyState(modifier: Modifier, icon: Glyph? = null) {
    val color = MaterialTheme.colorScheme.onSurfaceVariant
    Column(
        modifier,
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(10.dp, Alignment.CenterVertically)
    ) {
        if (icon != null) {
            Box(
                Modifier.size(52.dp).background(MaterialTheme.colorScheme.primaryContainer, CircleShape),
                contentAlignment = Alignment.Center
            ) {
                LineIcon(icon, color, 26)
            }
        }
        Text("데이터가 없습니다.", color = color, style = MaterialTheme.typography.bodyMedium)
    }
}



@Composable
private fun SettingsShortcut(label: String, icon: Glyph, modifier: Modifier, onClick: (() -> Unit)? = null) {
    val colors = MaterialTheme.colorScheme
    Column(
        modifier.heightIn(min = 72.dp).background(colors.surface, PanelShape)
            .then(if (onClick == null) Modifier.semantics {
                contentDescription = "$label, 준비 중"
                disabled()
            } else Modifier.clip(PanelShape).clickable(role = Role.Button, onClick = onClick))
            .padding(horizontal = 8.dp, vertical = 12.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(7.dp, Alignment.CenterVertically)
    ) {
        LineIcon(icon, colors.onSurfaceVariant, 24)
        Text(label, style = MaterialTheme.typography.bodyMedium, textAlign = TextAlign.Center)
    }
}





internal enum class Glyph(val pathData: String, val filled: Boolean = false) {
    Backspace("M8 5H19Q21 5 21 7V17Q21 19 19 19H8L2 12Z M11 9L17 15 M17 9L11 15"),
    Calculator("M7 3H17Q20 3 20 6V18Q20 21 17 21H7Q4 21 4 18V6Q4 3 7 3Z M7 7H17 M8 11H9 M12 11H13 M16 11H17 M8 15H9 M12 15H13 M16 15H17 M8 18H9 M12 18H13 M16 18H17"),
    Close("M6 6L18 18 M18 6L6 18"),
    MemoList("M5 3H19V21H5Z M8 6H10V8H8Z M12 7H16 M8 10.5H10V12.5H8Z M12 11.5H16 M8 15H10V17H8Z M12 16H16"),
    MemoAdd("M18 11V3H4V20H11 M7 6H9V8H7Z M11 7H15 M7 10H9V12H7Z M11 11H15 M7 14H9V16H7Z M11 15H13 M17.5 14V22 M13.5 18H21.5"),
    MemoPalette("M12 3C6 3 2.5 7 3 12C3.5 17 7.5 21 12 21C14 21 14 19 13 18C12 16.5 13 15 15 15H17C20 15 21 13 21 10C21 6 17 3 12 3Z M7 10H7.2 M9.5 6.8H9.7 M14 6.8H14.2 M17 9.5H17.2"),
    MemoPin("M8 3H16V6H14.5V11L18 15V17H6V15L9.5 11V6H8Z M12 17V22"),
    Edit("M4 16L16 4Q17 3 18 4L20 6Q21 7 20 8L8 20L3 21Z M14 6L18 10"),
    Copy("M8 8H20V20H8Z M16 8V4H4V16H8"),
    Delete("M4 6H20 M9 6V4H15V6 M6 6L7 20H17L18 6 M10 10V16 M14 10V16"),
    Mic("M9 5Q9 2 12 2Q15 2 15 5V11Q15 14 12 14Q9 14 9 11Z M6 10V11Q6 17 12 17Q18 17 18 11V10 M12 17V22 M9 22H15"),
    Drag("M4 6H20 M4 12H20 M4 18H20"),
    StatisticsBars(
        "M4 10H7Q8 10 8 11V19Q8 20 7 20H4Q3 20 3 19V11Q3 10 4 10Z " +
            "M10.5 4H13.5Q14.5 4 14.5 5V19Q14.5 20 13.5 20H10.5Q9.5 20 9.5 19V5Q9.5 4 10.5 4Z " +
            "M17 8H20Q21 8 21 9V19Q21 20 20 20H17Q16 20 16 19V9Q16 8 17 8Z",
        filled = true
    ),
    Budget("M4 5H20V19H4Z M4 9H20 M7 13H10 M7 16H12 M15 13H17 M15 16H17"),
    Spreadsheet("M5 3H15L19 7V21H5Z M15 3V7H19 M8 10H16 M8 14H16 M8 18H16 M12 10V18"),
    Book("M6 3H17Q20 3 20 6V18Q20 21 17 21H6Q3 21 3 18V6Q3 3 6 3Z M7 4V20 M10 9H16 M10 13H16"),
    Chart("M3 20H21 M6 17V12 M12 17V5 M18 17V9"),
    Calendar("M5 5H19Q21 5 21 7V19Q21 21 19 21H5Q3 21 3 19V7Q3 5 5 5Z M7 3V7 M17 3V7 M3 10H21 M8 14H10 M14 14H16 M8 17H10"),
    Coins("M15 11C15 12.5 12.3 14 9 14S3 12.5 3 11 5.7 8 9 8 15 9.5 15 11Z M3 11V18C3 19.5 5.7 21 9 21S15 19.5 15 18V11 M3 14.5C3 16 5.7 17.5 9 17.5S15 16 15 14.5 M10 8V6C10 4.5 12.7 3 16 3S22 4.5 22 6V14C22 15.5 19.3 17 16 17 M10 6C10 7.5 12.7 9 16 9S22 7.5 22 6 M15 13C18.8 13 22 11.5 22 10"),
    EmptyBook("M6 4H17Q20 4 20 7V17Q20 20 17 20H6Q3 20 3 17V7Q3 4 6 4Z M3 16Q4 14 6 14H19 M8 8H15 M8 11H12"),
    Repeat("M4 11V9Q4 6 7 6H19 M16 3L19 6L16 9 M20 13V15Q20 18 17 18H5 M8 15L5 18L8 21"),
    Transfer("M3 8H20 M16 4L20 8L16 12 M21 16H4 M8 12L4 16L8 20"),
    Eye("M2 12Q6 5 12 5Q18 5 22 12Q18 19 12 19Q6 19 2 12Z M15 12A3 3 0 1 1 9 12A3 3 0 1 1 15 12"),
    EyeOff("M3 3L21 21 M2 12Q6 5 12 5Q18 5 22 12Q18 19 12 19Q6 19 2 12Z"),
    Camera("M5 7H7L8.5 5H15.5L17 7H19Q21 7 21 9V17Q21 19 19 19H5Q3 19 3 17V9Q3 7 5 7Z M15.5 13A3.5 3.5 0 1 1 8.5 13A3.5 3.5 0 1 1 15.5 13"),
    Desktop("M3 4H21V16H3Z M12 16V20 M7 20H17"),
    Settings("M10 3H14L15 6L18 6L20 9L18 12L20 15L18 18H15L14 21H10L9 18H6L4 15L6 12L4 9L6 6H9Z M15 12A3 3 0 1 1 9 12A3 3 0 1 1 15 12"),
    Help("M8 8C8 3 16 3 16 8C16 11 12 11 12 15 M12 18V20"),
    Restore("M4 4V10H10 M4 10A8 8 0 1 1 6 19"),
    Account("M16 8A4 4 0 1 1 8 8A4 4 0 1 1 16 8 M4 21V19C4 13 20 13 20 19V21"),
    More("M5 12H5.3 M11.85 12H12.15 M18.7 12H19"),
    Overflow("M12 5V5.3 M12 11.85V12.15 M12 18.7V19"),
    Left("M15 5L8 12L15 19"),
    Right("M9 5L16 12L9 19"),
    Down("M5 9L12 16L19 9"),
    Message("M6 5H18Q21 5 21 8V16Q21 19 18 19H6Q3 19 3 16V8Q3 5 6 5Z M4 7L10.5 12.5Q12 13.7 13.5 12.5L20 7"),
    Star("M12 3L15 9L22 10L17 15L18 22L12 19L6 22L7 15L2 10L9 9Z"),
    Search("M17 10A7 7 0 1 1 3 10A7 7 0 1 1 17 10 M15 15L21 21"),
    Filter("M3 5H21L14 13V20L10 18V13Z"),
    Send("M12 20V4 M5 11L12 4L19 11"),
    Add("M5 12H19 M12 5V19")
}

@Composable
internal fun LineIcon(icon: Glyph, color: Color, sizeDp: Int = 22) {
    val path = remember(icon) { PathParser().parsePathString(icon.pathData).toPath() }
    Canvas(Modifier.size(sizeDp.dp)) {
        scale(size.width / 24f, size.height / 24f, pivot = androidx.compose.ui.geometry.Offset.Zero) {
            if (icon.filled) {
                drawPath(path, color)
            } else {
                drawPath(path, color, style = Stroke(width = 1.6f, cap = StrokeCap.Round, join = StrokeJoin.Round))
            }
        }
    }
}
