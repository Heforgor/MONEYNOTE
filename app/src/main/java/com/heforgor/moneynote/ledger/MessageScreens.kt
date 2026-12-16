package com.heforgor.moneynote.ledger

import android.Manifest
import android.app.Activity
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.graphics.drawable.toBitmap
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.heforgor.moneynote.ui.EmptyState
import com.heforgor.moneynote.ui.Glyph
import com.heforgor.moneynote.ui.LineIcon
import com.heforgor.moneynote.ui.MoneyNoteButton
import com.heforgor.moneynote.ui.MoneyNoteDialog
import com.heforgor.moneynote.ui.theme.MoneyNoteText
import com.heforgor.moneynote.ui.theme.moneyNoteSwitchColors
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.Instant
import java.time.ZoneId

@Composable
internal fun MessageInbox(model: LedgerModel, onSettings: () -> Unit, onBack: () -> Unit, onApps: () -> Unit) {
    val context = LocalContext.current
    val entries by model.inbox.collectAsState(initial = emptyList())
    val scope = rememberCoroutineScope()
    var selecting by rememberSaveable { mutableStateOf(false) }
    var selected by remember { mutableStateOf(emptySet<String>()) }
    var confirmDelete by rememberSaveable { mutableStateOf(false) }
    var importDialog by rememberSaveable { mutableStateOf(false) }
    var importing by remember { mutableStateOf(false) }
    var notice by rememberSaveable { mutableStateOf<String?>(null) }
    var rationale by rememberSaveable { mutableStateOf(false) }
    var requested by rememberSaveable { mutableStateOf(false) }
    val permission = Manifest.permission.READ_SMS
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted && requested) importDialog = true
        else if (!granted && requested) notice = "문자 읽기 권한을 허용할 수 없습니다. 앱 설정과 설치 경로를 확인해 주세요."
        requested = false
    }
    fun requestForImport() {
        when {
            context.hasMessagePermission(permission) -> importDialog = true
            (context as? Activity)?.shouldShowRequestPermissionRationale(permission) == true -> rationale = true
            else -> { requested = true; launcher.launch(permission) }
        }
    }
    LaunchedEffect(Unit) {
        if (!model.messageSettings.preferences.getBoolean("askedRead", false) && !context.hasMessagePermission(permission)) {
            model.messageSettings.preferences.edit().putBoolean("askedRead", true).apply()
            launcher.launch(permission)
        }
    }
    fun back() {
        if (selecting) { selecting = false; selected = emptySet() } else onBack()
    }
    BackHandler { back() }
    Column(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.surface).imePadding()) {
        Box(Modifier.background(if (selecting) MaterialTheme.colorScheme.surfaceVariant else MaterialTheme.colorScheme.surface)) {
            EditorBar("문자함(${entries.size})", ::back, MoneyNoteText.ScreenTitle) {
                if (selecting) EditorIcon("선택삭제 닫기", Glyph.Close, true, ::back)
                else {
                    if (entries.isNotEmpty()) EditorIcon("선택삭제", Glyph.Delete, !importing) { selecting = true }
                    EditorIcon("문자설정", Glyph.Settings, !importing, onSettings)
                }
            }
        }
        LedgerError(model)
        notice?.let {
            Text(it, Modifier.padding(horizontal = 16.dp, vertical = 6.dp), style = MoneyNoteText.Body)
            if (it.contains("설치 경로")) TextButton(onClick = { openMessageAppSettings(context) }) { Text("앱 권한 설정") }
        }
        Text("금융 문자를 수집하거나 휴대폰에 저장된 문자를 가져올 수 있습니다. 문자설정에서 자동 입력을 켤 수 있습니다.",
            Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surfaceVariant).padding(16.dp), style = MoneyNoteText.Body)
        ToolRow("금융 어플 알림 설정", if (rememberListenerAccess()) "ON" else "OFF", onClick = onApps)
        if (selecting) {
            val all = entries.map(LedgerMessage::id).toSet()
            Row(verticalAlignment = Alignment.CenterVertically) {
                Checkbox(all.isNotEmpty() && all.all(selected::contains), { selected = if (it) all else emptySet() })
                Text("전체 선택", style = MoneyNoteText.Body)
            }
        }
        LazyColumn(Modifier.weight(1f).fillMaxWidth()) {
            if (entries.isEmpty()) item { Text("확인할 금융 문자가 없습니다.", Modifier.padding(16.dp), style = MoneyNoteText.Body) }
            items(entries, key = LedgerMessage::id) { entry ->
                val parsed = remember(entry) { model.parsedMessage(entry) }
                val date = Instant.ofEpochMilli(entry.receivedAt).atZone(ZoneId.systemDefault()).toLocalDateTime()
                Row(Modifier.fillMaxWidth().clickable(enabled = !model.busy) {
                    if (selecting) selected = if (entry.id in selected) selected - entry.id else selected + entry.id
                    else model.reviewMessages(entries, entry)
                }.padding(horizontal = 12.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    if (selecting) Checkbox(entry.id in selected, { selected = if (it) selected + entry.id else selected - entry.id })
                    Column(Modifier.weight(1f)) {
                        Text("${date.toLocalDate().displayDate()}  ${date.toLocalTime().displayTime()} · ${appLabel(context, entry.sender)}",
                            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Text(parsed?.title?.ifBlank { parsed.institution ?: "금융 거래" } ?: "금융 거래", style = MoneyNoteText.Body)
                        parsed?.amount?.let { Text("${formatMoney(it)}원", color = parsed.kind.tint(MaterialTheme.colorScheme)) }
                        Text(entry.body, maxLines = 3, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodySmall)
                    }
                    if (!selecting) LineIcon(Glyph.Right, MaterialTheme.colorScheme.onSurfaceVariant)
                }
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            }
        }
        Row(Modifier.fillMaxWidth().padding(12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            if (selecting) MoneyNoteButton("선택삭제", { confirmDelete = true }, Modifier.weight(1f), emphasized = true,
                enabled = entries.any { it.id in selected } && !model.busy)
            else {
                MoneyNoteButton("문자 가져오기", ::requestForImport, Modifier.weight(1f), emphasized = false, enabled = !importing)
                MoneyNoteButton("문자 복사·붙여넣기", {
                    val clipboard = context.getSystemService(ClipboardManager::class.java)
                    val body = clipboard.primaryClip?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.text?.toString()
                    if (body.isNullOrBlank()) notice = "클립보드에 복사한 문자가 없습니다."
                    else model.reviewClipboard(body)
                }, Modifier.weight(1f), emphasized = true, enabled = !importing)
            }
        }
    }
    if (importDialog) MessageDaysDialog("문자 가져오기", model.messageSettings.importDays, { importDialog = false },
        { days -> "휴대폰에 저장된 최근 ${days}일 이내의 문자를 가져옵니다." }) { days ->
        importDialog = false
        importing = true
        scope.launch {
            try {
                val count = withContext(Dispatchers.IO) { model.messageCollection.importSms(days) }
                notice = "금융 문자 ${count}개를 가져왔습니다."
            } catch (error: CancellationException) {
                throw error
            } catch (_: Exception) {
                notice = "문자를 가져오지 못했습니다. 문자 읽기 권한을 확인해 주세요."
            } finally {
                importing = false
            }
        }
    }
    if (rationale) MoneyNoteDialog("문자 읽기 권한", { rationale = false }, actions = {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            MoneyNoteButton("취소", { rationale = false }, Modifier.weight(1f), emphasized = false)
            MoneyNoteButton("권한 요청", { rationale = false; requested = true; launcher.launch(permission) }, Modifier.weight(1f), emphasized = true)
        }
    }) { Text("기기에 저장된 금융 SMS를 가져올 때 문자 읽기 권한이 필요합니다.") }

    if (confirmDelete) ConfirmMessageAction("선택한 문자를 삭제할까요?", "문자함에서만 제거됩니다.", { confirmDelete = false }) {
        model.deleteMessages(selected)
        selected = emptySet()
        selecting = false
        confirmDelete = false
    }
}

