package com.heforgor.moneynote.ledger

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.heforgor.moneynote.ui.Glyph
import com.heforgor.moneynote.ui.MoneyNoteButton
import com.heforgor.moneynote.ui.MoneyNoteDialog
import com.heforgor.moneynote.ui.theme.MoneyNoteText
import androidx.compose.foundation.clickable

@Composable
internal fun CardPerformanceSettings(model: LedgerModel, onBack: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    val snapshot = model.snapshot
    val cards = snapshot.assets.filter { it.kind == AssetKind.CARD && !snapshot.assetSettings.profile(it.id).deleted }
    var modeCard by rememberSaveable { mutableStateOf<String?>(null) }
    var amountCard by rememberSaveable { mutableStateOf<String?>(null) }
    var amount by rememberSaveable { mutableStateOf("") }
    BackHandler { when {
        amountCard != null -> amountCard = null
        modeCard != null -> modeCard = null
        else -> onBack()
    } }
    Column(Modifier.fillMaxSize().background(colors.surface)) {
        EditorBar("카드 이용실적", onBack, MoneyNoteText.ScreenTitle)
        LedgerError(model)
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState())) {
            Text(
                "1. 카드 실적은 매월 1일부터 말일까지의 이용금액입니다.\n" +
                    "2. 할부 결제는 첫 달에 전체 결제금액을 실적으로 반영합니다.\n" +
                    "3. 거래를 길게 눌러 실적 제외 여부를 설정할 수 있습니다.\n\n" +
                    "※ 카드사별 실적 인정 기준이 다를 수 있으므로 카드 이용실적은 참고용으로 이용해 주세요.",
                Modifier.fillMaxWidth().background(colors.surfaceVariant).padding(EntryGutter),
                style = MoneyNoteText.Supporting, color = colors.onSurface
            )
            Text("할부 원거래나 환불·취소 정보가 없는 기록은 유형을 추정하지 않습니다.",
                Modifier.fillMaxWidth().padding(EntryGutter), style = MoneyNoteText.Supporting, color = colors.onSurfaceVariant)
            cards.forEach { card ->
                val profile = snapshot.assetSettings.profile(card.id)
                Row(Modifier.fillMaxWidth().padding(horizontal = EntryGutter, vertical = 6.dp),
                    horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(card.name, Modifier.weight(1f), style = MoneyNoteText.Body)
                    OutlinedButton(onClick = { modeCard = card.id }, modifier = Modifier.weight(1f),
                        enabled = !model.busy, border = androidx.compose.foundation.BorderStroke(com.heforgor.moneynote.ui.theme.MoneyNoteDesign.ControlBorderWidth, MaterialTheme.colorScheme.outline), contentPadding = PaddingValues(5.dp)) {
                        Text(profile.mode.label, style = MoneyNoteText.Supporting)
                    }
                    OutlinedButton(onClick = { amount = profile.goal?.toString().orEmpty(); amountCard = card.id },
                        modifier = Modifier.weight(1.15f), enabled = !model.busy, border = androidx.compose.foundation.BorderStroke(com.heforgor.moneynote.ui.theme.MoneyNoteDesign.ControlBorderWidth, MaterialTheme.colorScheme.outline), contentPadding = PaddingValues(5.dp)) {
                        Text(profile.goal?.toBigInteger()?.let(::assetWon) ?: "목표 없음", style = MoneyNoteText.Supporting)
                    }
                }
                androidx.compose.material3.HorizontalDivider(color = colors.outlineVariant)
            }
        }
        amountCard?.let { id ->
            val profile = snapshot.assetSettings.profile(id)
            Column(Modifier.heightIn(max = 340.dp)) {
                if (profile.goal != null) MoneyNoteButton("목표 해제", {
                    model.cardPerformance(id, profile.mode, null)
                    amountCard = null
                }, Modifier.fillMaxWidth().padding(horizontal = EntryGutter), enabled = !model.busy)
                AmountPad(amount, { update -> amount = update(amount) }) {
                    val goal = parseAmount(amount)
                    if (goal == null) model.showError("1원 이상의 목표 금액을 입력하세요.")
                    else {
                        model.cardPerformance(id, profile.mode, goal)
                        amountCard = null
                    }
                }
            }
        }
    }
    modeCard?.let { id ->
        val card = cards.firstOrNull { it.id == id } ?: return@let
        val profile = snapshot.assetSettings.profile(id)
        MoneyNoteDialog(card.name, { modeCard = null }, actions = {
            MoneyNoteButton("닫기", { modeCard = null }, Modifier.fillMaxWidth())
        }) {
            Column {
                CardPerformanceMode.entries.forEach { mode ->
                    Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).clickable(enabled = !model.busy) {
                        model.cardPerformance(card.id, mode, profile.goal)
                        modeCard = null
                    }, verticalAlignment = Alignment.CenterVertically) {
                        Text(mode.label, Modifier.weight(1f), style = MoneyNoteText.Body,
                            color = if (mode == profile.mode) colors.primary else colors.onSurface)
                        if (mode == profile.mode) Text("✓", color = colors.primary, style = MoneyNoteText.Button)
                    }
                }
            }
        }
    }
}

