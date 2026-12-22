package com.heforgor.moneynote.ledger

import androidx.activity.compose.BackHandler
import androidx.compose.animation.*
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextOverflow
import java.time.format.DateTimeFormatter
import java.util.Locale
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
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
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.disabled
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.heforgor.moneynote.ui.Glyph
import com.heforgor.moneynote.ui.LineIcon
import com.heforgor.moneynote.ui.MoneyNoteDialog
import com.heforgor.moneynote.ui.MoneyNoteButton
import com.heforgor.moneynote.ui.theme.MoneyNotePalette
import com.heforgor.moneynote.ui.theme.moneyNoteSwitchColors
import com.heforgor.moneynote.ui.theme.MoneyNoteDesign
import java.time.LocalDate

private val SelectorShape = RoundedCornerShape(7.dp)
private val SaveShape = RoundedCornerShape(9.dp)
private val InlineDate = DateTimeFormatter.ofPattern("yy. M. d. (E)", Locale.KOREAN)

private enum class Panel { AMOUNT, CATEGORY, ASSET, DESTINATION, FEE, NONE }
private enum class EditorPage { FORM, CATEGORIES, ASSETS, TAGS, NEW_MESSAGE_ASSET }

@Composable
internal fun TradeEditor(model: LedgerModel, draft: TradeDraft, onSaved: (LocalDate) -> Unit) {
    val fromQuick = model.quickEditingId == draft.id
    val savedEntry = draft.revision != null
    val inbound = model.messageReview
    val inboxReview = (inbound != null) && (inbound.channel != "clipboard")
    val institution = remember(inbound) { inbound?.let(model::parsedMessage)?.institution }
    val hint = if (inbound != null && institution != null) {
        MessageAssetHint(
            institution,
            inbound.sender.takeIf { inbound.channel == "sms" }.orEmpty(),
            institution,
            inbound.sender.takeIf { inbound.channel == "app" }.orEmpty(),
        )
    } else null
    var offerAsset by rememberSaveable(draft.id) { mutableStateOf(hint != null && draft.assetId == null) }
    var createdTransferAsset by rememberSaveable(draft.id) { mutableStateOf<String?>(null) }
    var showFavorites by rememberSaveable(draft.id) { mutableStateOf(value = false) }
    var refundAmount by rememberSaveable(draft.id) { mutableStateOf(draft.amount.startsWith('-')) }
    var useFee by rememberSaveable(draft.id) { mutableStateOf(draft.feeAmount.isNotEmpty()) }
    var panel by rememberSaveable(draft.id) {
        mutableStateOf(
            when {
                fromQuick -> when {
                    model.quickRequiredField != null -> model.quickRequiredField?.toPanel() ?: Panel.NONE
                    model.snapshot.assets.none { model.snapshot.assetSettings.visible(it) && it.id == draft.assetId } -> Panel.ASSET
                    else -> Panel.NONE
                }
                draft.revision == null && !model.copiedDraft -> Panel.AMOUNT
                else -> Panel.NONE
            },
        )
    }
    var page by rememberSaveable(draft.id) { mutableStateOf(EditorPage.FORM) }
    var dateDialog by rememberSaveable(draft.id) { mutableStateOf(false) }
    var timeDialog by rememberSaveable(draft.id) { mutableStateOf(false) }
    var discard by rememberSaveable(draft.id) { mutableStateOf(false) }
    var delete by rememberSaveable(draft.id) { mutableStateOf(false) }
    var copyDialog by rememberSaveable(draft.id) { mutableStateOf(false) }
    var copyToday by rememberSaveable(draft.id) { mutableStateOf(true) }
    var focusTitle by rememberSaveable(draft.id) { mutableStateOf(false) }
    val colors = MaterialTheme.colorScheme
    val keyboard = LocalSoftwareKeyboardController.current
    val focus = LocalFocusManager.current
    val imeVisible = WindowInsets.ime.getBottom(LocalDensity.current) > 0
    val titleFocus = remember { FocusRequester() }
    val requests = remember { Panel.entries.associateWith { BringIntoViewRequester() } }
    val assets = model.snapshot.assets
    val categories = model.snapshot.categories
    val tags = model.snapshot.tags
    val transfer = draft.kind == TradeKind.TRANSFER
    val accent = draft.kind.tint(colors)
    val category = categories.firstOrNull { it.id == draft.categoryId && it.kind == draft.kind }
    val categoryAvailable = category?.selectable(categories.firstOrNull { it.id == category.parentId }) == true
    val source = assets.firstOrNull { it.id == draft.assetId }
    val destination = assets.firstOrNull { it.id == draft.destinationId }
    val missingCategory = fromQuick && !categoryAvailable
    val missingSource = fromQuick && source?.active != true
    val missingDestination = fromQuick && destination?.active != true
    val missingColor = unclassifiedColor(colors)
    var titleFocused by remember { mutableStateOf(false) }
    var memoFocused by remember { mutableStateOf(false) }

    fun show(next: Panel) {
        focusTitle = false
        focus.clearFocus()
        keyboard?.hide()
        panel = next
    }

    fun backToQuick() {
        focus.clearFocus()
        keyboard?.hide()
        model.returnToQuick()
    }

    fun goBack() {
        when {
            model.busy || model.importingPhoto -> Unit
            page != EditorPage.FORM -> page = EditorPage.FORM
            imeVisible -> { focus.clearFocus(); keyboard?.hide() }
            panel != Panel.NONE -> show(Panel.NONE)
            fromQuick -> backToQuick()
            model.dirty -> discard = true
            else -> model.clear()
        }
    }

    fun save(keepEntering: Boolean) {
        val original = model.original?.takeIf { it.revision != null }
        fun available(id: String?, originalId: String?): Boolean =
            id != null && assets.any { it.id == id && (model.snapshot.assetSettings.visible(it) || id == originalId) }

        when {
            parseTradeAmount(draft.amount, draft.kind) == null -> {
                model.showError("1원 이상의 유효한 금액을 입력하세요.")
                show(Panel.AMOUNT)
            }
            transfer && useFee && parseAmount(draft.feeAmount) == null -> {
                model.showError("수수료는 1원 이상의 유효한 금액을 입력하세요.")
                show(Panel.FEE)
            }
            missingSource -> {
                model.showError(if (transfer) "출금 자산을 선택해 주세요." else "자산을 선택해 주세요.")
                show(Panel.ASSET)
            }
            !transfer && (!categoryAvailable && (draft.categoryId == null || draft.categoryId != original?.categoryId)) -> {
                model.showError(if (fromQuick) "분류를 선택해 주세요." else "분류를 선택하세요.")
                show(Panel.CATEGORY)
            }
            !available(draft.assetId, original?.assetId) -> {
                model.showError(if (transfer) "출금 자산을 선택하세요." else "자산을 선택하세요.")
                show(Panel.ASSET)
            }
            transfer && (!available(draft.destinationId, original?.destinationId) || draft.destinationId == draft.assetId) -> {
                model.showError("출금 자산과 다른 입금 자산을 선택하세요.")
                show(Panel.DESTINATION)
            }
            else -> {
                focus.clearFocus()
                keyboard?.hide()
                model.save(keepEntering) { if (!savedEntry) onSaved(it.day) }
            }
        }
    }

    BackHandler(enabled = !imeVisible) { goBack() }
    val requiredField = model.quickRequiredField
    LaunchedEffect(requiredField) {
        if (fromQuick && requiredField != null) {
            show(requiredField.toPanel())
            model.consumeQuickField()
        }
    }
    LaunchedEffect(panel, page) {
        if (page == EditorPage.FORM && panel != Panel.NONE) {
            withFrameNanos {}
            requests.getValue(panel).bringIntoView()
        }
    }
    LaunchedEffect(focusTitle, page) {
        if (focusTitle && page == EditorPage.FORM) {
            withFrameNanos {}
            titleFocus.requestFocus()
            keyboard?.show()
            focusTitle = false
        }
    }

    when (page) {
        EditorPage.CATEGORIES -> CategoryManager(model, draft.kind) { page = EditorPage.FORM }
        EditorPage.ASSETS -> AssetManager(model) { page = EditorPage.FORM }
        EditorPage.TAGS -> TagManager(model, draft.tagIds, { page = EditorPage.FORM }) { chosen ->
            model.change { it.copy(tagIds = chosen) }
            page = EditorPage.FORM
        }
        EditorPage.NEW_MESSAGE_ASSET -> AssetInfoEditor(model, null, hint, onCreated = { id ->
            if (transfer) createdTransferAsset = id else model.attachCreatedMessageAsset(id)
            page = EditorPage.FORM
        }) { page = EditorPage.FORM }
        EditorPage.FORM -> Column(Modifier.fillMaxSize()) {
            EditorBar(draft.kind.label, onBack = {
                if (model.busy || model.importingPhoto) return@EditorBar
                if (fromQuick) backToQuick()
                else if (model.dirty) discard = true
                else model.clear()
            }, titleStyle = EntryText.Title) {
                if (!savedEntry && inbound == null) EditorIcon("자주사용 목록", Glyph.Star, !model.busy && !model.importingPhoto && !model.dirty && !fromQuick) {
                    show(Panel.NONE)
                    showFavorites = true
                }
                if (!savedEntry && inbound == null) EditorIcon("음성 입력 · 준비 중", Glyph.Mic, enabled = false) {}
            }
            if (showFavorites) MoneyNoteDialog("자주사용", { showFavorites = false }, actions = {
                MoneyNoteButton("닫기", { showFavorites = false }, Modifier.fillMaxWidth())
            }) {
                if (model.favorites.isEmpty()) Text("등록된 자주사용 내역이 없습니다.")
                model.favorites.forEach { favorite ->
                    ToolRow(favorite.title.ifBlank { favorite.kind.label }, "${formatMoney(favorite.amount.toLongOrNull() ?: 0L)}원") {
                        showFavorites = false
                        model.openFavorite(favorite)
                    }
                }
            }
            LedgerError(model)
            BoxWithConstraints(Modifier.fillMaxWidth().weight(1f)) {
                val panelHeight = (maxHeight * 0.58f).coerceAtMost(330.dp)
                Column(Modifier.fillMaxSize()) {
                    Column(
                        Modifier.weight(1f).fillMaxWidth().background(colors.surface)
                            .verticalScroll(rememberScrollState())
                    ) {
                        TradeKindSelector(draft.kind, !model.busy && !model.importingPhoto, savedEntry) { kind ->
                            if (kind != draft.kind) {
                                useFee = false
                                if (kind != TradeKind.EXPENSE) refundAmount = false
                                model.change { it.copy(kind = kind, categoryId = null, destinationId = null, feeAmount = "",
                                    amount = if (kind == TradeKind.EXPENSE) it.amount else it.amount.removePrefix("-")) }
                            }
                            if (panel != Panel.NONE) show(Panel.AMOUNT)
                        }
                        EntryLine("날짜", divider = accent.takeIf { dateDialog || timeDialog }) {
                            FlowRow(
                                Modifier.weight(1f),
                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                                verticalArrangement = Arrangement.spacedBy(2.dp)
                            ) {
                                Text(
                                    draft.day.format(InlineDate),
                                    Modifier.alignByBaseline()
                                        .clickable(enabled = !model.busy, role = Role.Button) {
                                            show(Panel.NONE)
                                            dateDialog = true
                                        }.padding(vertical = 3.dp)
                                        .semantics { contentDescription = "날짜 ${draft.day.displayDate()}" },
                                    style = if (savedEntry) EntryText.Label else EntryText.Value, color = colors.onSurface
                                )
                                Text(
                                    draft.time.displayTime(),
                                    Modifier.alignByBaseline()
                                        .clickable(enabled = !model.busy, role = Role.Button) {
                                            show(Panel.NONE)
                                            timeDialog = true
                                        }.padding(vertical = 3.dp)
                                        .semantics { contentDescription = "시간 ${draft.time.displayTime()}" },
                                    style = if (savedEntry) EntryText.Label else EntryText.Value, color = colors.onSurface
                                )
                            }
                            Spacer(Modifier.width(4.dp))
                            if (!savedEntry) Column(
                                Modifier.semantics { disabled(); contentDescription = "반복/할부 · 준비 중" },
                                horizontalAlignment = Alignment.CenterHorizontally
                            ) {
                                LineIcon(Glyph.Repeat, colors.onSurfaceVariant, 18)
                                Text("반복/할부", style = EntryText.Auxiliary,
                                    color = colors.onSurfaceVariant, textAlign = TextAlign.Center)
                            }
                        }
                        EntryField(
                            "금액", "${formatMoney(draft.amount.toLongOrNull() ?: 0L)}원",
                            Modifier.bringIntoViewRequester(requests.getValue(Panel.AMOUNT)),
                            !model.busy, accent.takeIf { panel == Panel.AMOUNT },
                            valueStyle = if (savedEntry) EntryText.Label else EntryText.Value
                        ) { show(Panel.AMOUNT) }
                        if (!transfer) EntryField(
                            "분류", if (missingCategory) "미분류" else category?.let { categoryDisplayName(it, categories) }.orEmpty(),
                            Modifier.bringIntoViewRequester(requests.getValue(Panel.CATEGORY)),
                            !model.busy, accent.takeIf { panel == Panel.CATEGORY },
                            valueColor = missingColor.takeIf { missingCategory },
                            valueStyle = if (savedEntry) EntryText.Label else EntryText.Value
                        ) { show(Panel.CATEGORY) }
                        EntryField(
                            if (transfer) "출금 자산" else "자산",
                            if (missingSource) "미분류" else source?.name.orEmpty(),
                            Modifier.bringIntoViewRequester(requests.getValue(Panel.ASSET)),
                            !model.busy, accent.takeIf { panel == Panel.ASSET },
                            valueColor = missingColor.takeIf { missingSource },
                            valueStyle = if (savedEntry) EntryText.Label else EntryText.Value
                        ) { show(Panel.ASSET) }
                        if (transfer) EntryField(
                            "입금 자산", if (missingDestination) "미분류" else destination?.name.orEmpty(),
                            Modifier.bringIntoViewRequester(requests.getValue(Panel.DESTINATION)),
                            !model.busy, accent.takeIf { panel == Panel.DESTINATION },
                            valueColor = missingColor.takeIf { missingDestination },
                            valueStyle = if (savedEntry) EntryText.Label else EntryText.Value
                        ) { show(Panel.DESTINATION) }

                        if (transfer) {
                            EntryLine("수수료") {
                                Text("이체 수수료 사용", Modifier.weight(1f), style = EntryText.Label)
                                Switch(checked = useFee, enabled = !model.busy, colors = moneyNoteSwitchColors(), onCheckedChange = { checked ->
                                    useFee = checked
                                    if (checked) show(Panel.FEE) else {
                                        if (panel == Panel.FEE) show(Panel.NONE)
                                        model.change { it.copy(feeAmount = "") }
                                    }
                                })
                            }
                            if (useFee) EntryField(
                                "수수료 금액",
                                draft.feeAmount.toLongOrNull()?.let { "${formatMoney(it)}원" }.orEmpty(),
                                Modifier.bringIntoViewRequester(requests.getValue(Panel.FEE)),
                                !model.busy, colors.primary.takeIf { panel == Panel.FEE }
                            ) { show(Panel.FEE) }
                        }

                        EntryLine("내용", divider = accent.takeIf { titleFocused }) {
                            InlineInput(
                                label = "내용", value = draft.title, enabled = !model.busy,
                                onChange = { value ->
                                    if (value.length <= 300) model.change { it.copy(title = value) }
                                },
                                modifier = Modifier.weight(1f).focusRequester(titleFocus)
                                    .onFocusChanged { titleFocused = it.isFocused; if (it.isFocused) panel = Panel.NONE },
                                singleLine = true,
                                style = if (savedEntry) EntryText.Label else EntryText.Value,
                                keyboardActions = KeyboardActions(onDone = {
                                    focus.clearFocus()
                                    keyboard?.hide()
                                })
                            )
                        }
                        Spacer(Modifier.fillMaxWidth().height(if (savedEntry) 8.dp else 4.dp).background(colors.surfaceVariant))
                        FlowRow(
                            Modifier.fillMaxWidth().padding(horizontal = EntryGutter, vertical = 8.dp),
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            TagPill("태그", !model.busy && !model.importingPhoto, showAddIcon = true) {
                                show(Panel.NONE)
                                page = EditorPage.TAGS
                            }
                            AnimatedVisibility(draft.tagIds.isNotEmpty()) {
                                FlowRow(
                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                    verticalArrangement = Arrangement.spacedBy(4.dp)
                                ) {
                                    tags.filter { it.id in draft.tagIds }.forEach { tag ->
                                        TagPill("${tag.name} ×", !model.busy, "${tag.name} 제거") {
                                            model.change { it.copy(tagIds = it.tagIds - tag.id) }
                                        }
                                    }
                                }
                            }
                        }
                        TradePhotos(model, draft) { camera ->
                            Column(Modifier.fillMaxWidth().padding(horizontal = EntryGutter)) {
                                Row(
                                    Modifier.fillMaxWidth().heightIn(min = 48.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    InlineInput(
                                        label = "메모", value = draft.memo, enabled = !model.busy,
                                        style = EntryText.Label, placeholder = "메모",
                                        onChange = { value ->
                                            if (value.length <= 4000) model.change { it.copy(memo = value) }
                                        },
                                        modifier = Modifier.weight(1f).onFocusChanged {
                                            memoFocused = it.isFocused
                                            if (it.isFocused) panel = Panel.NONE
                                        }
                                    )
                                    camera()
                                }
                                EntryUnderline(accent.takeIf { memoFocused })
                            }
                        }
                        if (inbound != null) {
                            Column(Modifier.fillMaxWidth().padding(horizontal = EntryGutter, vertical = 8.dp)) {
                                Text("원본 문자 및 알림", style = EntryText.Label, color = colors.onSurfaceVariant)
                                Text(inbound.body, style = EntryText.Auxiliary)
                                model.messageReviewReason?.let { Text(it, style = EntryText.Auxiliary) }
                                if (model.parsedMessage(inbound)?.occurredAt == null) {
                                    Text("거래 시간을 확인해 주세요. 수신 또는 붙여넣기 시간이 표시됩니다.", style = EntryText.Auxiliary)
                                }
                            }
                        }
                        if (savedEntry && !model.dirty) Row(
                            Modifier.fillMaxWidth().padding(horizontal = EntryGutter, vertical = 12.dp),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            val enabled = !model.busy && !model.importingPhoto
                            val actions = listOf(
                                Triple(Glyph.Delete, "삭제") { delete = true },
                                Triple(Glyph.Copy, "복사") {
                                    copyToday = true
                                    copyDialog = true
                                },
                                Triple(Glyph.Star, "자주사용", model::toggleFavorite)
                            )
                            actions.forEach { (icon, label, action) ->
                                val starred = icon == Glyph.Star && draft.id in model.favoriteIds
                                OutlinedButton(
                                    onClick = action, enabled = enabled,
                                    modifier = Modifier.weight(1f).heightIn(min = 48.dp),
                                    shape = MaterialTheme.shapes.small,
                                    border = BorderStroke(MoneyNoteDesign.ControlBorderWidth, if (starred) colors.primary else colors.outline),
                                    colors = ButtonDefaults.outlinedButtonColors(
                                        containerColor = colors.surface, contentColor = if (starred) colors.primary else colors.onSurface
                                    ),
                                    contentPadding = PaddingValues(horizontal = 4.dp, vertical = 6.dp)
                                ) {
                                    if (starred) Text("★", color = colors.primary, style = EntryText.Label)
                                    else LineIcon(icon, LocalContentColor.current, 16)
                                    Spacer(Modifier.width(4.dp))
                                    Text(label, style = EntryText.Button, textAlign = TextAlign.Center)
                                }
                            }
                        } else Row(
                            Modifier.fillMaxWidth()
                                .padding(start = EntryGutter, end = EntryGutter, top = 16.dp, bottom = 8.dp)
                                .height(IntrinsicSize.Min),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            val enabled = !model.busy && !model.importingPhoto
                            if (fromQuick) {
                                OutlinedButton(
                                    onClick = {
                                        focus.clearFocus()
                                        keyboard?.hide()
                                        model.removeQuick(draft.id)
                                    },
                                    enabled = enabled,
                                    modifier = Modifier.weight(1f).heightIn(min = 46.dp).fillMaxHeight()
                                        .semantics { contentDescription = "임시 항목 삭제" },
                                    shape = SaveShape, border = BorderStroke(MoneyNoteDesign.ControlBorderWidth, colors.outline)
                                ) { LineIcon(Glyph.Delete, colors.onSurfaceVariant) }
                            }
                            if (inboxReview) {
                                MoneyNoteButton("삭제", { model.advanceMessage(delete = true) }, Modifier.weight(1f), enabled)
                                MoneyNoteButton("건너뛰기", { model.advanceMessage(delete = false) }, Modifier.weight(1f), enabled)
                            }
                            Button(
                                onClick = { save(false) }, enabled = enabled,
                                modifier = Modifier.weight(if (fromQuick) 2f else 3f)
                                    .heightIn(min = 46.dp).fillMaxHeight(),
                                shape = SaveShape,
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = if (transfer) MoneyNotePalette.Transfer else accent, contentColor = Color.White
                                )
                            ) {
                                Text(if (inboxReview) "저장(${model.reviewProgress})" else if (fromQuick) "저장(1/1)" else "저장하기",
                                    style = EntryText.Button, textAlign = TextAlign.Center)
                            }
                            if (!fromQuick && !savedEntry && inbound == null) OutlinedButton(
                                onClick = { save(true) }, enabled = enabled,
                                modifier = Modifier.weight(1f).heightIn(min = 46.dp).fillMaxHeight(),
                                shape = SaveShape, border = BorderStroke(MoneyNoteDesign.ControlBorderWidth, colors.outline),
                                colors = ButtonDefaults.outlinedButtonColors(contentColor = colors.onSurface),
                                contentPadding = PaddingValues(horizontal = 4.dp, vertical = 6.dp)
                            ) { Text("계속", style = EntryText.Button, textAlign = TextAlign.Center) }
                        }
                    }

                    AnimatedVisibility(
                        visible = panel != Panel.NONE && !imeVisible,
                        enter = slideInVertically(tween(160)) { it / 3 } + fadeIn(tween(160)),
                        exit = slideOutVertically(tween(140)) { it / 3 } + fadeOut(tween(140))
                    ) {
                        Surface(
                            Modifier.fillMaxWidth().heightIn(max = panelHeight)
                                .animateContentSize(animationSpec = tween(160)),
                            shape = RoundedCornerShape(topStart = 14.dp, topEnd = 14.dp),
                            color = colors.surface
                        ) {
                            Crossfade(panel, animationSpec = tween(140), label = "입력 패널") { activePanel ->
                                when (activePanel) {
                                    Panel.AMOUNT -> Column {
                                        if (draft.kind == TradeKind.EXPENSE && model.original?.amount?.startsWith('-') == true) {
                                            Row(Modifier.padding(horizontal = EntryGutter), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                                for ((label, negative) in listOf("지출" to false, "취소" to true)) {
                                                    FilterChip(refundAmount == negative, onClick = {
                                                        refundAmount = negative
                                                        model.change {
                                                            val amount = it.amount.removePrefix("-")
                                                            it.copy(amount = if (negative && parseAmount(amount) != null) "-$amount" else amount)
                                                        }
                                                    }, label = { Text(label) })
                                                }
                                            }
                                        }
                                        AmountPad(draft.amount.removePrefix("-"), { change ->
                                            model.change {
                                                val amount = change(it.amount.removePrefix("-"))
                                                it.copy(amount = if (refundAmount && parseAmount(amount) != null) "-$amount" else amount)
                                            }
                                        }) { show(if (transfer) Panel.ASSET else Panel.CATEGORY) }
                                    }
                                    Panel.FEE -> AmountPad(draft.feeAmount, { change ->
                                        model.change { it.copy(feeAmount = change(it.feeAmount)) }
                                    }) { show(Panel.NONE) }
                                    Panel.CATEGORY -> CategoryPicker(
                                        model.snapshot, draft.kind, draft.categoryId,
                                        onClose = { show(Panel.NONE) },
                                        onEdit = { page = EditorPage.CATEGORIES }
                                    ) { id ->
                                        model.change { it.copy(categoryId = id) }
                                        show(Panel.ASSET)
                                    }
                                    Panel.ASSET, Panel.DESTINATION -> {
                                        val incoming = activePanel == Panel.DESTINATION
                                        val choices = assets.filter {
                                            model.snapshot.assetSettings.visible(it) && (!transfer || it.id != if (incoming) draft.assetId else draft.destinationId)
                                        }
                                        val selectedId = if (incoming) draft.destinationId else draft.assetId
                                        InputPanel(
                                            if (incoming) "입금 자산" else if (transfer) "출금 자산" else "자산",
                                            onClose = { show(Panel.NONE) },
                                            onEdit = { page = EditorPage.ASSETS }
                                        ) {
                                            if (choices.isEmpty()) PanelEmpty()
                                            ChoiceGrid(
                                                choices.map { it.kind.icon to it.name }, isAsset = true,
                                                selectedIndex = choices.indexOfFirst { it.id == selectedId }
                                            ) { index ->
                                                val choice = choices[index]
                                                model.change {
                                                    if (incoming) it.copy(destinationId = choice.id)
                                                    else it.copy(assetId = choice.id)
                                                }
                                                if (transfer && !incoming) show(Panel.DESTINATION)
                                                else { show(Panel.NONE); focusTitle = true }
                                            }
                                        }
                                    }
                                    Panel.NONE -> Unit
                                }
                            }
                        }
                    }

                }
            }
        }
    }
    if (model.favoriteAdded) MoneyNoteDialog("자주 사용하는 내역에 등록되었습니다.", { model.favoriteAdded = false }, actions = {
        MoneyNoteButton("확인", { model.favoriteAdded = false }, Modifier.fillMaxWidth(), emphasized = true)
    }) {}
    if (offerAsset && hint != null && inbound != null) MoneyNoteDialog("자산 추가", { offerAsset = false }, actions = {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            MoneyNoteButton("닫기", { offerAsset = false }, Modifier.weight(1f))
            MoneyNoteButton("자산추가", { offerAsset = false; page = EditorPage.NEW_MESSAGE_ASSET }, Modifier.weight(1f), emphasized = true)
        }
    }) {
        Text("${hint.name}을 확인했습니다. 자산을 추가 등록하시겠습니까?")
        Text("이미 추가되어 있다면 닫기를 눌러 자산을 선택하세요.")
        Text(inbound.body, style = EntryText.Auxiliary)
    }
    createdTransferAsset?.let { id ->
        MoneyNoteDialog("이체 자산 연결", { createdTransferAsset = null }, actions = {
            MoneyNoteButton("닫기", { createdTransferAsset = null }, Modifier.fillMaxWidth())
        }) {
            Text("추가한 자산을 연결할 항목을 선택하세요.")
            ToolRow("출금 자산") { model.attachCreatedMessageAsset(id); createdTransferAsset = null }
            ToolRow("입금 자산") { model.attachCreatedMessageAsset(id, destination = true); createdTransferAsset = null }
        }
    }
    if (dateDialog) TradeDateDialog(draft.day, { dateDialog = false }) { day ->
        model.change { it.copy(day = day) }
        dateDialog = false
    }
    if (timeDialog) TradeTimeDialog(draft.time, { timeDialog = false }) { time ->
        model.change { it.copy(time = time) }
        timeDialog = false
    }
    if (discard) ConfirmAction("작성을 취소할까요?", "입력한 변경 사항이 저장되지 않습니다.",
        onDismiss = { discard = false }, actionLabel = "나가기") {
        discard = false
        model.clear()
    }
    if (copyDialog) {
        MoneyNoteDialog(
            title = "복사하기",
            onDismiss = { copyDialog = false },
            actions = {
                MoneyNoteButton("확인", {
                    copyDialog = false
                    model.copyTrade(draft.id, useToday = copyToday)
                }, Modifier.fillMaxWidth(), emphasized = true)
            }
        ) {
            Column(Modifier.selectableGroup()) {
                for (today in listOf(true, false)) {
                    val selected = copyToday == today
                    Row(
                        Modifier.fillMaxWidth().heightIn(min = 46.dp)
                            .selectable(selected, role = Role.RadioButton) { copyToday = today },
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(if (today) "오늘 날짜로 복사" else "작성한 날짜로 복사",
                            Modifier.weight(1f), color = if (selected) colors.primary else colors.onSurface)
                        if (selected) Text("✓", color = colors.primary)
                    }
                }
            }
        }
    }
    if (delete) ConfirmAction("거래를 삭제할까요?", "관련 잔액과 일일 합계에 반영됩니다.",
        onDismiss = { delete = false }, actionLabel = "삭제") {
        delete = false
        model.delete {}
    }
}