private fun openMessageAppSettings(context: Context) {
    context.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${context.packageName}")))
}

@Composable
private fun rememberListenerAccess(): Boolean {
    val context = LocalContext.current
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    var enabled by remember { mutableStateOf(context.hasListenerAccess()) }
    DisposableEffect(lifecycle) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) enabled = context.hasListenerAccess()
        }
        lifecycle.addObserver(observer)
        onDispose { lifecycle.removeObserver(observer) }
    }
    return enabled
}

@Composable
internal fun MessageSettingsScreen(model: LedgerModel, onBack: () -> Unit, startAtApps: Boolean = false) {
    val context = LocalContext.current
    val settings = model.messageSettings
    var page by rememberSaveable { mutableStateOf(if (startAtApps) "apps" else "") }
    var dayDialog by rememberSaveable { mutableStateOf(false) }
    var help by rememberSaveable { mutableStateOf(false) }
    var version by remember { mutableIntStateOf(0) }
    var smsPermission by remember { mutableStateOf(context.hasMessagePermission(Manifest.permission.RECEIVE_SMS)) }
    var notifyPermission by remember {
        mutableStateOf(Build.VERSION.SDK_INT < 33 || context.hasMessagePermission(Manifest.permission.POST_NOTIFICATIONS))
    }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    DisposableEffect(lifecycle) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                smsPermission = context.hasMessagePermission(Manifest.permission.RECEIVE_SMS)
                notifyPermission = Build.VERSION.SDK_INT < 33 || context.hasMessagePermission(Manifest.permission.POST_NOTIFICATIONS)
            }
        }
        lifecycle.addObserver(observer)
        onDispose { lifecycle.removeObserver(observer) }
    }
    val sms = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
        smsPermission = it
        settings.preferences.edit().putBoolean("sms", it).apply()
        version++
    }
    val notify = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
        notifyPermission = it
        settings.preferences.edit().putBoolean("notify", it).apply()
        version++
    }
    fun back() { if (page.isEmpty() || startAtApps && page == "apps") onBack() else page = "" }
    BackHandler { back() }
    when (page) {
        "apps" -> FinancialApps(settings, ::back)
        "phones", "phrases", "removals" -> MessageRuleScreen(settings, page, ::back)
        else -> Column(Modifier.fillMaxSize()) {
            EditorBar("문자설정", ::back, MoneyNoteText.ScreenTitle)
            Column(Modifier.verticalScroll(rememberScrollState())) {
                key(version) {
                    SettingToggle("SMS 수신 기능", settings.receivesSms && smsPermission) { enabled ->
                        if (enabled && !smsPermission) sms.launch(Manifest.permission.RECEIVE_SMS)
                        else { settings.preferences.edit().putBoolean("sms", enabled).apply(); version++ }
                    }
                    if (!smsPermission) ToolRow("SMS 권한 설정", "기기 설정") { openMessageAppSettings(context) }
                    ToolRow("금융 어플 알림 설정", if (rememberListenerAccess()) "ON" else "OFF") { page = "apps" }
                    SettingToggle("문자 자동 입력", settings.autoEntry) { enabled ->
                        settings.preferences.edit().putBoolean("auto", enabled).apply()
                        version++
                    }
                    SettingToggle("알림바에 문자 수신 알림 표시하기", settings.showsNotification && notifyPermission) { enabled ->
                        if (enabled && Build.VERSION.SDK_INT >= 33 && !notifyPermission) notify.launch(Manifest.permission.POST_NOTIFICATIONS)
                        else { settings.preferences.edit().putBoolean("notify", enabled).apply(); version++ }
                    }
                    Text("자동 입력은 거래와 자산을 확실히 확인할 수 있을 때만 저장합니다.",
                        Modifier.padding(horizontal = 16.dp, vertical = 6.dp), style = MoneyNoteText.Supporting)
                    ToolRow("문자 가져오기 기간 설정", "${settings.importDays}일") { dayDialog = true }
                }
                ToolRow("문자분석 업데이트", "규칙 v$MESSAGE_RULE_VERSION")
                Text("문자분석 규칙은 MONEYNOTE 앱 업데이트로 제공됩니다.", Modifier.padding(16.dp), style = MaterialTheme.typography.bodySmall)
                ToolRow("문자와 자산 연결하기") { help = true }
                ToolRow("수신거부 전화번호 등록") { page = "phones" }
                ToolRow("수신거부 문구 등록") { page = "phrases" }
                ToolRow("문자내용 자동 삭제") { page = "removals" }
            }
        }
    }
    if (dayDialog) MessageDaysDialog("문자 가져오기 기간", settings.importDays, { dayDialog = false }, { "가져올 기본 일수를 입력하세요." }) {
        settings.preferences.edit().putInt("days", it).apply()
        version++
        dayDialog = false
    }
    if (help) MessageAssetHelp { help = false }
}

