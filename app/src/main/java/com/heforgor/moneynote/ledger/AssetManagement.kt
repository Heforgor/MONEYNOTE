package com.heforgor.moneynote.ledger

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.heforgor.moneynote.ui.EmptyState
import com.heforgor.moneynote.ui.Glyph
import com.heforgor.moneynote.ui.LineIcon
import com.heforgor.moneynote.ui.MoneyNoteButton
import com.heforgor.moneynote.ui.MoneyNoteDialog
import com.heforgor.moneynote.ui.theme.MoneyNoteDesign
import com.heforgor.moneynote.ui.theme.MoneyNoteText
import java.time.LocalDate

private enum class AssetPanel { BALANCE, ACCOUNT, CLOSING, PAYMENT }

internal data class MessageAssetHint(val name: String, val phone: String, val keyword: String, val app: String)

@Composable
internal fun AssetInfoEditor(
    model: LedgerModel, asset: Asset?, hint: MessageAssetHint? = null, onCreated: ((String) -> Unit)? = null,
    onBack: () -> Unit
) {
    val colors = MaterialTheme.colorScheme
    val snapshot = model.snapshot
    val settings = snapshot.assetSettings
    val id = rememberSaveable(asset?.id) { asset?.id ?: ledgerId() }
    val original = settings.profile(id)
    val editVersion by rememberSaveable(id) { mutableStateOf(asset?.let { assetEditToken(it, original) }) }
    var balanceBeforeEdit by rememberSaveable(id) { mutableStateOf<String?>(null) }
    val groups = settings.groupsIncludingDefaults().filter { !it.deleted && (asset == null || it.kind == asset.kind) }
    var groupId by rememberSaveable(id) { mutableStateOf(asset?.let(settings::groupFor)) }
    val group = groups.firstOrNull { it.id == groupId }
    val kind = asset?.kind ?: group?.kind
    val card = kind == AssetKind.CARD
    var groupPicker by rememberSaveable(id) { mutableStateOf(asset == null) }
    var name by rememberSaveable(id) { mutableStateOf(asset?.name ?: hint?.name.orEmpty()) }
    var memo by rememberSaveable(id) { mutableStateOf(original.memo) }
    var active by rememberSaveable(id) { mutableStateOf(asset?.active ?: true) }
    var include by rememberSaveable(id) { mutableStateOf(original.includeInTotal) }
    var phone by rememberSaveable(id) { mutableStateOf(hint?.phone ?: original.phone) }
    var keyword by rememberSaveable(id) { mutableStateOf(hint?.keyword ?: original.smsKeyword) }
    var app by rememberSaveable(id) { mutableStateOf(hint?.app ?: original.app) }
    var account by rememberSaveable(id) { mutableStateOf(original.paymentAssetId) }
    var closing by rememberSaveable(id) { mutableIntStateOf(original.closingDay ?: DEFAULT_CARD_DAY) }
    var payment by rememberSaveable(id) { mutableIntStateOf(original.paymentDay ?: DEFAULT_CARD_DAY) }
    var panel by rememberSaveable(id) { mutableStateOf<AssetPanel?>(null) }
    var raw by rememberSaveable(id) { mutableStateOf("") }
    var negative by rememberSaveable(id) { mutableStateOf(false) }
    var target by rememberSaveable(id) { mutableStateOf<Long?>(null) }
    var delete by rememberSaveable(id) { mutableStateOf(false) }
    var linkHelp by rememberSaveable(id) { mutableStateOf(false) }
    var appPicker by rememberSaveable(id) { mutableStateOf(false) }
    val context = androidx.compose.ui.platform.LocalContext.current
    val availableApps by androidx.compose.runtime.produceState(emptyList<InstalledMessageApp>(), appPicker) {
        if (appPicker) value = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { installedMessageApps(context) }
    }
    val current = asset?.let { assetBalance(it, snapshot, LocalDate.now()) } ?: java.math.BigInteger.ZERO
    val displayAmount = target?.toBigInteger() ?: current
    val windows = if (card) cardWindows(LocalDate.now(), closing, payment) else null

    fun close() {
        if (model.busy) return
        if (panel != null) panel = null
        else if (groupPicker && groupId != null) groupPicker = false
        else onBack()
    }
    fun openPad(next: AssetPanel) {
        val amount = when (next) {
            AssetPanel.BALANCE -> displayAmount
            AssetPanel.CLOSING -> closing.toBigInteger()
            AssetPanel.PAYMENT -> payment.toBigInteger()
            AssetPanel.ACCOUNT -> return
        }
        if (next == AssetPanel.BALANCE && target == null) balanceBeforeEdit = current.toString()
        raw = amount.abs().toString()
        negative = amount.signum() < 0
        panel = next
    }
    BackHandler { close() }
    Column(Modifier.fillMaxSize().background(colors.surface)) {
        EditorBar(if (asset == null) "자산추가" else "자산정보", ::close, MoneyNoteText.ScreenTitle) {
            if (asset != null) EditorIcon("자산 삭제", Glyph.Delete, !model.busy) { delete = true }
        }
        LedgerError(model)
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState())) {
            EntryField("그룹", group?.name.orEmpty()) { groupPicker = true }
            AssetTextLine("이름", name) { name = it.take(36) }
            EntryField(if (asset == null) "금액" else "현재 금액", assetWon(displayAmount)) { openPad(AssetPanel.BALANCE) }
            if (card) EntryField("결제", snapshot.assets.firstOrNull { it.id == account }?.name.orEmpty()) {
                panel = AssetPanel.ACCOUNT
            }
            AssetTextLine("메모", memo) { memo = it.take(1000) }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.weight(1f)) { AssetTextLine("전화번호", phone) { phone = it.take(160) } }
                TextButton(onClick = { linkHelp = true }) { Text("?") }
            }
            AssetTextLine("문자연결어", keyword, labelWidth = 96.dp * LocalDensity.current.fontScale.coerceAtLeast(1f)) { keyword = it.take(300) }
            EntryField("어플", appLabel(context, app)) { appPicker = true }
            if (card) {
                EntryField("정산일", "${closing}일") { openPad(AssetPanel.CLOSING) }
                EntryField("결제일", "${payment}일") { openPad(AssetPanel.PAYMENT) }
                Column(Modifier.fillMaxWidth().padding(EntryGutter), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    if (windows != null) {
                        Text("결제예정  ${assetRange(LedgerDateRange(windows.billed.first, windows.billed.last))} · ${windows.billed.due.displayDate()}",
                            style = MoneyNoteText.Supporting)
                        Text("미결제  ${assetRange(LedgerDateRange(windows.open.first, windows.open.last))} · ${windows.open.due.displayDate()}",
                            style = MoneyNoteText.Supporting)
                    }
                }
            }
            if (asset != null) {
                EntryLine("총액반영") {
                    Spacer(Modifier.weight(1f))
                    Switch(include, { include = it }, enabled = !model.busy,
                        colors = com.heforgor.moneynote.ui.theme.moneyNoteSwitchColors())
                }
                EntryLine("표시/숨김") {
                    Spacer(Modifier.weight(1f))
                    EditorIcon(if (active) "자산 숨기기" else "자산 표시",
                        if (active) Glyph.Eye else Glyph.EyeOff, !model.busy) { active = !active }
                }
            }
            MoneyNoteButton("저장하기", {
                val chosen = group ?: return@MoneyNoteButton
                val info = asset?.copy(name = name.trim(), active = active)
                    ?: Asset(id, chosen.kind, name.trim(), 0, (snapshot.assets.maxOfOrNull { it.orderIndex } ?: -1) + 1, active)
                model.saveAssetInfo(info, original.copy(memo = memo, includeInTotal = include, paymentAssetId = account,
                    phone = phone, smsKeyword = keyword, app = app, closingDay = if (card) closing else original.closingDay,
                    paymentDay = if (card) payment else original.paymentDay), chosen, target, editVersion, balanceBeforeEdit) {
                    if (onCreated != null && asset == null) onCreated(info.id) else onBack()
                }
            }, Modifier.fillMaxWidth().padding(EntryGutter), enabled = group != null && name.isNotBlank() && !model.busy,
                emphasized = true)
        }
        when (panel) {
            AssetPanel.ACCOUNT -> {
                val options = snapshot.assets.filter { it.id != id && it.kind != AssetKind.CARD && settings.visible(it) }
                Column(Modifier.heightIn(max = 298.dp)) {
                    InputPanel("결제 계좌", { panel = null }) {
                        TextButton(onClick = { account = null; panel = null }) { Text("연결 해제") }
                        ChoiceGrid(options.map { it.kind.icon to it.name }, isAsset = true,
                            selectedIndex = options.indexOfFirst { it.id == account }) {
                            account = options[it].id
                            panel = null
                        }
                    }
                }
            }
            AssetPanel.BALANCE, AssetPanel.CLOSING, AssetPanel.PAYMENT -> {
                if (panel == AssetPanel.BALANCE) {
                    Row(Modifier.padding(horizontal = EntryGutter), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        FilterChip(selected = !negative, onClick = { negative = false }, label = { Text("양수 +") })
                        FilterChip(selected = negative, onClick = { negative = true }, label = { Text("음수 −") })
                    }
                }
                Box(Modifier.heightIn(max = 315.dp)) {
                    AmountPad(raw, { change -> raw = change(raw) }) {
                        val value = raw.toLongOrNull()
                        if (panel == AssetPanel.BALANCE) {
                            if (value == null || value !in 0..MAX_AMOUNT) model.showError("유효한 금액을 입력하세요.")
                            else {
                                target = if (negative) -value else value
                                panel = null
                                model.showError(null)
                            }
                        } else if (value == null || value !in 1L..31L) model.showError("1~31일을 입력하세요.")
                        else {
                            if (panel == AssetPanel.CLOSING) closing = value.toInt() else payment = value.toInt()
                            panel = null
                            model.showError(null)
                        }
                    }
                }
            }
            null -> Unit
        }
    }
    if (linkHelp) MessageAssetHelp { linkHelp = false }
    if (appPicker) MessageAppPicker(availableApps, { appPicker = false }, onClear = { app = ""; appPicker = false }) {
        app = it.packageName
        appPicker = false
    }
    if (groupPicker) MoneyNoteDialog("자산그룹", ::close, actions = {
        MoneyNoteButton("닫기", ::close, Modifier.fillMaxWidth())
    }) {
        Column {
            groups.forEach { choice ->
                AssetSettingRow(choice.name) { groupId = choice.id; groupPicker = false }
            }
        }
    }
    if (delete && asset != null) DeleteAssetDialog(model, asset, { delete = false }, onBack)
}

