package com.heforgor.moneynote.ledger

import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Button
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.RadioButtonDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.heforgor.moneynote.ui.Glyph
import com.heforgor.moneynote.ui.LineIcon
import com.heforgor.moneynote.ui.MoneyNoteButton
import com.heforgor.moneynote.ui.MoneyNoteDialog
import com.heforgor.moneynote.ui.theme.MoneyNoteDesign
import com.heforgor.moneynote.ui.theme.MoneyNoteText
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale

private val backupTime = DateTimeFormatter.ofPattern("yyyyMMdd_HHmmss", Locale.ROOT)

@Composable
internal fun LedgerBackupScreen(model: LedgerModel, onBack: () -> Unit) {
    val create = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/vnd.sqlite3")) {
        it?.let(model::saveBackup)
    }
    val open = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) {
        it?.let(model::prepareRestore)
    }
    BackHandler { if (!model.busy) onBack() }

    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        Column {
            EditorBar("백업/복원", onBack = { if (!model.busy) onBack() })
            if (model.busy) LinearProgressIndicator(Modifier.fillMaxWidth())
            if (model.pendingRestore == null) LedgerError(model)
            Column(
                Modifier.verticalScroll(rememberScrollState()).padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Button(
                    onClick = { create.launch("MONEYNOTE_${LocalDateTime.now().format(backupTime)}.sqlite") },
                    modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
                    enabled = model.ready && !model.busy, shape = LedgerShape
                ) { Text("백업하기") }
                Text("거래, 자산, 분류, 태그, 메모, 예산, 자주 사용하는 내역 및 DB에 저장된 첨부 사진을 SQLite 파일로 저장합니다. 기기의 문자함, 외부 사진과 앱 설정은 백업에서 제외됩니다.")
                OutlinedButton(
                    border = androidx.compose.foundation.BorderStroke(MoneyNoteDesign.ControlBorderWidth, MaterialTheme.colorScheme.outline),
                    onClick = { open.launch(arrayOf("*/*")) },
                    modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
                    enabled = model.ready && !model.busy, shape = LedgerShape
                ) { Text("복원하기") }
                Text("MONEYNOTE 또는 편한가계부 SQLite 19 파일을 선택하세요. 복원하면 현재 데이터가 선택한 백업으로 교체됩니다.")
                if (model.backupSaved) Text("SQLite 백업을 저장했습니다.", style = MaterialTheme.typography.titleMedium)
                model.restoredData?.let { result ->
                    Text("복원이 완료되었습니다.", style = MaterialTheme.typography.titleMedium)
                    Text(result.format)
                    Text(restoreCounts(result.counts))
                    if (result.sourceTrades != result.counts["trades"]) Text("원본 거래행 ${result.sourceTrades}개")
                    RestoreOmissions(result.omitted)
                }
            }
        }
    }
    model.pendingRestore?.let { plan -> RestoreConfirmation(plan, model) }
}

@Composable
private fun RestoreConfirmation(plan: RestorePlan, model: LedgerModel) {
    val converted = plan.legacy
    val pairs = converted?.pending.orEmpty()
    val assets = remember(converted) { converted?.assets.orEmpty().associateBy { it.id } }
    var outgoing by remember(plan) { mutableStateOf<Map<String, String>>(emptyMap()) }
    val count = plan.audit.counts.getValue("trades") + pairs.size
    val colors = MaterialTheme.colorScheme
    val type = MaterialTheme.typography
    val bodyStyle = MoneyNoteText.Body

    MoneyNoteDialog(
        title = "현재 데이터를 교체할까요?",
        onDismiss = model::cancelRestore,
        actions = {
            if (model.busy) LinearProgressIndicator(Modifier.fillMaxWidth())
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(MoneyNoteDesign.ControlGap)) {
                MoneyNoteButton("취소", model::cancelRestore, Modifier.weight(1f), enabled = !model.busy)
                MoneyNoteButton(
                    label = "교체 및 복원",
                    onClick = { model.confirmRestore(outgoing) },
                    modifier = Modifier.weight(2f),
                    enabled = !model.busy && pairs.all { it.id in outgoing },
                    emphasized = true
                )
            }
        }
    ) {
        Text("현재 데이터가 선택한 백업의 데이터로 교체됩니다.", style = bodyStyle)
        RestorePreviewSummary(plan, count)
        if (pairs.isNotEmpty()) {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text("이체 방향 확인", style = type.titleMedium)
                Text("출금 자산을 선택해 주세요.", style = bodyStyle)
            }
        }
        for (pair in pairs) {
            val day = LocalDate.ofEpochDay(pair.first.day).displayDate()
            val amount = String.format(Locale.KOREA, "%,d원", pair.first.amount)
            Column(
                Modifier.selectableGroup(),
                verticalArrangement = Arrangement.spacedBy(MoneyNoteDesign.ControlGap)
            ) {
                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(MoneyNoteDesign.ControlGap),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(day, Modifier.weight(1f), style = MoneyNoteText.Supporting)
                    Text(amount, style = bodyStyle, textAlign = TextAlign.End)
                }
                for (trade in listOf(pair.first, pair.second)) {
                    RestoreDirectionOption(
                        source = assets.getValue(trade.assetId),
                        destination = assets.getValue(requireNotNull(trade.destinationId)),
                        selected = outgoing[pair.id] == trade.assetId,
                        enabled = !model.busy,
                        onSelect = { outgoing = outgoing + (pair.id to trade.assetId) }
                    )
                }
            }
        }
        RestoreOmissionsDetails(plan.omitted)
        model.error?.let { Text(it, style = bodyStyle, color = colors.error) }
    }
}