@Composable
internal fun MessageAssetHelp(onClose: () -> Unit) {
    MoneyNoteDialog("문자와 자산 연결하기", onClose, actions = {
        MoneyNoteButton("확인", onClose, Modifier.fillMaxWidth(), emphasized = true)
    }) {
        Text("자산 → 자산 상세 → 자산정보에서 발신 전화번호, 문자연결어, 금융 어플을 지정하세요. 번호와 연결어는 세미콜론으로 여러 개 등록할 수 있습니다.")
        Text("예시: 전화번호 15880000;15881111, 문자연결어 가족 카드 1234;개인 카드 5678. 같은 번호나 앱이 연결된 여러 자산은 문자에 포함된 카드별 연결어로 구분합니다.")
        Text("금융 어플은 설치된 앱 목록에서 선택하세요. 대상이 여러 개이거나 일치하지 않으면 거래 입력 화면에서 직접 확인할 수 있습니다.")
    }
}

@Composable
private fun MessageRuleScreen(settings: MessageSettings, mode: String, onBack: () -> Unit) {
    var rules by remember(mode) { mutableStateOf(settings.rules(mode)) }
    var editing by rememberSaveable(mode) { mutableStateOf<Int?>(null) }
    var deleting by rememberSaveable(mode) { mutableStateOf<Int?>(null) }
    val phone = mode == "phones"
    val heading = when (mode) {
        "phones" -> "수신거부 전화번호 등록"
        "phrases" -> "수신거부 문구 등록"
        else -> "문자내용 자동 삭제"
    }
    fun publish(value: List<MessageRule>) { settings.setRules(mode, value); rules = value }
    val index = editing
    if (index != null) {
        MessageRuleEditor(heading, phone, rules, index, onBack = { editing = null }) { item ->
            publish(if (index < 0) rules + item else rules.toMutableList().apply { set(index, item) })
            editing = null
        }
        return
    }
    Column {
        EditorBar(heading, onBack, MoneyNoteText.ScreenTitle) {
            EditorIcon("추가", Glyph.Add, true) { editing = -1 }
        }
        Text(when (mode) {
            "phones" -> "등록한 번호에서 온 SMS는 가계부에 등록되지 않습니다."
            "phrases" -> "등록 문구가 들어 있으면 수집하지 않습니다. G마켓;캐시백처럼 등록하면 두 문구가 모두 포함될 때만 수집하지 않습니다."
            else -> "등록 문구는 분석한 거래 내용에서만 제외합니다. 원본 문자와 거래 메모는 보존됩니다."
        }, Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surfaceVariant).padding(16.dp))
        LazyColumn {
            if (rules.isEmpty()) item { EmptyState(Modifier.fillMaxWidth().heightIn(min = 160.dp), Glyph.EmptyBook) }
            items(rules.size) { index ->
                val rule = rules[index]
                Row(verticalAlignment = Alignment.CenterVertically) {
                    ManagedDeleteIcon(true) { deleting = index }
                    Column(Modifier.weight(1f)) {
                        Text(rule.value, style = MoneyNoteText.Body)
                        if (rule.memo.isNotBlank()) Text(rule.memo, style = MaterialTheme.typography.bodySmall)
                    }
                    EditorIcon("수정", Glyph.Edit, true) { editing = index }
                }
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            }
        }
    }

    deleting?.let { index ->
        ConfirmMessageAction("등록 항목을 삭제할까요?", rules.getOrNull(index)?.value.orEmpty(), { deleting = null }) {
            publish(rules.filterIndexed { n, _ -> n != index })
            deleting = null
        }
    }
}

