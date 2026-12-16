package com.heforgor.moneynote.ledger

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import com.heforgor.moneynote.ui.AmountSummary
import com.heforgor.moneynote.ui.EmptyState
import com.heforgor.moneynote.ui.Glyph
import com.heforgor.moneynote.ui.LineIcon
import com.heforgor.moneynote.ui.LedgerUnderlineTabs
import com.heforgor.moneynote.ui.MoneyNoteButton
import com.heforgor.moneynote.ui.MoneyNoteDialog
import com.heforgor.moneynote.ui.theme.MoneyNotePalette
import com.heforgor.moneynote.ui.theme.MoneyNoteText
import java.time.LocalDate
import java.time.YearMonth

private enum class SearchControl { PERIOD, FIRST, LAST, ASSET, CATEGORY, AMOUNT, TAG, CATEGORY_MANAGER }

@Composable
internal fun LedgerSearchScreen(model: LedgerModel, onBack: () -> Unit) {
    val snapshot = model.snapshot
    val colors = MaterialTheme.colorScheme
    var query by rememberSaveable { mutableStateOf("") }
    var committed by rememberSaveable { mutableStateOf(false) }
    var activated by rememberSaveable { mutableStateOf(false) }
    var details by rememberSaveable { mutableStateOf(false) }
    var control by rememberSaveable { mutableStateOf<SearchControl?>(null) }
    var period by rememberSaveable { mutableStateOf(SearchPeriod.ALL) }
    var first by rememberSaveable { mutableStateOf<Long?>(null) }
    var last by rememberSaveable { mutableStateOf<Long?>(null) }
    var pendingFirst by rememberSaveable { mutableStateOf<Long?>(null) }
    var pendingLast by rememberSaveable { mutableStateOf<Long?>(null) }
    var asset by rememberSaveable { mutableStateOf<String?>(null) }
    var category by rememberSaveable { mutableStateOf<String?>(null) }
    var categoryKind by rememberSaveable { mutableStateOf(TradeKind.EXPENSE) }
    var minimum by rememberSaveable { mutableStateOf<Long?>(null) }
    var maximum by rememberSaveable { mutableStateOf<Long?>(null) }
    var tag by rememberSaveable { mutableStateOf<String?>(null) }
    val now = LocalDate.now()
    val bounds = remember(period, first, last, now) { searchDays(period, now, first, last) }
    val parent = remember(snapshot.categories) { snapshot.categories.associate { it.id to it.parentId } }
    val tagLinks by model.tradeTags.collectAsState(initial = emptyList())
    val tagged = remember(tagLinks, tag) { tagLinks.filter { it.tagId == tag }.map(TradeTag::tradeId).toSet() }
    val index = remember(snapshot.trades) { LedgerSearchIndex(snapshot.trades) }
    val configured = period != SearchPeriod.ALL || asset != null || category != null || minimum != null || maximum != null || tag != null
    val results = remember(index, query, committed, configured, bounds, asset, category, parent, minimum, maximum, tag, tagged) {
        if (!committed && !configured) emptyList()
        else index.results(query).filter {
            (bounds == null || it.day in bounds) && (asset == null || it.assetId == asset || it.destinationId == asset) &&
                (category == null || it.categoryId == category || parent[it.categoryId] == category) &&
                (minimum == null || kotlin.math.abs(it.amount) >= minimum!!) &&
                (maximum == null || kotlin.math.abs(it.amount) <= maximum!!) && (tag == null || it.id in tagged)
        }
    }
    val suggestions = remember(index, query, committed) { if (committed) emptyList() else index.suggestions(query) }
    val requester = remember { FocusRequester() }
    val keyboard = LocalSoftwareKeyboardController.current
    val focus = LocalFocusManager.current
    fun search() {
        committed = true
        focus.clearFocus()
        keyboard?.hide()
    }
    LaunchedEffect(Unit) {
        if (!activated) {
            withFrameNanos {}
            requester.requestFocus()
            keyboard?.show()
            activated = true
        }
    }
    BackHandler { if (control != null) control = null else onBack() }
    if (control == SearchControl.CATEGORY_MANAGER) {
        CategoryManager(model, categoryKind) { control = SearchControl.CATEGORY }
        return
    }
    Column(Modifier.fillMaxSize().background(colors.surface).imePadding()) {
        EditorBar("검색", onBack, MoneyNoteText.ScreenTitle) {
            EditorIcon("상세 검색", Glyph.Filter, true) { details = !details }
        }
        LedgerError(model)
        OutlinedTextField(query, { query = it.take(300); committed = false },
            modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp).focusRequester(requester),
            singleLine = true, placeholder = { Text("내용 또는 메모 검색") },
            leadingIcon = { LineIcon(Glyph.Search, colors.onSurfaceVariant) },
            trailingIcon = {
                if (query.isNotEmpty()) EditorIcon("검색어 초기화", Glyph.Close, true) { query = ""; committed = false }
            },
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
            keyboardActions = KeyboardActions(onSearch = { search() }))
        if (suggestions.isNotEmpty()) {
            Column(Modifier.heightIn(max = 168.dp).verticalScroll(rememberScrollState())) {
                for (suggestion in suggestions) {
                    val positions = suggestion.indices.filterNot { suggestion[it].isWhitespace() }
                    val start = ledgerSearchKey(suggestion).indexOf(ledgerSearchKey(query))
                    val end = start + ledgerSearchKey(query).length - 1
                    val highlighted = buildAnnotatedString {
                        if (start >= 0 && end in positions.indices && start in positions.indices) {
                            append(suggestion.substring(0, positions[start]))
                            withStyle(SpanStyle(color = colors.primary)) { append(suggestion.substring(positions[start], positions[end] + 1)) }
                            append(suggestion.substring(positions[end] + 1))
                        } else append(suggestion)
                    }
                    Text(highlighted, Modifier.fillMaxWidth().clickable { query = suggestion; search() }.padding(12.dp),
                        style = MoneyNoteText.Body)
                }
            }
        }
        if (details) Column(Modifier.weight(1f, fill = false).heightIn(max = 230.dp).verticalScroll(rememberScrollState())) {
            ToolRow("기간", if (period == SearchPeriod.CUSTOM && bounds != null)
                "${LocalDate.ofEpochDay(bounds.first)} ~ ${LocalDate.ofEpochDay(bounds.last)}" else period.title) { control = SearchControl.PERIOD }
            ToolRow("자산", snapshot.assets.firstOrNull { it.id == asset }?.name ?: "전체") { control = SearchControl.ASSET }
            ToolRow("분류", snapshot.categories.firstOrNull { it.id == category }?.name ?: "전체") { control = SearchControl.CATEGORY }
            ToolRow("금액", if (minimum == null && maximum == null) "전체" else
                "${minimum?.let(::formatMoney).orEmpty()} ~ ${maximum?.let(::formatMoney).orEmpty()}") { control = SearchControl.AMOUNT }
            ToolRow("태그", snapshot.tags.firstOrNull { it.id == tag }?.name ?: "전체") { control = SearchControl.TAG }
        }
        if (committed || configured) {
            val amounts = remember(results) { matchingAmounts(results) }
            AmountSummary("수입", "지출", MoneyNotePalette.Sky, MoneyNotePalette.Red, amounts, flat = true, third = "이체")
            if (results.isEmpty()) EmptyState(Modifier.weight(1f).fillMaxWidth(), Glyph.Search)
            else DailyTrades(results, emptyList(), snapshot, Modifier.weight(1f), {}, { model.open(it.id) })
        } else Spacer(Modifier.weight(1f))
    }

    val close = { control = null }
    when (control) {
        SearchControl.PERIOD -> MoneyNoteDialog("기간", close, actions = {
            MoneyNoteButton("닫기", close, Modifier.fillMaxWidth())
        }) {
            for (item in SearchPeriod.entries) ToolRow(item.title, if (period == item) "선택됨" else "") {
                if (item == SearchPeriod.CUSTOM) {
                    val fallback = bounds ?: monthRange(YearMonth.from(now)).let { it.first.toEpochDay()..it.last.toEpochDay() }
                    pendingFirst = fallback.first
                    pendingLast = fallback.last
                    control = SearchControl.FIRST
                } else {
                    period = item
                    search()
                    close()
                }
            }
        }
        SearchControl.FIRST -> TradeDateDialog(pendingFirst?.let(LocalDate::ofEpochDay) ?: now, close) {
            pendingFirst = it.toEpochDay()
            control = SearchControl.LAST
        }
        SearchControl.LAST -> TradeDateDialog(maxOf(pendingLast ?: now.toEpochDay(), pendingFirst ?: now.toEpochDay()).let(LocalDate::ofEpochDay),
            close, minimum = pendingFirst?.let(LocalDate::ofEpochDay)) {
            first = pendingFirst
            last = it.toEpochDay()
            period = SearchPeriod.CUSTOM
            search()
            close()
        }
        SearchControl.ASSET -> MoneyNoteDialog("자산", close, actions = {
            MoneyNoteButton("닫기", close, Modifier.fillMaxWidth())
        }) {
            ToolRow("전체") { asset = null; search(); close() }
            val assets = snapshot.assets.filter(snapshot.assetSettings::visible)
            ChoiceGrid(assets.map { it.kind.icon to it.name }, isAsset = true, selectedIndex = assets.indexOfFirst { it.id == asset }) {
                asset = assets[it].id
                search()
                close()
            }
        }
        SearchControl.CATEGORY -> MoneyNoteDialog("분류", close, actions = {
            MoneyNoteButton("닫기", close, Modifier.fillMaxWidth())
        }) {
            ToolRow("전체") { category = null; search(); close() }
            LedgerUnderlineTabs(listOf("수입", "지출"), if (categoryKind == TradeKind.INCOME) 0 else 1,
                onSelect = { categoryKind = if (it == 0) TradeKind.INCOME else TradeKind.EXPENSE })
            Box(Modifier.heightIn(max = 270.dp)) {
                CategoryPicker(snapshot, categoryKind, category, close, { control = SearchControl.CATEGORY_MANAGER }) {
                    category = it
                    search()
                    close()
                }
            }
        }
        SearchControl.AMOUNT -> SearchAmountDialog(minimum, maximum, close) { low, high ->
            minimum = low
            maximum = high
            search()
            close()
        }
        SearchControl.TAG -> MoneyNoteDialog("태그", close, actions = {
            MoneyNoteButton("닫기", close, Modifier.fillMaxWidth())
        }) {
            ToolRow("전체") { tag = null; search(); close() }
            snapshot.tags.forEach { item -> ToolRow(item.name, if (tag == item.id) "선택됨" else "") { tag = item.id; search(); close() } }
        }
        else -> Unit
    }
}

