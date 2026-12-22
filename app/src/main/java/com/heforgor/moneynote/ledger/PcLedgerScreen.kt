package com.heforgor.moneynote.ledger

import android.Manifest
import android.content.ClipData
import android.content.ClipboardManager
import android.os.Build
import android.os.PersistableBundle
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.Alignment
import com.heforgor.moneynote.ui.Glyph
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.heforgor.moneynote.ui.MoneyNoteButton
import com.heforgor.moneynote.ui.theme.MoneyNoteText

@Composable
internal fun PcLedgerScreen(server: PcLedgerServer, onBack: () -> Unit) {
    val context = LocalContext.current
    val state by server.connection.collectAsState()
    var denied by remember { mutableStateOf(false) }
    val notifications = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) PcLedgerForeground.start(context)
        else server.stop("알림 권한을 허용해야 PC 연결을 시작할 수 있습니다.")
    }
    fun startConnection() {
        if (Build.VERSION.SDK_INT >= 33 && !context.hasMessagePermission(Manifest.permission.POST_NOTIFICATIONS)) {
            notifications.launch(Manifest.permission.POST_NOTIFICATIONS)
        } else PcLedgerForeground.start(context)
    }
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        denied = !granted
        if (granted) startConnection()
    }
    BackHandler(onBack = onBack)
    Column(Modifier.fillMaxSize()) {
        EditorBar("PC 가계부", onBack, MoneyNoteText.ScreenTitle)
        Column(Modifier.verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text("휴대폰과 PC를 같은 로컬 네트워크에 연결하고 PC 브라우저에서 아래 주소를 여세요.", style = MoneyNoteText.Body)
            Text("로컬 연결은 HTTP를 사용해 암호화되지 않습니다. 신뢰할 수 있는 네트워크에서만 사용하세요. 다른 앱을 사용하거나 화면을 끈 동안에도 연결됩니다. 알림에서 종료할 수 있습니다.", style = MoneyNoteText.Supporting)
            if (denied) Text("PC 연결에는 로컬 네트워크 접근 권한이 필요합니다. 앱 설정에서 권한을 확인하세요.",
                color = MaterialTheme.colorScheme.error)
            state.error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
            if (!state.active) {
                MoneyNoteButton("연결 시작", {
                    denied = false
                    if (pcNetworkGranted(context)) startConnection() else permission.launch(PC_LOCAL_PERMISSION)
                }, Modifier.fillMaxWidth(), emphasized = true)
            } else {
                Text(if (state.connected) "PC 연결됨 · 최대 1시간" else "연결 대기 · 인증번호 유효 시간 5분", style = MoneyNoteText.Body)
                state.namedAddress?.let { PcCopyRow(it, "이름 주소") }
                if (state.addresses.isNotEmpty()) {
                    Text("네트워크나 PC 설정에 따라 이름 주소를 사용할 수 없습니다. 이름 주소가 표시되지 않거나 열리지 않으면 아래 IP 주소를 사용하세요.",
                        style = MoneyNoteText.Supporting)
                }
                state.addresses.forEach { PcCopyRow(it, "IP 주소") }
                state.pin?.let { PcCopyRow(it, "인증번호", sensitive = true) }
                MoneyNoteButton("연결 종료", { server.stop() }, Modifier.fillMaxWidth())
            }
        }
    }
}

@Composable
private fun PcCopyRow(value: String, label: String, sensitive: Boolean = false) {
    val context = LocalContext.current
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
        Text(if (sensitive) "일회용 인증번호  $value" else value, Modifier.weight(1f), style = MoneyNoteText.InputValue)
        EditorIcon("$label 복사", Glyph.Copy, true) {
            val clip = ClipData.newPlainText(label, value)
            if (sensitive) clip.description.extras = PersistableBundle().apply {
                putBoolean("android.content.extra.IS_SENSITIVE", true)
            }
            context.getSystemService(ClipboardManager::class.java).setPrimaryClip(clip)
            Toast.makeText(context, "${label}를 복사했습니다.", Toast.LENGTH_SHORT).show()
        }
    }
}