@Composable
private fun MessageRuleEditor(
    heading: String, phone: Boolean, rules: List<MessageRule>, index: Int,
    onBack: () -> Unit, onSave: (MessageRule) -> Unit
) {
    val rule = rules.getOrNull(index)
    var value by rememberSaveable(index) { mutableStateOf(rule?.value.orEmpty()) }
    var memo by rememberSaveable(index) { mutableStateOf(rule?.memo.orEmpty()) }
    var keypad by rememberSaveable(index) { mutableStateOf(phone) }
    val valid = if (phone) normalizePhone(value).isNotBlank() &&
        rules.withIndex().none { (n, item) -> n != index && normalizePhone(item.value) == normalizePhone(value) }
    else ruleParts(value).isNotEmpty() && rules.withIndex().none { (n, item) -> n != index && item.value == value.trim() }
    fun back() { if (keypad) keypad = false else onBack() }
    BackHandler { back() }
    Column(Modifier.fillMaxSize().imePadding()) {
        EditorBar(heading, ::back, MoneyNoteText.ScreenTitle)
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState())) {
            if (phone) {
                EntryField("전화번호", value) { keypad = true }
                OutlinedTextField(memo, { memo = it.take(300) }, Modifier.fillMaxWidth().padding(12.dp), label = { Text("메모") })
            } else OutlinedTextField(value, { value = it.take(300) }, Modifier.fillMaxWidth().padding(12.dp),
                label = { Text("문구") }, singleLine = true)
        }
        MoneyNoteButton("저장하기", { onSave(MessageRule(value.trim(), memo.trim())) }, Modifier.fillMaxWidth().padding(12.dp),
            enabled = valid, emphasized = true)
        if (keypad) InputPanel("전화번호", onClose = { keypad = false }) {
            val keys = listOf("1", "2", "3", "삭제", "4", "5", "6", "-", "7", "8", "9", "+", "", "0", "", "완료")
            keys.chunked(4).forEach { row ->
                PanelGridRow(4, 46.dp) { cell ->
                    val key = row[cell]
                    if (key.isNotEmpty()) Box(Modifier.fillMaxSize().clickable {
                        value = when (key) {
                            "삭제" -> value.dropLast(1)
                            "완료" -> { keypad = false; value }
                            else -> (value + key).take(40)
                        }
                    }, contentAlignment = Alignment.Center) { Text(key, style = MoneyNoteText.Body) }
                }
            }
        }
    }
}

