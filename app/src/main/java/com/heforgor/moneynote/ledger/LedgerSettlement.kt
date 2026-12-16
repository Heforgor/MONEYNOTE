package com.heforgor.moneynote.ledger

import android.content.ActivityNotFoundException
import androidx.compose.animation.*
import androidx.compose.animation.core.MutableTransitionState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import com.heforgor.moneynote.ui.theme.MoneyNoteText
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import com.heforgor.moneynote.ui.Glyph
import com.heforgor.moneynote.ui.LineIcon
import java.time.LocalDate
import java.time.YearMonth
import java.time.format.DateTimeFormatter
import java.util.Locale

private val settlementDate = DateTimeFormatter.ofPattern("yy.M.d", Locale.KOREAN)

@Composable
internal fun LedgerSettlement(month: YearMonth, model: LedgerModel?, modifier: Modifier, onBudget: () -> Unit) {
    val context = LocalContext.current
    val colors = MaterialTheme.colorScheme
    val snapshot = model?.snapshot ?: LedgerSnapshot()
    val canAct = model?.ready == true && !model.busy
    var export by rememberSaveable { mutableStateOf(false) }
    val active = remember { mutableStateOf(true) }
    DisposableEffect(Unit) { onDispose { active.value = false } }

    LedgerPeriodTransition(month, modifier.fillMaxWidth()) { shown ->
        val range = monthRange(shown)
        val entries = remember(shown, snapshot.trades) { snapshot.trades.filter { it.day in range } }
        val previous = remember(shown, snapshot.trades) {
            val previousRange = monthRange(shown.minusMonths(1))
            snapshot.trades.filter { it.day in previousRange }
        }
        val usages = remember(snapshot.budgets, snapshot.categories, entries) {
            budgetUsage(snapshot.budgets, snapshot.categories, entries)
        }
        val assets = remember(entries, previous, snapshot.assets) { assetSettlement(entries, previous, snapshot.assets) }
        val today = LocalDate.now()

        LazyColumn(
            Modifier.fillMaxSize().background(colors.surface),
            contentPadding = PaddingValues(bottom = 8.dp)
        ) {
            item {
                SettlementHeader(Glyph.Budget, "예산") {
                    TextButton(onClick = onBudget, enabled = canAct, shape = LedgerShape,
                        colors = ButtonDefaults.textButtonColors(containerColor = colors.surfaceVariant, contentColor = colors.onSurface)
                    ) {
                        Text("예산설정", style = MoneyNoteText.Supporting)
                        LineIcon(Glyph.Right, colors.onSurface, 18)
                    }
                }
            }
            itemsIndexed(usages, key = { _, usage -> usage.budget.id }) { index, usage ->
                BudgetUsageRow(usage, budgetName(usage.budget, snapshot.categories),
                    today.takeIf { YearMonth.from(it) == shown }, index == 0, index > 0, Modifier.animateItem())
            }
            item {
                Spacer(Modifier.height(8.dp))
                SettlementHeader(Glyph.Coins, "자산") {
                    Text("${range.first.format(settlementDate)} ~ ${range.last.format(settlementDate)}",
                        Modifier.padding(end = 12.dp), color = colors.onSurfaceVariant,
                        style = MoneyNoteText.Body)
                }
            }
            item {
                Surface(color = colors.surface) {
                    Column(Modifier.fillMaxWidth().padding(horizontal = EntryGutter)
                        .border(1.dp, colors.outlineVariant).padding(horizontal = 10.dp)) {
                        SettlementValue(
                            "전월대비 지출", assets.previousRatio?.let { "${it.toPlainString()}%" } ?: "비교 불가",
                            "당월 ${formatMoney(assets.expense)}원 / 전월 ${formatMoney(assets.previousExpense)}원"
                        )
                        SettlementValue("지출 (현금, 은행)", "${formatMoney(assets.cashAndBankExpense)}원")
                        SettlementValue("지출 (카드)", "${formatMoney(assets.cardExpense)}원")
                        SettlementValue("이체 (현금, 은행→)", "${formatMoney(assets.cashAndBankTransfers)}원")
                    }
                }
            }
            item {
                OutlinedButton(
                border = androidx.compose.foundation.BorderStroke(com.heforgor.moneynote.ui.theme.MoneyNoteDesign.ControlBorderWidth, MaterialTheme.colorScheme.outline),
                    onClick = { export = true }, enabled = canAct,
                    modifier = Modifier.fillMaxWidth().padding(horizontal = EntryGutter, vertical = 12.dp),
                    shape = LedgerShape
                ) {
                    LineIcon(Glyph.Spreadsheet,
                        if (colors.surface.luminance() < 0.5f) Color(0xFF81C995) else Color(0xFF167548), 24)
                    Spacer(Modifier.width(8.dp))
                    Text("메일로 엑셀파일 내보내기", color = colors.onSurface)
                }
            }
        }
    }
    if (export && model != null) ExcelPeriodDialog(ledgerExportPeriods(month, snapshot.trades), onClose = { export = false }) { period ->
        export = false
        model.exportLedger(period) { file ->
            if (!active.value) {
                file.delete()
            } else {
                try {
                    context.startActivity(gmailAttachmentIntent(ledgerAttachmentUri(context, file)))
                } catch (_: ActivityNotFoundException) {
                    file.delete()
                    model.showError("Gmail 앱이 설치되어 있지 않습니다.")
                } catch (_: Exception) {
                    file.delete()
                    model.showError("Gmail에 엑셀파일을 첨부하지 못했습니다.")
                }
            }
        }
    }
}