@Composable
private fun SearchAmountDialog(min: Long?, max: Long?, close: () -> Unit, onApply: (Long?, Long?) -> Unit) {
    var low by rememberSaveable { mutableStateOf(min?.toString().orEmpty()) }
    var high by rememberSaveable { mutableStateOf(max?.toString().orEmpty()) }
    val minimum = low.toLongOrNull()
    val maximum = high.toLongOrNull()
    val valid = (minimum == null || maximum == null || minimum <= maximum)
    MoneyNoteDialog("금액 범위", close, actions = {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            MoneyNoteButton("초기화", { onApply(null, null) }, Modifier.weight(1f))
            MoneyNoteButton("적용", { onApply(minimum, maximum) }, Modifier.weight(1f), valid, emphasized = true)
        }
    }) {
        OutlinedTextField(low, { low = it.filter { c -> c in '0'..'9' }.take(15) }, label = { Text("최소 금액") },
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number), singleLine = true)
        OutlinedTextField(high, { high = it.filter { c -> c in '0'..'9' }.take(15) }, label = { Text("최대 금액") },
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number), singleLine = true)
        if (!valid) Text("최대 금액은 최소 금액 이상이어야 합니다.", color = MaterialTheme.colorScheme.error)
    }
}

@Composable
internal fun FavoriteTradesScreen(model: LedgerModel, onBack: () -> Unit) {
    var editing by rememberSaveable { mutableStateOf(false) }
    if (editing) BackHandler { editing = false } else BackHandler(onBack = onBack)
    Column(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.surface)) {
        Box(Modifier.background(if (editing) MaterialTheme.colorScheme.surfaceVariant else MaterialTheme.colorScheme.surface)) {
            EditorBar("자주 사용하는 내역", { if (editing) editing = false else onBack() }, MoneyNoteText.ScreenTitle) {
                if (model.favorites.isNotEmpty()) EditorIcon(if (editing) "편집 닫기" else "편집",
                    if (editing) Glyph.Close else Glyph.Edit, !model.busy) { editing = !editing }
            }
        }
        if (model.favorites.isEmpty()) {
            EmptyState(Modifier.fillMaxWidth().heightIn(min = 180.dp), Glyph.Star)
            Text("거래 상세 화면 하단의 자주사용 버튼으로 내역을 등록할 수 있습니다.", Modifier.padding(16.dp))
        }
        LedgerError(model)
        LazyColumn {
            items(model.favorites, key = FavoriteTrade::sourceId) { entry ->
                val category = model.snapshot.categories.firstOrNull { it.id == entry.categoryId }
                val asset = model.snapshot.assets.firstOrNull { it.id == entry.assetId }
                val destination = model.snapshot.assets.firstOrNull { it.id == entry.destinationId }
                val assets = listOfNotNull(asset?.name, destination?.name).joinToString(" → ")
                val detail = listOfNotNull(category?.let { "${it.icon} ${it.name}" }, assets.ifBlank { null }).joinToString(" · ")
                val title = entry.title.ifBlank { entry.kind.label }
                val amount = entry.amount.toLongOrNull()?.let { "${formatMoney(it)}원" }.orEmpty()
                if (editing) {
                    val items = model.favorites
                    ManagedRow(title, detail, !model.busy, items.indexOf(entry), items.size, onMove = { to ->
                        val ids = items.map(FavoriteTrade::sourceId).toMutableList()
                        ids.remove(entry.sourceId)
                        ids.add(to, entry.sourceId)
                        model.reorderFavorites(ids)
                    }, onEdit = {}, onDelete = { model.deleteFavorite(entry.sourceId) }, categoryControls = true, showEdit = false) {
                        Text(amount, color = entry.kind.tint(MaterialTheme.colorScheme))
                    }
                } else {
                    Row(Modifier.fillMaxWidth().clickable(enabled = !model.busy) { model.openFavorite(entry) }.padding(12.dp),
                        verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(title, style = MoneyNoteText.Body)
                            Text(detail, style = MoneyNoteText.Supporting, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        Text(amount, color = entry.kind.tint(MaterialTheme.colorScheme))
                    }
                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                }
            }
        }
    }
}