@Composable
private fun AssetTextLine(label: String, value: String, labelWidth: Dp? = null, change: (String) -> Unit) {
    val input: @Composable RowScope.() -> Unit = {
        InlineInput(label, value, true, change, Modifier.weight(1f).padding(vertical = 6.dp), singleLine = label != "메모")
    }
    if (labelWidth == null) EntryLine(label, content = input)
    else EntryLine(label, labelWidth = labelWidth, content = input)
}

@Composable
internal fun DeleteAssetDialog(model: LedgerModel, asset: Asset, cancel: () -> Unit, done: () -> Unit = {}) {
    val snapshot = model.snapshot
    val count = snapshot.trades.count { it.assetId == asset.id || it.destinationId == asset.id }
    val accounts = snapshot.assetSettings.profiles.values.count { it.paymentAssetId == asset.id }
    val profile = snapshot.assetSettings.profile(asset.id)
    MoneyNoteDialog("자산을 삭제할까요?", { if (!model.busy) cancel() }, actions = {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(MoneyNoteDesign.ControlGap)) {
            MoneyNoteButton("취소", cancel, Modifier.weight(1f), enabled = !model.busy)
            MoneyNoteButton("삭제", {
                model.assetDeleted(asset.id, true) { cancel(); done() }
            }, Modifier.weight(2f), enabled = !model.busy, emphasized = true)
        }
    }) {
        Text("연결 거래 ${count}건, 카드 결제 계좌 연결 ${accounts}건은 보존됩니다.", style = MoneyNoteText.Body)
        Text("현재 잔액 ${assetWon(assetBalance(asset, snapshot, LocalDate.now()))} · 총액반영 ${if (profile.includeInTotal) "켜짐" else "꺼짐"}",
            style = MoneyNoteText.Supporting)
        Text("신규 선택 목록에서 숨겨지며 총액반영 설정은 유지됩니다. 설정에서 자산을 복구할 수 있습니다.",
            style = MoneyNoteText.Supporting)
        model.error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
    }
}

