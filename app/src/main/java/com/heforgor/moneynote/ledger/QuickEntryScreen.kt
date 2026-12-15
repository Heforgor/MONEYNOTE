package com.heforgor.moneynote.ledger

import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.ui.semantics.Role
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.sp
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogWindowProvider
import com.heforgor.moneynote.ui.Glyph
import com.heforgor.moneynote.ui.LineIcon
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Locale

private val quickDayFormat = DateTimeFormatter.ofPattern("MM.dd", Locale.KOREAN)
private val quickSheetShape = RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp)

internal fun unclassifiedColor(colors: ColorScheme): Color =
    if (colors.surface.luminance() < 0.5f) Color(0xFFE1AA73) else Color(0xFF9A5C29)

@Composable
internal fun QuickEntryScreen(model: LedgerModel, active: Boolean, onSaved: (LocalDate) -> Unit) {
    val colors = MaterialTheme.colorScheme
    val dark = colors.surface.luminance() < 0.5f
    val imeVisible = WindowInsets.ime.getBottom(LocalDensity.current) > 0
    val keyboard = LocalSoftwareKeyboardController.current
    val focusRequester = remember { FocusRequester() }
    var confirmClose by rememberSaveable { mutableStateOf(false) }
    val canInteract = active && !model.busy
    val entries = model.quickDrafts
    val listState = rememberLazyListState()
    var previousCount by remember { mutableIntStateOf(entries.size) }

    fun requestClose() {
        if (!canInteract) return
        if (entries.isNotEmpty() || model.quickText.isNotBlank()) {
            keyboard?.hide()
            confirmClose = true
        } else model.closeQuick()
    }

    LaunchedEffect(active) {
        if (active) {
            withFrameNanos {}
            focusRequester.requestFocus()
            keyboard?.show()
        }
    }
    LaunchedEffect(entries.size) {
        if (entries.size > previousCount) listState.scrollToItem(entries.lastIndex)
        previousCount = entries.size
    }
    BackHandler(active && !imeVisible) { requestClose() }

    Surface(
        modifier = Modifier.fillMaxSize()
            // A blank part of the panel also covers the ledger beneath it.
            .pointerInput(Unit) { awaitPointerEventScope { while (true) awaitPointerEvent() } }
            .windowInsetsPadding(WindowInsets.safeDrawing),
        shape = quickSheetShape, color = if (dark) colors.surface else Color.White,
        border = BorderStroke(1.dp, colors.outlineVariant)
    ) {
        Column(Modifier.fillMaxSize()) {
            QuickHandle(canInteract, ::requestClose)
            Row(
                Modifier.fillMaxWidth().padding(start = EntryGutter, end = 4.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text("간편 입력", Modifier.weight(1f), style = EntryText.Title)
                EditorIcon("간편 입력 닫기", Glyph.Close, canInteract) { requestClose() }
            }
            LedgerError(model)

            if (entries.isEmpty()) {
                Box(Modifier.fillMaxWidth().weight(1f).padding(EntryGutter), contentAlignment = Alignment.Center) {
                    Text(
                        "내용을 입력하면 자동으로 항목이 생성됩니다.",
                        color = colors.onSurfaceVariant, textAlign = TextAlign.Center,
                        style = MaterialTheme.typography.bodyMedium
                    )
                }
            } else {
                LazyColumn(
                    modifier = Modifier.fillMaxWidth().weight(1f),
                    state = listState,
                    contentPadding = PaddingValues(start = EntryGutter, top = 18.dp, end = EntryGutter, bottom = 8.dp),
                    verticalArrangement = Arrangement.spacedBy(11.dp)
                ) {
                    items(entries, key = { it.id }) { entry ->
                        QuickDraftItem(
                            entry, model.snapshot, canInteract,
                            Modifier.animateItem(fadeInSpec = tween(150), fadeOutSpec = tween(140)),
                            onOpen = {
                                keyboard?.hide()
                                model.editQuick(entry.id)
                            },
                            onRemove = { model.removeQuick(entry.id) }
                        )
                    }
                }
                Button(
                    onClick = {
                        keyboard?.hide()
                        model.saveQuickBatch { onSaved(it.day) }
                    },
                    enabled = canInteract,
                    modifier = Modifier.align(Alignment.CenterHorizontally).fillMaxWidth(0.84f)
                        .padding(top = 4.dp, bottom = 16.dp).height(50.dp),
                    shape = LedgerShape,
                    colors = ButtonDefaults.buttonColors(containerColor = colors.primary, contentColor = Color.White)
                ) { Text("저장(${entries.size})", style = EntryText.Button) }
            }

            Row(
                Modifier.fillMaxWidth().padding(start = EntryGutter, end = EntryGutter, bottom = 6.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                val canSend = canInteract && model.quickText.isNotBlank()
                BasicTextField(
                    value = model.quickText, onValueChange = model::changeQuickText,
                    modifier = Modifier.weight(1f).height(48.dp).focusRequester(focusRequester)
                        .background(if (dark) colors.surfaceVariant else Color(0xFFF0EFF2), LedgerShape)
                        .semantics { contentDescription = "간편 입력 내용과 금액" },
                    enabled = active, readOnly = model.busy, singleLine = true,
                    textStyle = EntryText.Label.copy(color = colors.onSurface),
                    cursorBrush = SolidColor(colors.onSurface),
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                    keyboardActions = KeyboardActions(onSend = { if (canSend) model.addQuickDraft() }),
                    decorationBox = { field ->
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            EditorIcon("영수증 인식 · 준비 중", Glyph.Camera, enabled = false) {}
                            Box(Modifier.weight(1f).padding(end = 10.dp)) {
                                if (model.quickText.isEmpty()) {
                                    Text("커피 4,000원", color = colors.onSurfaceVariant, style = EntryText.Label)
                                }
                                field()
                            }
                        }
                    }
                )
                FilledIconButton(
                    onClick = model::addQuickDraft, enabled = canSend,
                    modifier = Modifier.size(48.dp).semantics { contentDescription = "임시 거래 추가" },
                    colors = IconButtonDefaults.filledIconButtonColors(
                        containerColor = colors.primary, contentColor = Color.White
                    ),
                    shape = LedgerShape
                ) {
                    LineIcon(Glyph.Send, if (canSend) Color.White else colors.onSurfaceVariant, 23)
                }
            }
        }
    }
    if (confirmClose && active) {
        QuickExitDialog(onDismiss = { confirmClose = false }) {
            confirmClose = false
            model.closeQuick()
        }
    }
}

@Composable
private fun QuickExitDialog(onDismiss: () -> Unit, onExit: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    Dialog(onDismissRequest = onDismiss) {
        val window = (LocalView.current.parent as? DialogWindowProvider)?.window
        SideEffect { window?.setDimAmount(0.22f) }
        Surface(
            Modifier.fillMaxWidth(), shape = RoundedCornerShape(9.dp),
            color = colors.surface, tonalElevation = 0.dp
        ) {
            Column {
                Text(
                    "간편 입력 화면을 벗어나면 작성중이던 정보가 사라집니다.",
                    Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 22.dp),
                    style = EntryText.Label, color = colors.onSurface, textAlign = TextAlign.Center
                )
                HorizontalDivider(color = colors.outlineVariant)
                Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min), verticalAlignment = Alignment.CenterVertically) {
                    TextButton(onClick = onDismiss, modifier = Modifier.weight(1f),
                        colors = ButtonDefaults.textButtonColors(contentColor = colors.onSurface)) { Text("취소") }
                    VerticalDivider(Modifier.height(20.dp), color = colors.outlineVariant)
                    TextButton(onClick = onExit, modifier = Modifier.weight(1f),
                        colors = ButtonDefaults.textButtonColors(contentColor = colors.primary)) { Text("나가기") }
                }
            }
        }
    }
}