@Composable
internal fun EditorIcon(label: String, glyph: Glyph, enabled: Boolean = true, onClick: () -> Unit) {
    IconButton(onClick = onClick, enabled = enabled, modifier = Modifier.semantics { contentDescription = label }) {
        LineIcon(glyph, MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
internal fun LedgerError(model: LedgerModel) {
    model.error?.let { detail ->
        Surface(color = MaterialTheme.colorScheme.errorContainer) {
            Row(
                Modifier.fillMaxWidth().padding(start = 12.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(detail, Modifier.weight(1f), color = MaterialTheme.colorScheme.onErrorContainer,
                    style = MaterialTheme.typography.bodySmall)
                EditorIcon("안내 닫기", Glyph.Close) { model.showError(null) }
            }
        }
    }
}

@Composable
internal fun EntryField(
    label: String, value: String, modifier: Modifier = Modifier, enabled: Boolean = true,
    divider: Color? = null, valueColor: Color? = null,
    valueStyle: TextStyle = EntryText.Value, onClick: () -> Unit
) {
    EntryLine(label, modifier.clickable(enabled = enabled, role = Role.Button, onClick = onClick), divider) {
        Text(value, Modifier.weight(1f), style = valueStyle,
            color = valueColor ?: MaterialTheme.colorScheme.onSurface)
    }
}

@Composable
internal fun EntryLine(
    label: String, modifier: Modifier = Modifier, divider: Color? = null, labelWidth: Dp = 72.dp,
    content: @Composable RowScope.() -> Unit
) {
    val colors = MaterialTheme.colorScheme
    Row(modifier.fillMaxWidth().padding(horizontal = EntryGutter)) {
        Text(
            label, Modifier.width(labelWidth).alignByBaseline().padding(end = 8.dp),
            style = EntryText.Label, color = colors.onSurfaceVariant
        )
        Column(Modifier.weight(1f).alignByBaseline()) {
            Row(
                Modifier.fillMaxWidth().heightIn(min = MoneyNoteDesign.ControlMinHeight),
                verticalAlignment = Alignment.CenterVertically,
                content = content
            )
            EntryUnderline(divider)
        }
    }
}

@Composable
private fun EntryUnderline(accent: Color?) {
    Box(Modifier.fillMaxWidth().height(2.dp), contentAlignment = Alignment.TopCenter) {
        HorizontalDivider(
            thickness = if (accent == null) MoneyNoteDesign.DividerWidth else 2.dp,
            color = accent ?: MaterialTheme.colorScheme.outlineVariant
        )
    }
}

@Composable
internal fun InlineInput(
    label: String, value: String, enabled: Boolean, onChange: (String) -> Unit,
    modifier: Modifier, singleLine: Boolean = false, keyboardActions: KeyboardActions = KeyboardActions.Default,
    style: TextStyle = EntryText.Value, placeholder: String? = null
) {
    BasicTextField(
        value, onChange, modifier.padding(vertical = 8.dp).semantics { contentDescription = label },
        enabled = enabled, singleLine = singleLine, maxLines = if (singleLine) 1 else 6,
        textStyle = style.copy(color = MaterialTheme.colorScheme.onSurface),
        cursorBrush = SolidColor(MaterialTheme.colorScheme.onSurface),
        keyboardOptions = KeyboardOptions(imeAction = if (singleLine) ImeAction.Done else ImeAction.Default),
        keyboardActions = keyboardActions,
        decorationBox = { field ->
            Box(Modifier.fillMaxWidth()) {
                if (value.isEmpty() && placeholder != null) {
                    Text(placeholder, style = style, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                field()
            }
        }
    )
}

@Composable
private fun TagPill(
    label: String, enabled: Boolean, description: String? = null,
    showAddIcon: Boolean = false, onClick: () -> Unit
) {
    val colors = MaterialTheme.colorScheme
    Row(
        Modifier.widthIn(max = 160.dp).heightIn(min = 34.dp).clip(RoundedCornerShape(16.dp))
            .background(colors.surfaceVariant)
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .semantics {
                val label = if (showAddIcon) "태그 추가" else description
                if (label != null) contentDescription = label
            }.padding(horizontal = 10.dp, vertical = 5.dp),
        horizontalArrangement = Arrangement.spacedBy(4.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        if (showAddIcon) LineIcon(Glyph.Add, colors.onSurface, 16)
        Text(label, style = EntryText.Tag, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
private fun TradeKindSelector(current: TradeKind, enabled: Boolean, detail: Boolean, onSelect: (TradeKind) -> Unit) {
    val colors = MaterialTheme.colorScheme
    Row(
        Modifier.fillMaxWidth().padding(horizontal = EntryGutter, vertical = 8.dp)
            .height(IntrinsicSize.Min).selectableGroup(),
        horizontalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        for (kind in listOf(TradeKind.INCOME, TradeKind.EXPENSE, TradeKind.TRANSFER)) {
            val selected = kind == current
            val accent = kind.tint(colors)
            val fill by animateColorAsState(
                if (!selected) colors.surfaceVariant else if (detail) colors.surface else accent.copy(alpha = 0.12f),
                tween(140), label = "유형 배경"
            )
            val border by animateColorAsState(
                if (selected) accent else colors.outline, tween(140), label = "유형 테두리"
            )
            Surface(
                Modifier.weight(1f).heightIn(min = 36.dp).fillMaxHeight(),
                color = fill, shape = SelectorShape, border = BorderStroke(MoneyNoteDesign.ControlBorderWidth, border)
            ) {
                Box(
                    Modifier.fillMaxSize().selectable(selected, enabled = enabled, role = Role.Tab) {
                        if (!selected) onSelect(kind)
                    }.padding(horizontal = 4.dp, vertical = 4.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Text(kind.label, textAlign = TextAlign.Center,
                        color = if (selected) accent else if (detail) colors.onSurfaceVariant else colors.onSurface,
                        style = EntryText.Button)
                }
            }
        }
    }
}

@Composable
internal fun ConfirmAction(
    title: String, description: String, onDismiss: () -> Unit, actionLabel: String, onConfirm: () -> Unit
) {
    AlertDialog(
        onDismissRequest = onDismiss, title = { Text(title) }, text = { Text(description) },
        confirmButton = { TextButton(onClick = onConfirm) { Text(actionLabel) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("취소") } }
    )
}

@Composable
internal fun PanelEmpty() {
    com.heforgor.moneynote.ui.EmptyState(Modifier.fillMaxWidth().padding(18.dp))
}

private fun RequiredTradeField.toPanel(): Panel = when (this) {
    RequiredTradeField.AMOUNT -> Panel.AMOUNT
    RequiredTradeField.CATEGORY -> Panel.CATEGORY
    RequiredTradeField.ASSET -> Panel.ASSET
    RequiredTradeField.DESTINATION -> Panel.DESTINATION
}

internal fun TradeKind.amountTint(colors: ColorScheme): Color =
    if (this == TradeKind.EXPENSE) colors.onPrimaryContainer else tint(colors)

internal fun TradeKind.tint(colors: ColorScheme): Color = when (this) {
    TradeKind.INCOME -> colors.secondary
    TradeKind.EXPENSE -> colors.primary
    TradeKind.TRANSFER -> colors.onSurfaceVariant
}
