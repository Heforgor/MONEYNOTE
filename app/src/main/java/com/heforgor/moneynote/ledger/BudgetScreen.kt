package com.heforgor.moneynote.ledger

import androidx.activity.compose.BackHandler
import androidx.compose.animation.*
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.heforgor.moneynote.ui.Glyph
import com.heforgor.moneynote.ui.LineIcon
import com.heforgor.moneynote.ui.EmptyState
import com.heforgor.moneynote.ui.MoneyNoteButton
import com.heforgor.moneynote.ui.theme.MoneyNoteText
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.background
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.text.font.FontWeight

private enum class BudgetPanel { NONE, CATEGORY, AMOUNT }

@Composable
internal fun BudgetScreen(model: LedgerModel, navigation: @Composable () -> Unit = {}, onBack: () -> Unit) {
    var editing by rememberSaveable { mutableStateOf(false) }
    var editingId by rememberSaveable { mutableStateOf<String?>(null) }
    var deleting by remember { mutableStateOf<Budget?>(null) }
    val categories = model.snapshot.categories
    val budgets = remember(model.snapshot.budgets, categories) {
        orderedBudgets(model.snapshot.budgets, categories)
    }
    val active = !model.busy && model.ready

    Crossfade(editing, animationSpec = tween(150), label = "예산 설정") { showEditor ->
        if (showEditor) {
            val budget = budgets.firstOrNull { it.id == editingId }
            key(editingId) { BudgetEditor(model, budget) { editing = false } }
        } else {
            BackHandler(enabled = !editing) { if (!model.busy) onBack() }
            Column(Modifier.fillMaxSize()) {
                EditorBar("예산", { if (!model.busy) onBack() }, MoneyNoteText.ScreenTitle) {
                    EditorIcon("예산 추가", Glyph.Add, active) {
                        editingId = null
                        model.showError(null)
                        editing = true
                    }
                }
                LedgerError(model)
                val colors = MaterialTheme.colorScheme
                Row(Modifier.fillMaxWidth().padding(horizontal = EntryGutter, vertical = 12.dp),
                    horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.size(34.dp).background(colors.primary, CircleShape), contentAlignment = Alignment.Center) {
                        LineIcon(Glyph.Budget, Color.White, 20)
                    }
                    Text(buildAnnotatedString {
                        append("추가된 예산은 ")
                        withStyle(SpanStyle(color = colors.primary, fontWeight = FontWeight.SemiBold)) { append("가계부탭 - 결산") }
                        append("에서 확인하실 수 있습니다.")
                    }, style = MoneyNoteText.Body, color = colors.onSurface)
                }
                HorizontalDivider(color = colors.outlineVariant)
                if (budgets.isEmpty()) {
                    Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                        EmptyState(Modifier.fillMaxWidth(), Glyph.EmptyBook)
                    }
                } else {
                    LazyColumn(
                        modifier = Modifier.weight(1f),
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        items(budgets, key = { it.id }) { entry ->
                            Surface(
                                Modifier.fillMaxWidth().animateItem(), shape = LedgerShape,
                                color = MaterialTheme.colorScheme.surface
                            ) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Surface(
                                        onClick = {
                                            editingId = entry.id
                                            model.showError(null)
                                            editing = true
                                        }, enabled = active, modifier = Modifier.weight(1f)
                                    ) {
                                        Row(
                                            Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 12.dp),
                                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                                            verticalAlignment = Alignment.CenterVertically
                                        ) {
                                            Text(budgetName(entry, categories), Modifier.weight(1f), style = EntryText.Label)
                                            Text("${formatMoney(entry.amount)}원", style = MaterialTheme.typography.bodyMedium)
                                        }
                                    }
                                    EditorIcon("예산 삭제", Glyph.Delete, active) { model.showError(null); deleting = entry }
                                }
                            }
                        }
                    }
                }
                navigation()
            }
        }
    }

    deleting?.let { entry ->
        ConfirmAction("예산을 삭제할까요?", "선택한 반복 예산을 삭제합니다.",
            { deleting = null }, "삭제") {
            model.deleteBudget(entry) { deleting = null }
        }
        if (model.error != null) LaunchedEffect(model.error) { deleting = null }
    }
}

internal fun budgetName(budget: Budget, categories: List<Category>): String =
    if (budget.categoryId == null) "전체예산"
    else categories.firstOrNull { it.id == budget.categoryId }?.let { budgetCategoryName(it, categories) } ?: "분류 미지정"

private fun budgetCategoryName(category: Category, categories: List<Category>): String {
    val parentName = categories.firstOrNull { it.id == category.parentId }?.name
    return if (parentName == null) category.name else "$parentName / ${category.name}"
}

