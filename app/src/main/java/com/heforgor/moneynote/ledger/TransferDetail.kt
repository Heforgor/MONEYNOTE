package com.heforgor.moneynote.ledger

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.heforgor.moneynote.ui.MoneyNoteButton
import com.heforgor.moneynote.ui.MoneyNoteDialog
import com.heforgor.moneynote.ui.theme.MoneyNoteDesign
import com.heforgor.moneynote.ui.theme.MoneyNoteText

@Composable
internal fun TransferDetail(model: LedgerModel, draft: TradeDraft, onEdit: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    val assets = model.snapshot.assets
    val source = assets.firstOrNull { it.id == draft.assetId }?.name.orEmpty()
    val destination = assets.firstOrNull { it.id == draft.destinationId }?.name.orEmpty()
    var deleting by rememberSaveable(draft.id) { mutableStateOf(false) }
    val close = { if (!model.busy) model.clear() }
    BackHandler { close() }
    Surface(Modifier.fillMaxSize(), color = colors.surface) {
        Column {
            EditorBar("이체 상세", close, MoneyNoteText.ScreenTitle)
            LedgerError(model)
            Column(Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Column(Modifier.fillMaxWidth().padding(16.dp), horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(wonAmount(draft.amount), style = MaterialTheme.typography.headlineMedium)
                    Text("$source → $destination", style = MoneyNoteText.Body, textAlign = TextAlign.Center)
                }
                TransferDetailValue("날짜", draft.day.displayDate())
                TransferDetailValue("시간", draft.time.displayTime())
                TransferDetailValue("내용", draft.title.ifBlank { "—" })
                TransferDetailValue("수수료", draft.feeAmount.takeIf { it.isNotEmpty() }?.let(::wonAmount) ?: "없음")
                TransferDetailValue("메모", draft.memo.ifBlank { "—" })
            }
            Row(Modifier.fillMaxWidth().padding(EntryGutter),
                horizontalArrangement = Arrangement.spacedBy(MoneyNoteDesign.ControlGap)) {
                MoneyNoteButton("삭제", { model.showError(null); deleting = true },
                    Modifier.weight(1f), enabled = !model.busy)
                MoneyNoteButton("수정", onEdit, Modifier.weight(2f), enabled = !model.busy, emphasized = true)
            }
        }
    }
    if (deleting) MoneyNoteDialog(
        title = "이체를 삭제할까요?",
        onDismiss = { if (!model.busy) deleting = false },
        actions = {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(MoneyNoteDesign.ControlGap)) {
                MoneyNoteButton("취소", { deleting = false }, Modifier.weight(1f), enabled = !model.busy)
                MoneyNoteButton("삭제", { model.delete { deleting = false } },
                    Modifier.weight(2f), enabled = !model.busy, emphasized = true)
            }
        }
    ) {
        Text("양쪽 자산의 잔액과 연결된 수수료 지출에 반영됩니다.", style = MoneyNoteText.Body)
        model.error?.let { Text(it, color = colors.error, style = MoneyNoteText.Supporting) }
    }
}

private fun wonAmount(value: String): String = "${formatMoney(value.toLongOrNull() ?: 0L)}원"

@Composable
private fun TransferDetailValue(label: String, value: String) {
    EntryLine(label) {
        Text(value, Modifier.weight(1f).padding(vertical = 6.dp), style = MoneyNoteText.Body)
    }
}