internal data class InstalledMessageApp(val packageName: String, val label: String)

internal fun installedMessageApps(context: Context): List<InstalledMessageApp> {
    val manager = context.packageManager
    val intent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
    return manager.queryIntentActivities(intent, PackageManager.MATCH_ALL).map {
        InstalledMessageApp(it.activityInfo.packageName, it.loadLabel(manager).toString())
    }.distinctBy(InstalledMessageApp::packageName).filterNot { it.packageName == context.packageName }
        .sortedWith(compareBy(String.CASE_INSENSITIVE_ORDER) { it.label })
}

internal fun appLabel(context: Context, packageName: String): String = try {
    context.packageManager.getApplicationLabel(context.packageManager.getApplicationInfo(packageName, 0)).toString()
} catch (_: PackageManager.NameNotFoundException) {
    packageName
}

@Composable
private fun FinancialApps(settings: MessageSettings, onBack: () -> Unit) {
    val context = LocalContext.current
    val access = rememberListenerAccess()
    val installed by produceState(emptyList<InstalledMessageApp>(), access) {
        value = withContext(Dispatchers.IO) { installedMessageApps(context) }
    }
    var registered by remember { mutableStateOf(settings.registeredApps) }
    var enabled by remember { mutableStateOf(settings.enabledApps) }
    var adding by rememberSaveable { mutableStateOf(false) }
    var help by rememberSaveable { mutableStateOf(false) }
    val included = supportedFinanceApps + registered
    Column {
        EditorBar("금융 어플 알림 설정", onBack, MoneyNoteText.ScreenTitle) {
            TextButton(onClick = { help = true }) { Text("?") }
            EditorIcon("어플 추가", Glyph.Add, access) { adding = true }
        }
        ToolRow("어플 알림 접근 설정", if (access) "ON" else "OFF") {
            context.startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))
        }
        LazyColumn {
            items(installed.filter { it.packageName in included && access }, key = InstalledMessageApp::packageName) { app ->
                Row(Modifier.padding(start = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                    AppIcon(app.packageName)
                    Box(Modifier.weight(1f)) {
                        SettingToggle(app.label, app.packageName in enabled) { on ->
                            enabled = if (on) enabled + app.packageName else enabled - app.packageName
                            settings.preferences.edit().putStringSet("enabledApps", enabled).apply()
                        }
                    }
                }
            }
        }
    }
    if (adding && access) MessageAppPicker(installed.filterNot { it.packageName in included }, { adding = false }) { app ->
        registered = registered + app.packageName
        settings.preferences.edit().putStringSet("apps", registered).apply()
        adding = false
    }
    if (help) MoneyNoteDialog("금융 어플 알림 도움말", { help = false }, actions = {
        MoneyNoteButton("확인", { help = false }, Modifier.fillMaxWidth(), emphasized = true)
    }) {
        Text("어플 알림 접근 설정에서 MONEYNOTE를 허용한 뒤, 거래 알림을 받을 앱마다 스위치를 켜세요. 목록에 없는 앱은 + 버튼으로 추가할 수 있습니다.")
        Text("허용한 앱의 금융 거래 알림만 기기에서 분석합니다. 알림 접근을 해제하면 수집이 중단됩니다.")
    }
}

