package com.heforgor.moneynote.ledger

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import com.heforgor.moneynote.ui.Glyph
import com.heforgor.moneynote.ui.LineIcon
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Locale

private val memoDateFormat = DateTimeFormatter.ofPattern("MM.dd (E)", Locale.KOREAN)

internal fun memoSurface(color: MemoColor, theme: ColorScheme): Color {
    val dark = theme.surface.luminance() < 0.5f
    return when (color) {
        MemoColor.DEFAULT -> theme.surface
        MemoColor.ROSE -> if (dark) Color(0xFF3C2B32) else Color(0xFFFFF0F3)
        MemoColor.SAND -> if (dark) Color(0xFF3B3327) else Color(0xFFFFF5DF)
        MemoColor.MINT -> if (dark) Color(0xFF293931) else Color(0xFFECF7ED)
        MemoColor.BLUE -> if (dark) Color(0xFF293342) else Color(0xFFECF3FD)
    }
}

@Composable
internal fun DayMemoEditor(model: LedgerModel, memo: DayMemo) {
    val colors = MaterialTheme.colorScheme
    val date = LocalDate.ofEpochDay(memo.day)
    var chooseDate by rememberSaveable { mutableStateOf(false) }
    var chooseColor by rememberSaveable { mutableStateOf(false) }
    var confirmDelete by rememberSaveable { mutableStateOf(false) }
    val keyboard = LocalSoftwareKeyboardController.current
    val focus = LocalFocusManager.current
    val imeVisible = WindowInsets.ime.getBottom(LocalDensity.current) > 0
    val titleFocus = remember { FocusRequester() }
    val bodyFocus = remember { FocusRequester() }

    fun hideKeyboard() {
        focus.clearFocus()
        keyboard?.hide()
    }

    fun leave() {
        if (imeVisible) hideKeyboard() else model.endMemo()
    }

    BackHandler(enabled = !imeVisible) { leave() }
    LaunchedEffect(memo.id) {
        withFrameNanos {}
        titleFocus.requestFocus()
        keyboard?.show()
    }

    Column(Modifier.fillMaxSize().background(memoSurface(memo.color, colors))) {
        EditorBar("메모", onBack = ::leave, titleStyle = EntryText.Title) {
            EditorIcon("메모 배경색", Glyph.MemoPalette, !model.busy) {
                hideKeyboard()
                chooseColor = true
            }
            IconButton(
                onClick = { model.changeMemo { it.copy(pinned = !it.pinned) } }, enabled = !model.busy,
                modifier = Modifier.semantics {
                    contentDescription = if (memo.pinned) "고정 해제" else "메모 고정"
                    selected = memo.pinned
                }
            ) { LineIcon(Glyph.MemoPin, if (memo.pinned) colors.primary else colors.onSurfaceVariant) }
            if (model.editingSavedMemo) {
                EditorIcon("메모 삭제", Glyph.Delete, !model.busy) {
                    hideKeyboard()
                    confirmDelete = true
                }
            }
        }
        LedgerError(model)
        Column(
            Modifier.fillMaxWidth().weight(1f).verticalScroll(rememberScrollState())
                .padding(horizontal = EntryGutter, vertical = 18.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            OutlinedButton(
                border = androidx.compose.foundation.BorderStroke(
                    com.heforgor.moneynote.ui.theme.MoneyNoteDesign.ControlBorderWidth, colors.outline
                ),
                onClick = { hideKeyboard(); chooseDate = true }, enabled = !model.busy,
                shape = MaterialTheme.shapes.small, contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp),
                colors = ButtonDefaults.outlinedButtonColors(contentColor = colors.onSurfaceVariant)
            ) { Text(date.format(memoDateFormat), style = EntryText.Label) }
            MemoInput(
                memo.title, { value -> if (value.length <= 300) model.changeMemo { it.copy(title = value) } },
                "제목", EntryText.Title, !model.busy, Modifier.fillMaxWidth().focusRequester(titleFocus),
                singleLine = true, keyboardActions = KeyboardActions(onNext = { bodyFocus.requestFocus() })
            )
            MemoInput(
                memo.body, { value -> if (value.length <= 30_000) model.changeMemo { it.copy(body = value) } },
                "메모", EntryText.Label, !model.busy,
                Modifier.fillMaxWidth().heightIn(min = 140.dp).focusRequester(bodyFocus)
            )
        }
    }
    if (chooseDate) TradeDateDialog(date, { chooseDate = false }) {
        model.changeMemo { memo -> memo.copy(day = it.toEpochDay()) }
        chooseDate = false
    }
    if (chooseColor) {
        val labels = listOf("기본", "로즈", "모래색", "민트", "파란색")
        AlertDialog(
            onDismissRequest = { chooseColor = false }, title = { Text("메모 배경색") }, shape = LedgerShape,
            text = {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    MemoColor.entries.forEachIndexed { index, item ->
                        val chosen = memo.color == item
                        Box(
                            Modifier.weight(1f).padding(3.dp).aspectRatio(1f).clip(CircleShape)
                                .background(memoSurface(item, colors))
                                .border(if (chosen) 2.dp else 1.dp,
                                    if (chosen) colors.primary else colors.outlineVariant, CircleShape)
                                .clickable(role = Role.Button) {
                                    model.changeMemo { it.copy(color = item) }
                                    chooseColor = false
                                }.semantics { contentDescription = labels[index]; selected = chosen }
                        )
                    }
                }
            },
            confirmButton = { TextButton(onClick = { chooseColor = false }) { Text("닫기") } }
        )
    }
    if (confirmDelete) ConfirmAction("메모를 삭제할까요?", "선택한 날짜 메모를 삭제합니다.",
        { confirmDelete = false }, "삭제") {
        confirmDelete = false
        model.deleteMemo()
    }
}

@Composable
private fun MemoInput(
    value: String, onChange: (String) -> Unit, label: String, style: TextStyle, enabled: Boolean,
    modifier: Modifier, singleLine: Boolean = false, keyboardActions: KeyboardActions = KeyboardActions.Default
) {
    val colors = MaterialTheme.colorScheme
    BasicTextField(
        value, onChange, modifier.semantics { contentDescription = label },
        enabled = enabled, singleLine = singleLine,
        textStyle = style.copy(color = colors.onSurface), cursorBrush = SolidColor(colors.primary),
        keyboardOptions = KeyboardOptions(imeAction = if (singleLine) ImeAction.Next else ImeAction.Default),
        keyboardActions = keyboardActions,
        decorationBox = { field ->
            Box(Modifier.fillMaxWidth().padding(vertical = 5.dp)) {
                if (value.isEmpty()) Text(label, color = colors.onSurfaceVariant, style = style)
                field()
            }
        }
    )
}