@Composable
private fun RestorePreviewSummary(plan: RestorePlan, count: Int) {
    val type = MaterialTheme.typography
    val format = if (plan.legacy == null) plan.format else "편한가계부 SQLite"
    Column(
        Modifier.fillMaxWidth().clip(MaterialTheme.shapes.medium)
            .background(MaterialTheme.colorScheme.surfaceVariant).padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Text("$format · DB 버전 ${plan.databaseVersion}", style = type.bodyMedium)
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            listOf("원본 거래" to plan.sourceTrades, "복원할 거래" to count).forEach { (label, value) ->
                Column(Modifier.weight(1f)) {
                    Text(label, style = type.bodyMedium)
                    Text(
                        String.format(Locale.KOREA, "%,d개", value),
                        style = MoneyNoteText.DialogTitle
                    )
                }
            }
        }
    }
}

@Composable
private fun RestoreDirectionOption(
    source: Asset, destination: Asset, selected: Boolean, enabled: Boolean, onSelect: () -> Unit
) {
    val colors = MaterialTheme.colorScheme
    val style = MoneyNoteText.Body
    Row(
        Modifier.fillMaxWidth().heightIn(min = 48.dp)
            .clip(MoneyNoteDesign.ControlShape)
            .background(if (selected) colors.primaryContainer else colors.surface)
            .border(
                MoneyNoteDesign.DividerWidth,
                if (selected) colors.primary else colors.outlineVariant,
                MoneyNoteDesign.ControlShape
            )
            .selectable(selected, enabled = enabled, role = Role.RadioButton, onClick = onSelect)
            .padding(horizontal = 10.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        RadioButton(selected = selected, onClick = null, enabled = enabled,
            colors = RadioButtonDefaults.colors(unselectedColor = colors.onSurfaceVariant))
        Text("${source.kind.label} · ${source.name}", Modifier.weight(1f), style = style)
        Text("→", style = style)
        Text(destination.name, Modifier.weight(1f), style = style)
    }
}

@Composable
private fun RestoreOmissionsDetails(omitted: Map<String, Int>) {
    var expanded by remember { mutableStateOf(true) }
    val rotation by animateFloatAsState(if (expanded) 180f else 0f, label = "제외 항목 화살표")
    val colors = MaterialTheme.colorScheme
    val type = MaterialTheme.typography
    Column(Modifier.fillMaxWidth()) {
        HorizontalDivider(color = colors.outlineVariant)
        Row(
            Modifier.fillMaxWidth().heightIn(min = 48.dp)
                .clickable(enabled = omitted.isNotEmpty(), role = Role.Button) { expanded = !expanded }
                .semantics {
                    if (omitted.isNotEmpty()) stateDescription = if (expanded) "펼쳐짐" else "접힘"
                },
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text("제외된 항목 · ${omitted.size}종", Modifier.weight(1f), style = type.titleMedium)
            if (omitted.isNotEmpty()) {
                Box(Modifier.rotate(rotation)) {
                    LineIcon(Glyph.Down, colors.onSurface, MoneyNoteDesign.SMALL_ICON_SIZE)
                }
            }
        }
        AnimatedVisibility(visible = expanded && omitted.isNotEmpty()) {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                for ((label, count) in omitted) {
                    Row(
                        Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.Top
                    ) {
                        Text(label, Modifier.weight(1f), style = type.bodyMedium)
                        Text(String.format(Locale.KOREA, "%,d개", count), style = type.bodyMedium,
                            textAlign = TextAlign.End)
                    }
                }
            }
        }
    }
}

@Composable
private fun RestoreOmissions(omitted: Map<String, Int>) {
    if (omitted.isEmpty()) return
    Text("제외된 항목", style = MaterialTheme.typography.titleSmall)
    Text(omitted.entries.joinToString("\n") { (label, count) -> "$label ${count}개" })
}

private fun restoreCounts(counts: Map<String, Int>): String = listOf(
    "거래" to "trades", "자산" to "assets", "분류·소분류" to "categories", "태그" to "tags",
    "거래 태그 연결" to "trade_tags", "메모" to "day_memos", "예산" to "budgets",
    "첨부 사진" to "trade_photos"
).joinToString(" · ") { (label, table) -> "$label ${counts.getValue(table)}개" }