@Composable
internal fun AssetListManager(model: LedgerModel, mode: String, onBack: () -> Unit, edit: (Asset?) -> Unit) {
    val snapshot = model.snapshot
    val settings = snapshot.assetSettings
    val deleted = mode == "deletedAssets"
    val available = snapshot.assets.filter { settings.profile(it.id).deleted == deleted }
    val groups = settings.visibleGroups(available)
    val colors = MaterialTheme.colorScheme
    var removing by remember { mutableStateOf<Asset?>(null) }
    val title = when (mode) {
        "visibility" -> "표시/숨김"
        "delete" -> "자산 삭제"
        "order" -> "순서 변경"
        "deletedAssets" -> "삭제된 자산"
        else -> "자산설정"
    }
    Column(Modifier.fillMaxSize().background(colors.surface)) {
        if (mode == "visibility") {
            Row(Modifier.fillMaxWidth().background(Color(0xFF424471)), verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = onBack, modifier = Modifier.semantics { contentDescription = "뒤로가기" }) {
                    LineIcon(Glyph.Left, Color.White)
                }
                Text(title, color = Color.White, style = MoneyNoteText.ScreenTitle)
            }
        } else EditorBar(title, onBack, MoneyNoteText.ScreenTitle) {
            if (mode == "settings") EditorIcon("자산 추가", Glyph.Add, !model.busy) { edit(null) }
        }
        LedgerError(model)
        if (available.isEmpty()) EmptyState(Modifier.fillMaxWidth().padding(top = 28.dp), Glyph.Coins)
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState())) {
            groups.forEach { group ->
                val items = available.filter { settings.groupFor(it) == group.id }
                if (items.isEmpty()) return@forEach
                Text(group.name, Modifier.fillMaxWidth().background(colors.surfaceVariant).padding(12.dp),
                    style = MaterialTheme.typography.titleMedium)
                items.forEachIndexed { index, item ->
                    val amount = assetBalance(item, snapshot, LocalDate.now())
                    if (mode == "order") key(item.id) {
                        ManagedRow(item.name, assetWon(amount), !model.busy, index, items.size,
                            onMove = { to -> model.reorderAssets(reordered(items, index, to).map { it.id }) },
                            onEdit = {}, onDelete = {}, showEdit = false, showDelete = false, categoryControls = true)
                    } else {
                        Row(Modifier.fillMaxWidth().padding(horizontal = EntryGutter).heightIn(min = 48.dp),
                            horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                            if (mode == "delete") ManagedDeleteIcon(!model.busy) { removing = item }
                            Text(item.name, Modifier.weight(1f), style = MoneyNoteText.Body)
                            Text(assetWon(amount), style = MoneyNoteText.Amount, color = assetTone(amount))
                            when (mode) {
                                "visibility" -> EditorIcon(if (item.active) "숨기기" else "표시",
                                    if (item.active) Glyph.Eye else Glyph.EyeOff, !model.busy) {
                                    model.assetVisibility(item.id, !item.active)
                                }
                                "deletedAssets" -> TextButton(onClick = { model.assetDeleted(item.id, false) },
                                    enabled = !model.busy) { Text("복구") }
                                "settings" -> EditorIcon("자산정보 수정", Glyph.Edit, !model.busy) { edit(item) }
                            }
                        }
                        HorizontalDivider(color = colors.outlineVariant)
                    }
                }
            }
        }
    }
    removing?.let { DeleteAssetDialog(model, it, { removing = null }) }
}