@Composable
private fun SettlementHeader(icon: Glyph, title: String, right: @Composable RowScope.() -> Unit) {
    val colors = MaterialTheme.colorScheme
    Surface(color = colors.surface) {
        Row(
            Modifier.fillMaxWidth().heightIn(min = 46.dp).padding(start = EntryGutter, end = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically
        ) {
            LineIcon(icon, colors.onSurface, 24)
            Text(title, Modifier.weight(1f), style = MoneyNoteText.ScreenTitle)
            right()
        }
    }
}

@Composable
private fun BudgetUsageRow(
    usage: BudgetUsage, name: String, today: LocalDate?, showTodayLabel: Boolean,
    separator: Boolean, modifier: Modifier
) {
    val colors = MaterialTheme.colorScheme
    val exceeded = usage.remaining.signum() < 0
    val progress by animateFloatAsState(usage.progress, tween(180), label = "예산 사용률")
    Surface(modifier.fillMaxWidth(), color = colors.surface) {
        Column(Modifier.fillMaxWidth().padding(horizontal = EntryGutter)) {
            if (separator) HorizontalDivider(color = colors.outlineVariant)
            Row(
                Modifier.fillMaxWidth().padding(vertical = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically
            ) {
                Column(Modifier.weight(1f)) {
                    Text(name, style = MoneyNoteText.Supporting, color = colors.onSurfaceVariant)
                    Text("${formatMoney(usage.budget.amount)}원", style = MoneyNoteText.Amount)
                }
                Column(Modifier.weight(2.2f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    BudgetGauge(if (exceeded) 1f else progress, if (exceeded) colors.primary else colors.secondary,
                        today, showTodayLabel)
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text("${formatMoney(usage.spent)}원", Modifier.weight(1f), style = MoneyNoteText.Amount)
                        Text(
                            "${if (exceeded) "초과" else "남음"} ${formatMoney(usage.remaining)}원",
                            Modifier.weight(1.15f), textAlign = TextAlign.End,
                            color = if (exceeded) colors.primary else colors.onSurfaceVariant,
                            style = MoneyNoteText.Amount
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun BudgetGauge(progress: Float, accent: Color, today: LocalDate?, showTodayLabel: Boolean) {
    val colors = MaterialTheme.colorScheme
    val showLabel = today != null && showTodayLabel
    BoxWithConstraints(Modifier.fillMaxWidth().height(if (showLabel) 44.dp else 23.dp)) {
        Box(Modifier.align(Alignment.BottomStart).fillMaxWidth().height(23.dp)
            .clip(CircleShape).background(colors.surfaceVariant)) {
            if (progress > 0f) Box(Modifier.fillMaxHeight().fillMaxWidth(progress).background(accent))
        }
        if (today != null) {
            val position = (maxWidth - 1.dp).coerceAtLeast(0.dp) * (today.dayOfMonth.toFloat() / today.lengthOfMonth())
            if (showLabel) {
                val labelWidth = 36.dp.coerceAtMost(maxWidth)
                Text("오늘", Modifier.offset(x = (position - labelWidth / 2).coerceIn(0.dp, maxWidth - labelWidth))
                    .width(labelWidth).background(colors.surfaceVariant, MaterialTheme.shapes.small),
                    textAlign = TextAlign.Center, style = MaterialTheme.typography.labelSmall, color = colors.onSurface)
            }
            Box(Modifier.align(Alignment.BottomStart).offset(x = position).width(1.dp)
                .height(if (showLabel) 28.dp else 23.dp).background(colors.onSurface))
        }
    }
}

@Composable
private fun SettlementValue(label: String, value: String, detail: String? = null) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = 44.dp).padding(vertical = 6.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically
    ) {
        Column(Modifier.weight(1.2f)) {
            Text(label, style = MoneyNoteText.Body, color = MaterialTheme.colorScheme.onSurfaceVariant)
            detail?.let { Text(it, style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant) }
        }
        Text(value, Modifier.weight(0.8f), textAlign = TextAlign.End, style = MoneyNoteText.Amount)
    }
}

@Composable
private fun ExcelPeriodDialog(periods: List<ExportPeriod>, onClose: () -> Unit, onPick: (ExportPeriod) -> Unit) {
    val visibility = remember { MutableTransitionState(false).apply { targetState = true } }
    var selected by remember { mutableStateOf<ExportPeriod?>(null) }
    LaunchedEffect(visibility.isIdle, visibility.currentState) {
        if (visibility.isIdle && !visibility.currentState && !visibility.targetState) {
            selected?.let(onPick) ?: onClose()
        }
    }
    Dialog(onDismissRequest = { visibility.targetState = false }) {
        AnimatedVisibility(
            visibleState = visibility, enter = fadeIn(tween(150)) + scaleIn(tween(150), initialScale = 0.97f),
            exit = fadeOut(tween(130)) + scaleOut(tween(130), targetScale = 0.98f)
        ) {
            Surface(shape = LedgerShape, color = MaterialTheme.colorScheme.surface) {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    Row(Modifier.fillMaxWidth().padding(start = EntryGutter), verticalAlignment = Alignment.CenterVertically) {
                        Text("편리한 가계부 - Excel", Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
                        EditorIcon("닫기", Glyph.Close) { visibility.targetState = false }
                    }
                    for (period in periods) {
                        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                        Surface(
                            onClick = {
                                if (visibility.targetState) {
                                    selected = period
                                    visibility.targetState = false
                                }
                            }, modifier = Modifier.fillMaxWidth()
                        ) {
                            Row(
                                Modifier.padding(horizontal = EntryGutter, vertical = 11.dp),
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(period.label, Modifier.weight(0.55f), style = EntryText.Label)
                                Text(
                                    if (period.first == null || period.last == null) "거래 없음"
                                    else "${period.first} ~ ${period.last}",
                                    Modifier.weight(1.45f), textAlign = TextAlign.End,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    style = MaterialTheme.typography.bodySmall
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}
