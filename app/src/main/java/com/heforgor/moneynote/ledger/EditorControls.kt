package com.heforgor.moneynote.ledger

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.*
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import com.heforgor.moneynote.ui.LineIcon
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.selection.selectable
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.Dp
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.text.TextStyle
import com.heforgor.moneynote.ui.theme.MoneyNoteDesign
import com.heforgor.moneynote.ui.theme.MoneyNoteText
import com.heforgor.moneynote.ui.theme.Typography as MoneyNoteTypography
import com.heforgor.moneynote.ui.Glyph
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneOffset
import android.content.res.Configuration
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import java.time.format.DateTimeFormatter
import java.util.Locale

internal val EntryGutter = MoneyNoteDesign.ScreenGutter

internal object EntryText {
    val Title = MoneyNoteText.ScreenTitle
    val Button = MoneyNoteText.Button
    val Label = MoneyNoteText.Body
    val Value = MoneyNoteText.InputValue
    val Tag = MoneyNoteText.Supporting
    val Auxiliary = MoneyNoteTypography.labelSmall
}

internal val LedgerShape = RoundedCornerShape(12.dp)
private val KeyShape = RoundedCornerShape(7.dp)
private val dayFormat = DateTimeFormatter.ofPattern("yyyy년 M월 d일 (E)", Locale.KOREAN)
private val clockFormat = DateTimeFormatter.ofPattern("a h:mm", Locale.KOREAN)
internal fun LocalDate.displayDate(): String = format(dayFormat)
internal fun LocalTime.displayTime(): String = format(clockFormat)

@Composable
internal fun EditorBar(
    title: String, onBack: () -> Unit, titleStyle: TextStyle = MaterialTheme.typography.titleMedium,
    actions: @Composable RowScope.() -> Unit = {}
) {
    Surface(color = MaterialTheme.colorScheme.surface) {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 6.dp).heightIn(min = MoneyNoteDesign.ControlMinHeight),
            verticalAlignment = Alignment.CenterVertically
        ) {
            EditorIcon("뒤로가기", Glyph.Left, onClick = onBack)
            androidx.compose.animation.Crossfade(
                title, modifier = Modifier.weight(1f), animationSpec = androidx.compose.animation.core.tween(150), label = "화면 제목"
            ) { Text(it, style = titleStyle) }
            actions()
        }
    }
}

@Composable
internal fun InputPanel(
    title: String, onClose: () -> Unit, onEdit: (() -> Unit)? = null,
    headerActions: @Composable RowScope.() -> Unit = {},
    scrollContent: Boolean = true,
    content: @Composable ColumnScope.() -> Unit
) {
    val darkSurface = MaterialTheme.colorScheme.surface.luminance() < 0.5f
    val headerColor = if (darkSurface) Color(0xFF35363D) else Color(0xFF42444C)
    Column {
        Row(
            Modifier.fillMaxWidth().heightIn(min = MoneyNoteDesign.ControlMinHeight).background(headerColor).padding(start = EntryGutter),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                title, Modifier.weight(1f), color = Color.White,
                style = EntryText.Title.copy(fontSize = 18.sp, lineHeight = 24.sp)
            )
            headerActions()
            if (onEdit != null) PanelHeaderIcon("관리", Glyph.Edit, onEdit)
            PanelHeaderIcon("닫기", Glyph.Close, onClose)
        }
        PanelDivider()
        Column(
            Modifier.fillMaxWidth().weight(1f, fill = false)
                .then(if (scrollContent) Modifier.verticalScroll(rememberScrollState()) else Modifier),
            content = content
        )
    }
}

@Composable
private fun PanelHeaderIcon(label: String, glyph: Glyph, onClick: () -> Unit) {
    IconButton(
        onClick = onClick,
        modifier = Modifier.semantics { contentDescription = label },
        colors = IconButtonDefaults.iconButtonColors(contentColor = Color.White)
    ) {
        LineIcon(glyph, Color.White, 23)
    }
}

@Composable
internal fun ChoiceGrid(
    items: List<Pair<String, String>>, isAsset: Boolean, selectedIndex: Int, onPick: (Int) -> Unit
) {
    val colors = MaterialTheme.colorScheme
    Column {
        items.chunked(4).forEachIndexed { rowIndex, row ->
            if (rowIndex > 0) PanelDivider()
            PanelGridRow(4, 62.dp) { column ->
                val item = row.getOrNull(column) ?: return@PanelGridRow
                val index = rowIndex * 4 + column
                val selected = index == selectedIndex
                val fill by animateColorAsState(
                    if (selected) colors.primaryContainer else colors.surface,
                    tween(MoneyNoteDesign.SelectionDurationMillis), label = "선택 셀"
                )
                Row(
                    Modifier.fillMaxSize().background(fill)
                        .selectable(selected, role = Role.Button) { onPick(index) }
                        .padding(horizontal = 3.dp, vertical = 4.dp),
                    horizontalArrangement = Arrangement.spacedBy(3.dp, Alignment.CenterHorizontally),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    if (!isAsset) Text(item.first, style = EntryText.Label)
                    Text(
                        item.second, textAlign = TextAlign.Center, style = EntryText.Label, maxLines = 2,
                        overflow = TextOverflow.Ellipsis, color = colors.onSurface
                    )
                }
            }
        }
    }
}