@Composable
internal fun AssetGroupManager(model: LedgerModel, deleted: Boolean, onBack: () -> Unit) {
    val snapshot = model.snapshot
    val groups = snapshot.assetSettings.groupsIncludingDefaults().filter { it.deleted == deleted }
    var edit by remember { mutableStateOf<AssetGroup?>(null) }
    var remove by remember { mutableStateOf<AssetGroup?>(null) }
    Column(Modifier.fillMaxSize()) {
        EditorBar(if (deleted) "삭제된 자산그룹" else "자산그룹", onBack, MoneyNoteText.ScreenTitle) {
            if (!deleted) EditorIcon("자산그룹 추가", Glyph.Add, !model.busy) {
                edit = AssetGroup(ledgerId(), "", AssetKind.OTHER, (groups.maxOfOrNull { it.position } ?: -1) + 1)
            }
        }
        LedgerError(model)
        if (groups.isEmpty()) EmptyState(Modifier.fillMaxWidth(), Glyph.Coins)
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState())) {
            groups.forEachIndexed { index, group ->
                if (deleted) AssetSettingRow("${group.name} 복구", !model.busy) {
                    model.saveAssetGroups(listOf(group.copy(deleted = false)))
                }
                else key(group.id) {
                    ManagedRow(group.name, group.kind.label, !model.busy, index, groups.size,
                        onMove = { to -> model.saveAssetGroups(reordered(groups, index, to).mapIndexed { pos, entry -> entry.copy(position = pos) }) },
                        onEdit = { edit = group }, onDelete = { remove = group }, categoryControls = true)
                }
            }
        }
    }
    edit?.let { group ->
        var name by remember(group.id) { mutableStateOf(group.name) }
        var kind by remember(group.id) { mutableStateOf(group.kind) }
        MoneyNoteDialog(if (group.name.isBlank()) "자산그룹 추가" else "자산그룹 수정", { if (!model.busy) edit = null }, actions = {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                MoneyNoteButton("취소", { edit = null }, Modifier.weight(1f), enabled = !model.busy)
                MoneyNoteButton("저장", {
                    model.saveAssetGroups(listOf(group.copy(name = name, kind = kind))) { edit = null }
                }, Modifier.weight(2f), enabled = name.isNotBlank() && !model.busy, emphasized = true)
            }
        }) {
            EditField("이름", name, { name = it }, 36)
            if (group.name.isBlank()) Column {
                Text("계산용 자산 유형", style = MoneyNoteText.Supporting)
                for (choice in AssetKind.entries) {
                    AssetSettingRow(if (kind == choice) "${choice.label} ✓" else choice.label) { kind = choice }
                }
            } else Text("계산 유형  ${kind.label}", style = MoneyNoteText.Supporting)
            model.error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
        }
    }
    remove?.let { group ->
        val count = snapshot.assets.count { snapshot.assetSettings.groupFor(it) == group.id }
        ConfirmAction("자산그룹을 삭제할까요?", "소속 자산 ${count}개와 연결 거래를 보존합니다. 자산은 기본 그룹 또는 미지정 영역에 표시됩니다.",
            { remove = null }, "삭제") { model.saveAssetGroups(listOf(group.copy(deleted = true))) { remove = null } }
    }
}

@Composable
internal fun AssetSettingRow(label: String, enabled: Boolean = true, action: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).clickable(enabled = enabled, onClick = action)
        .padding(horizontal = EntryGutter, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(label, Modifier.weight(1f), style = MoneyNoteText.Body,
            color = if (enabled) colors.onSurface else colors.onSurfaceVariant)
    }
    HorizontalDivider(color = colors.outlineVariant)
}