@Composable
internal fun MessageAppPicker(apps: List<InstalledMessageApp>, onClose: () -> Unit,
    onClear: (() -> Unit)? = null, onSelect: (InstalledMessageApp) -> Unit) {
    MoneyNoteDialog("어플 선택", onClose, actions = {
        MoneyNoteButton("닫기", onClose, Modifier.fillMaxWidth(), emphasized = false)
    }) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) { EditorIcon("닫기", Glyph.Close, true, onClose) }
        if (onClear != null) ToolRow("연결 해제", onClick = onClear)
        apps.forEach { app ->
            Row(Modifier.fillMaxWidth().clickable { onSelect(app) }.heightIn(min = 46.dp),
                verticalAlignment = Alignment.CenterVertically) {
                AppIcon(app.packageName)
                Text(app.label, Modifier.padding(start = 8.dp), style = MoneyNoteText.Body)
            }
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
        }
    }
}

@Composable
private fun AppIcon(packageName: String) {
    val context = LocalContext.current
    val icon = remember(packageName) {
        try { context.packageManager.getApplicationIcon(packageName).toBitmap(72, 72).asImageBitmap() }
        catch (_: PackageManager.NameNotFoundException) { null }
    }
    if (icon != null) Image(icon, contentDescription = null, Modifier.size(26.dp))
}

@Composable
internal fun ToolRow(label: String, value: String = "", onClick: (() -> Unit)? = null) {
    Row(Modifier.fillMaxWidth().then(if (onClick == null) Modifier else Modifier.clickable(onClick = onClick))
        .heightIn(min = 46.dp).padding(horizontal = 16.dp, vertical = 5.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(label, Modifier.weight(1f), style = MoneyNoteText.Body)
        if (value.isNotEmpty()) Text(value, color = MaterialTheme.colorScheme.onSurfaceVariant)
        if (onClick != null) LineIcon(Glyph.Right, MaterialTheme.colorScheme.onSurfaceVariant)
    }
    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
}

@Composable
private fun SettingToggle(label: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth().heightIn(min = 46.dp).padding(horizontal = 16.dp),
        verticalAlignment = Alignment.CenterVertically) {
        Text(label, Modifier.weight(1f), style = MoneyNoteText.Body)
        Switch(checked, onChange, colors = moneyNoteSwitchColors())
    }
    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
}

@Composable
private fun MessageDaysDialog(title: String, initial: Int, onClose: () -> Unit, explanation: (Int) -> String, onConfirm: (Int) -> Unit) {
    var text by rememberSaveable(title) { mutableStateOf(initial.toString()) }
    val days = text.toIntOrNull()?.takeIf { it in 1..3650 }
    MoneyNoteDialog(title, onClose, actions = {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            MoneyNoteButton("아니오", onClose, Modifier.weight(1f), emphasized = false)
            MoneyNoteButton("예", { days?.let(onConfirm) }, Modifier.weight(1f), emphasized = true, enabled = days != null)
        }
    }) {
        Text(explanation(days ?: initial), style = MoneyNoteText.Body)
        OutlinedTextField(text, { text = it.filter(Char::isDigit).take(4) }, suffix = { Text("일") },
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number), singleLine = true)
    }
}

@Composable
internal fun ConfirmMessageAction(title: String, body: String, onClose: () -> Unit, onConfirm: () -> Unit) {
    MoneyNoteDialog(title, onClose, actions = {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            MoneyNoteButton("취소", onClose, Modifier.weight(1f), emphasized = false)
            MoneyNoteButton("삭제", onConfirm, Modifier.weight(1f), emphasized = true)
        }
    }) { Text(body, style = MoneyNoteText.Body) }
}