@Composable
internal fun CardPerformanceStrip(value: CardPerformance, onOpen: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    val achieved = value.remaining?.signum()?.let { it <= 0 } == true
    val green = if (androidx.compose.foundation.isSystemInDarkTheme()) Color(0xFF81C995) else Color(0xFF146C43)
    Column(Modifier.fillMaxWidth().background(colors.surfaceVariant).clickable(onClick = onOpen)
        .padding(horizontal = EntryGutter, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
        Text("카드 이용실적  ${assetRange(value.range)}", style = MoneyNoteText.Supporting,
            color = colors.onSurfaceVariant)
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            listOf("목표금액" to value.goal, "실적사용금액" to value.amount, "남은금액" to value.remaining)
                .forEachIndexed { index, (label, amount) ->
                    Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
                        Text(if (index == 0 && achieved) "$label ✓" else label,
                            color = if (index == 0 && achieved) green else colors.onSurfaceVariant,
                            style = MoneyNoteText.Supporting)
                        Text(amount?.let(::assetWon) ?: "—", style = MoneyNoteText.Amount, textAlign = TextAlign.Center)
                    }
                }
        }
    }
}

@Composable
internal fun MoreSettings(model: LedgerModel, onBack: () -> Unit) {
    var route by rememberSaveable { mutableStateOf<String?>(null) }
    val colors = MaterialTheme.colorScheme
    val current = route
    val close: () -> Unit = { if (current == null) onBack() else route = null }
    BackHandler { if (!model.busy) close() }
    when (current) {
        "income" -> CategoryManager(model, TradeKind.INCOME, close)
        "expense" -> CategoryManager(model, TradeKind.EXPENSE, close)
        "budget" -> BudgetScreen(model, onBack = close)
        "messages" -> MessageSettingsScreen(model, close)
        "tag" -> TagManager(model, emptySet(), close) { close() }
        "subcategory" -> Column {
            EditorBar("소분류 기능", close, MoneyNoteText.ScreenTitle)
            LedgerError(model)
            for (kind in listOf(TradeKind.INCOME, TradeKind.EXPENSE)) {
                Row(Modifier.fillMaxWidth().padding(horizontal = EntryGutter), verticalAlignment = Alignment.CenterVertically) {
                    Text("${kind.label} 소분류 기능", Modifier.weight(1f), style = MoneyNoteText.Body)
                    Switch(model.snapshot.showSubcategories(kind), { model.setSubcategoryMode(kind, it) },
                            colors = com.heforgor.moneynote.ui.theme.moneyNoteSwitchColors(),
                        enabled = !model.busy)
                }
            }
        }
        null -> Column(Modifier.fillMaxSize().background(colors.surface)) {
            EditorBar("설정관리", close, MoneyNoteText.ScreenTitle)
            Column(Modifier.verticalScroll(rememberScrollState())) {
                val sections = listOf(
                    "자산관리" to listOf("자산그룹" to "groups", "자산설정" to "settings",
                        "삭제된 자산그룹" to "deletedGroups", "삭제된 자산" to "deletedAssets",
                        "이체지출 설정" to null, "카드지출 반영방법" to null, "카드 이용실적" to "performance"),
                    "분류/반복" to listOf("수입분류 관리" to "income", "지출분류 관리" to "expense", "소분류 기능" to "subcategory",
                        "예산설정" to "budget", "태그관리" to "tag", "반복관리" to null),
                    "문자" to listOf("문자설정" to "messages")
                )
                for ((title, rows) in sections) {
                    Text(title, Modifier.fillMaxWidth().background(colors.surfaceVariant).padding(EntryGutter),
                        style = MaterialTheme.typography.titleMedium)
                    for ((label, target) in rows) {
                        AssetSettingRow(if (target == null) "$label · 준비 중" else label, enabled = target != null) {
                            route = target
                        }
                    }
                }
            }
        }
        else -> key(current) { AssetWorkspace(model, initial = current, onExit = close) }
    }
}