@Composable
private fun PanelDivider() {
    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
}

@Composable
private fun PanelGridRow(columns: Int, minHeight: Dp, content: @Composable BoxScope.(Int) -> Unit) {
    Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min)) {
        repeat(columns) { column ->
            if (column > 0) VerticalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            Box(
                Modifier.weight(1f).heightIn(min = minHeight).fillMaxHeight(),
                contentAlignment = Alignment.Center
            ) { content(column) }
        }
    }
}

private val amountRows = listOf(
    listOf("1", "2", "3", "⌫"),
    listOf("4", "5", "6", "−"),
    listOf("7", "8", "9", "계산기"),
    listOf("", "0", "", "완료")
)

private val calculatorRows = listOf(
    listOf("7", "8", "9", "÷"),
    listOf("4", "5", "6", "×"),
    listOf("1", "2", "3", "−"),
    listOf("⌫", "0", "+", "완료")
)

@Composable
internal fun AmountPad(
    amount: String,
    onAmount: ((String) -> String) -> Unit,
    onFinish: () -> Unit
) {
    var calculator by rememberSaveable { mutableStateOf(false) }
    var expression by rememberSaveable { mutableStateOf("") }
    var error by rememberSaveable { mutableStateOf(false) }
    val colors = MaterialTheme.colorScheme

    fun applyCalculation(then: () -> Unit) {
        val result = calculate(expression)
        if (result == null) error = true else {
            onAmount { result.toString() }
            expression = result.toString()
            error = false
            then()
        }
    }

    InputPanel("금액", onClose = onFinish, headerActions = {
        if (calculator) PanelHeaderIcon("숫자 키패드", Glyph.Calculator) { calculator = false }
    }) {
        if (calculator) {
            Row(Modifier.fillMaxWidth().padding(start = EntryGutter), verticalAlignment = Alignment.CenterVertically) {
                Text(expression.ifEmpty { "0" }, Modifier.weight(1f),
                    textAlign = TextAlign.End, style = EntryText.Value)
                TextButton(onClick = { applyCalculation {} }) { Text("=", style = EntryText.Value) }
            }
            if (error) Text(
                "수식과 금액 범위를 확인하세요. 0으로 나눌 수 없습니다.",
                Modifier.padding(horizontal = EntryGutter), color = colors.error,
                style = MaterialTheme.typography.labelMedium
            )
            PanelDivider()
        }
        val rows = if (calculator) calculatorRows else amountRows
        rows.forEachIndexed { index, row ->
            if (index > 0) PanelDivider()
            PanelGridRow(4, 62.dp) { column ->
                val key = row[column]
                if (key.isEmpty()) {
                    Spacer(Modifier.fillMaxSize().background(colors.surfaceVariant))
                } else {
                    val done = key == "완료"
                    val label = when (key) {
                        "⌫" -> "한 자리 삭제"
                        "−" -> "빼기"
                        else -> key
                    }
                    Box(
                        Modifier.fillMaxSize().background(if (done) colors.primary else colors.surface)
                            .clickable(role = Role.Button, onClickLabel = label) {
                                error = false
                                when {
                                    done -> {
                                        if (calculator && expression.isNotBlank()) applyCalculation(onFinish)
                                        else onFinish()
                                    }
                                    key == "계산기" -> {
                                        expression = amount
                                        calculator = true
                                    }
                                    key == "⌫" -> {
                                        if (calculator) expression = expression.dropLast(1)
                                        else onAmount { it.dropLast(1) }
                                    }
                                    key == "−" && !calculator -> {
                                        expression = amount.ifEmpty { "0" } + "−"
                                        calculator = true
                                    }
                                    !calculator -> onAmount { appendDigit(it, key) }
                                    expression.length < 100 -> expression += key
                                }
                            }.semantics {
                                if (key == "⌫" || key == "−" || key == "계산기") contentDescription = label
                            }.padding(4.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        when (key) {
                            "⌫" -> LineIcon(Glyph.Backspace, colors.onSurface, 24)
                            "계산기" -> LineIcon(Glyph.Calculator, colors.onSurface, 24)
                            else -> Text(
                                key, textAlign = TextAlign.Center,
                                color = if (done) Color.White else colors.onSurface,
                                style = if (done) EntryText.Title.copy(fontSize = 18.sp)
                                    else EntryText.Title.copy(fontSize = 24.sp, lineHeight = 28.sp)
                            )
                        }
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun TradeDateDialog(
    day: LocalDate, onDismiss: () -> Unit, minimum: LocalDate? = null, maximum: LocalDate? = null,
    onConfirm: (LocalDate) -> Unit
) {
    val context = LocalContext.current
    val configuration = LocalConfiguration.current
    val koreanContext = remember(context, configuration) {
        context.createConfigurationContext(Configuration(configuration).apply { setLocale(Locale.KOREA) })
    }
    CompositionLocalProvider(
        LocalContext provides koreanContext,
        LocalConfiguration provides koreanContext.resources.configuration
    ) {
        KoreanDatePicker(day, onDismiss, minimum, maximum, onConfirm)
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun KoreanDatePicker(
    day: LocalDate, onDismiss: () -> Unit, minimum: LocalDate?, maximum: LocalDate?,
    onConfirm: (LocalDate) -> Unit
) {
    val bounds = remember(minimum, maximum) {
        object : SelectableDates {
            override fun isSelectableDate(utcTimeMillis: Long): Boolean {
                val date = Instant.ofEpochMilli(utcTimeMillis).atZone(ZoneOffset.UTC).toLocalDate()
                return (minimum == null || date >= minimum) && (maximum == null || date <= maximum)
            }
        }
    }
    val state = rememberDatePickerState(
        initialSelectedDateMillis = day.atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli(),
        yearRange = minOf(1900, day.year)..maxOf(2200, day.year),
        selectableDates = bounds
    )
    DatePickerDialog(
        onDismissRequest = onDismiss,
        shape = LedgerShape,
        confirmButton = {
            TextButton(enabled = state.selectedDateMillis != null, onClick = {
                state.selectedDateMillis?.let {
                    onConfirm(Instant.ofEpochMilli(it).atZone(ZoneOffset.UTC).toLocalDate())
                }
            }) { Text("확인") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("취소") } }
    ) {
        DatePicker(
            state, showModeToggle = false, modifier = Modifier.verticalScroll(rememberScrollState()),
            title = { Text("날짜 선택", Modifier.padding(start = 24.dp, top = 16.dp)) },
            headline = {
                val chosen = state.selectedDateMillis?.let {
                    Instant.ofEpochMilli(it).atZone(ZoneOffset.UTC).toLocalDate().displayDate()
                }
                Text(chosen.orEmpty(), Modifier.padding(horizontal = 24.dp, vertical = 8.dp),
                    style = MaterialTheme.typography.titleLarge)
            }
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun TradeTimeDialog(time: LocalTime, onDismiss: () -> Unit, onConfirm: (LocalTime) -> Unit) {
    val state = rememberTimePickerState(time.hour, time.minute, is24Hour = false)
    var keyboard by rememberSaveable { mutableStateOf(false) }
    var hourText by rememberSaveable { mutableStateOf("") }
    var minuteText by rememberSaveable { mutableStateOf("") }
    var afternoon by rememberSaveable { mutableStateOf(false) }
    val hour = hourText.toIntOrNull()?.takeIf { it in 1..12 }
    val minute = minuteText.toIntOrNull()?.takeIf { it in 0..59 }
    val directTime = if (hour != null && minute != null) {
        LocalTime.of(hour % 12 + if (afternoon) 12 else 0, minute)
    } else null

    AlertDialog(
        onDismissRequest = onDismiss,
        shape = LedgerShape,
        title = { Text("시간 선택") },
        text = {
            Column(
                Modifier.verticalScroll(rememberScrollState()),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                if (keyboard) {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        ClockNumber("시", hourText, { hourText = it }, Modifier.weight(1f))
                        ClockNumber("분", minuteText, { minuteText = it }, Modifier.weight(1f))
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        FilterChip(selected = !afternoon, onClick = { afternoon = false }, label = { Text("오전") })
                        FilterChip(selected = afternoon, onClick = { afternoon = true }, label = { Text("오후") })
                    }
                } else {
                    TimePicker(state)
                }
                TextButton(enabled = !keyboard || directTime != null, onClick = {
                    if (keyboard) {
                        directTime?.let { state.hour = it.hour; state.minute = it.minute }
                    } else {
                        hourText = ((state.hour + 11) % 12 + 1).toString()
                        minuteText = state.minute.toString().padStart(2, '0')
                        afternoon = state.hour >= 12
                    }
                    keyboard = !keyboard
                }) { Text(if (keyboard) "시계로 선택" else "숫자로 입력") }
            }
        },
        confirmButton = {
            TextButton(enabled = !keyboard || directTime != null, onClick = {
                val timeToSave = if (keyboard) directTime else LocalTime.of(state.hour, state.minute)
                timeToSave?.let(onConfirm)
            }) { Text("확인") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("취소") } }
    )
}

@Composable
private fun ClockNumber(label: String, value: String, onChange: (String) -> Unit, modifier: Modifier) {
    OutlinedTextField(value, { if (it.length <= 2 && it.all { ch -> ch in '0'..'9' }) onChange(it) },
        modifier, label = { Text(label) }, singleLine = true, shape = KeyShape,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number))
}