@Composable
private fun QuickHandle(enabled: Boolean, onDismiss: () -> Unit) {
    val close by rememberUpdatedState(onDismiss)
    Box(
        Modifier.fillMaxWidth().height(22.dp).pointerInput(enabled) {
            if (enabled) {
                var distance = 0f
                detectVerticalDragGestures(
                    onDragStart = { distance = 0f },
                    onDragEnd = { if (distance >= 56.dp.toPx()) close() }
                ) { change, dy ->
                    change.consume()
                    distance += dy
                }
            }
        },
        contentAlignment = Alignment.Center
    ) {
        Box(
            Modifier.size(width = 60.dp, height = 4.dp)
                .background(MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(2.dp))
        )
    }
}

@Composable
private fun QuickDraftItem(
    entry: TradeDraft, snapshot: LedgerSnapshot, enabled: Boolean, modifier: Modifier,
    onOpen: () -> Unit, onRemove: () -> Unit
) {
    val colors = MaterialTheme.colorScheme
    val category = snapshot.categories.firstOrNull { it.id == entry.categoryId && it.kind == entry.kind }
        ?.takeIf { item -> item.selectable(snapshot.categories.firstOrNull { it.id == item.parentId }) }
    val source = snapshot.assets.firstOrNull { it.id == entry.assetId && it.active }?.name
    val target = snapshot.assets.firstOrNull { it.id == entry.destinationId && it.active }?.name
    val dark = colors.surface.luminance() < 0.5f
    val cardColor = if (dark) colors.surfaceVariant else Color(0xFFF5F4F7)
    val dateColor = if (dark) colors.onSurface else Color(0xFF45474D)
    val muted = if (dark) colors.onSurfaceVariant else Color(0xFF777981)
    val description = buildAnnotatedString {
        if (entry.kind == TradeKind.TRANSFER) {
            withStyle(SpanStyle(color = if (source == null) muted else colors.onSurface)) {
                append(source ?: "출금 미분류")
            }
            append(" → ")
            withStyle(SpanStyle(color = if (target == null) muted else colors.onSurface)) {
                append(target ?: "입금 미분류")
            }
        } else {
            append(category?.let { "${it.icon} ${it.name}" } ?: "분류 미분류")
            append(" · ")
            withStyle(SpanStyle(color = if (source == null) muted else colors.onSurface)) {
                append(source ?: "자산 미분류")
            }
        }
    }

    Surface(modifier.fillMaxWidth(), shape = LedgerShape, color = cardColor) {
        Row(
            Modifier.fillMaxWidth().heightIn(min = 66.dp)
                .clickable(enabled = enabled, role = Role.Button, onClick = onOpen)
                .padding(horizontal = 16.dp, vertical = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(14.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(entry.day.format(quickDayFormat), color = dateColor, style = EntryText.Value)
            Column(Modifier.weight(1f)) {
                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        entry.title.ifBlank { entry.kind.label },
                        Modifier.weight(1f).alignByBaseline(), maxLines = 1, overflow = TextOverflow.Ellipsis,
                        style = EntryText.Value
                    )
                    Text(
                        "${formatMoney(entry.amount.toLongOrNull() ?: 0L)}원",
                        Modifier.widthIn(max = 130.dp).alignByBaseline(), color = entry.kind.tint(colors),
                        textAlign = TextAlign.End,
                        style = EntryText.Value.copy(fontSize = 20.sp, lineHeight = 24.sp)
                    )
                    IconButton(
                        onClick = onRemove, enabled = enabled,
                        modifier = Modifier.size(30.dp).semantics { contentDescription = "임시 항목 삭제" }
                    ) {
                        LineIcon(Glyph.Close, colors.onSurfaceVariant, 22)
                    }
                }
                Text(
                    description, maxLines = 1, overflow = TextOverflow.Ellipsis,
                    color = colors.onSurface, style = EntryText.Label.copy(lineHeight = 20.sp)
                )
            }
        }
    }
}