@Composable
private fun BudgetEditor(model: LedgerModel, current: Budget?, onBack: () -> Unit) {
    val id = rememberSaveable { current?.id ?: ledgerId() }
    val previousCategory by rememberSaveable { mutableStateOf(current?.categoryId) }
    val previousAmount by rememberSaveable { mutableStateOf(current?.amount) }
    var categoryId by rememberSaveable { mutableStateOf(current?.categoryId) }
    var amount by rememberSaveable { mutableStateOf(current?.amount?.toString().orEmpty()) }
    var panel by rememberSaveable { mutableStateOf(BudgetPanel.NONE) }
    val categories = model.snapshot.categories
    var categoryChosen by rememberSaveable { mutableStateOf(current != null) }
    var categoryManaging by rememberSaveable { mutableStateOf(false) }
    val colors = MaterialTheme.colorScheme

    fun back() {
        if (model.busy) return
        if (categoryManaging) categoryManaging = false
        else if (panel != BudgetPanel.NONE) panel = BudgetPanel.NONE
        else { model.showError(null); onBack() }
    }

    BackHandler { back() }
    if (categoryManaging) {
        CategoryManager(model, TradeKind.EXPENSE) { categoryManaging = false }
        return
    }
    Column(Modifier.fillMaxSize().background(colors.surface)) {
        EditorBar(if (current == null) "예산추가" else "예산 수정", ::back, EntryText.Title)
        LedgerError(model)
        BoxWithConstraints(Modifier.fillMaxWidth().weight(1f)) {
            val panelHeight = (maxHeight * 0.62f).coerceAtMost(360.dp)
            Column(Modifier.fillMaxSize()) {
                Surface(Modifier.fillMaxWidth(), color = colors.surface) {
                    Column {
                        EntryField(
                            "분류", if (!categoryChosen) "" else if (categoryId == null) "전체"
                                else categories.firstOrNull { it.id == categoryId }?.let { categoryDisplayName(it, categories) }.orEmpty(),
                            enabled = !model.busy, divider = colors.primary.takeIf { panel == BudgetPanel.CATEGORY }
                        ) { panel = BudgetPanel.CATEGORY }
                        EntryField(
                            "금액", amount.toLongOrNull()?.let { "${formatMoney(it)}원" }.orEmpty(),
                            enabled = !model.busy, divider = colors.primary.takeIf { panel == BudgetPanel.AMOUNT }
                        ) { panel = BudgetPanel.AMOUNT }
                    }
                }
                MoneyNoteButton(
                    label = "저장하기",
                    onClick = {
                        val value = parseAmount(amount)
                        if (!categoryChosen) {
                            model.showError("예산 분류를 선택하세요.")
                            panel = BudgetPanel.CATEGORY
                        } else if (value == null) {
                            model.showError("예산 금액을 입력하세요.")
                            panel = BudgetPanel.AMOUNT
                        } else {
                            model.saveBudget(Budget(id, categoryId, value), previousAmount?.let { Budget(id, previousCategory, it) }) { onBack() }
                        }
                    }, enabled = !model.busy,
                    modifier = Modifier.fillMaxWidth().padding(EntryGutter), emphasized = true
                )
                Spacer(Modifier.weight(1f))
                AnimatedVisibility(
                    panel != BudgetPanel.NONE,
                    enter = slideInVertically(tween(160)) { it / 3 } + fadeIn(tween(150)),
                    exit = slideOutVertically(tween(150)) { it / 3 } + fadeOut(tween(130))
                ) {
                    Surface(Modifier.fillMaxWidth().heightIn(max = panelHeight), shape = LedgerShape,
                        color = colors.surface) {
                        Crossfade(panel, animationSpec = tween(140), label = "예산 입력 패널") { active ->
                            when (active) {
                                BudgetPanel.CATEGORY -> CategoryPicker(
                                    model.snapshot, TradeKind.EXPENSE, categoryId,
                                    onClose = { panel = BudgetPanel.NONE },
                                    onEdit = { categoryManaging = true }, includeOverall = true,
                                    hasSelection = categoryChosen
                                ) { selected ->
                                    categoryId = selected
                                    categoryChosen = true
                                    panel = BudgetPanel.AMOUNT
                                }
                                BudgetPanel.AMOUNT -> AmountPad(amount, { update -> amount = update(amount) }) {
                                    panel = BudgetPanel.NONE
                                }
                                BudgetPanel.NONE -> Unit
                            }
                        }
                    }
                }
            }
        }
    }
}
