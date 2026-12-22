package com.heforgor.moneynote.ledger

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.provider.Telephony
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import androidx.core.content.edit
import androidx.room.withTransaction
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

internal val supportedFinanceApps = setOf(
    "com.ibk.android.ionebank", "com.ibk.android.ionebank.company", "com.kbcard.cxh.appcard",
    "com.kbstar.kbbank", "com.nhnent.payapp", "com.naverfin.payapp", "com.samsung.android.spay",
    "com.shinhan.sbanking", "com.shinhan.smartcaremgr", "com.shcard.smartpay", "com.kakao.talk",
    "com.kakaobank.channel", "com.kbankwith.smartbank", "viva.republica.toss",
    "com.wooribank.smart.npib", "com.wooricard.smartapp", "nh.smart.banking",
    "nh.smart.nhallonepay", "com.hanabank.ebk.channel.android.hananbank",
    "com.hanaskcard.paycla", "kr.co.samsungcard.mpocket", "com.hyundaicard.appcard",
    "com.lcacApp", "com.bccard.bcapp"
)

internal data class MessageRule(val value: String, val memo: String = "")

internal class MessageSettings(context: Context) {
    val preferences = context.getSharedPreferences("ledger-message-settings", Context.MODE_PRIVATE)
    val receivesSms get() = preferences.getBoolean("sms", false)
    val autoEntry get() = preferences.getBoolean("auto", false)
    val showsNotification get() = preferences.getBoolean("notify", false)
    val importDays get() = preferences.getInt("days", 30)
    val registeredApps get() = preferences.getStringSet("apps", emptySet()).orEmpty().toSet()
    val enabledApps get() = preferences.getStringSet("enabledApps", emptySet()).orEmpty().toSet()
    val removals get() = rules("removals").map(MessageRule::value)

    fun rules(key: String): List<MessageRule> {
        val encoded = preferences.getString(key, null)
            ?: return if (key == "removals") DEFAULT_REMOVALS.map { MessageRule(it) } else emptyList()
        val values = JSONArray(encoded)
        return List(values.length()) { index ->
            val entry = values.getJSONObject(index)
            MessageRule(entry.getString("value"), entry.optString("memo"))
        }
    }

    fun setRules(key: String, rules: List<MessageRule>) {
        val values = JSONArray()
        rules.forEach { values.put(JSONObject().put("value", it.value).put("memo", it.memo)) }
        preferences.edit { putString(key, values.toString()) }
    }
}

internal fun Context.hasMessagePermission(permission: String): Boolean =
    ContextCompat.checkSelfPermission(this, permission) == PackageManager.PERMISSION_GRANTED

internal fun Context.hasListenerAccess(): Boolean =
    packageName in NotificationManagerCompat.getEnabledListenerPackages(this)

private val collectionScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)


internal class MessageCollection(
    private val context: Context,
    private val database: LedgerDatabase = LedgerDatabase.open(context)
) {
    private val settings = MessageSettings(context)
    private val repository = LedgerRepository(database) { kind ->
        CategoryPreferences(context).read()[kind] ?: true
    }

    suspend fun collect(channel: String, sender: String, receivedAt: Long, raw: String, live: Boolean,
        sourceTimestamp: Long = receivedAt): Boolean {
        if (raw.isBlank() || raw.length > 12_000) return false
        if (live && channel == "sms" && (!settings.receivesSms ||
                !context.hasMessagePermission(Manifest.permission.RECEIVE_SMS))) return false
        if (channel == "app" && (!context.hasListenerAccess() || sender !in settings.enabledApps)) return false
        if (blocksMessage(raw, if (channel == "sms") sender else "",
                settings.rules("phones").map(MessageRule::value), settings.rules("phrases").map(MessageRule::value))) return false
        val parsed = analyzeMessage(raw, receivedAt, settings.removals, sender.takeIf { channel == "app" })
            ?: return false
        val sourceId = messageFingerprint(channel, if (channel == "sms") normalizePhone(sender).ifBlank { sender } else sender,
            sourceTimestamp, raw)
        val id = crossSourceMessageId(raw, parsed).takeUnless { parsed.kind == TradeKind.TRANSFER } ?: sourceId
        val message = LedgerMessage(id, channel, sender, receivedAt, raw)
        val inserted = database.withTransaction {
            val tools = database.tools()
            // Re-analysis can now derive a reference from a previously collected source.
            (id == sourceId || !tools.hasMessage(sourceId)) && tools.insertMessage(message) != -1L
        }
        if (!inserted) return false
        val autoSaved = if (live && settings.autoEntry) try {
            database.withTransaction {
                val draft = assess(message, parsed).draft ?: return@withTransaction false
                repository.saveMessage(id, draft)
                true
            }
        } catch (_: IllegalArgumentException) {
            false
        } else false
        if (live && settings.showsNotification && !autoSaved) notifyInbox()
        return true
    }

    private data class Assessment(val reason: String, val draft: TradeDraft? = null)

    suspend fun reviewReason(message: LedgerMessage, parsed: ParsedMessage?): String {
        if (message.channel == "clipboard") return "붙여넣은 거래는 내용을 확인한 뒤 직접 저장해 주세요."
        val current = parsed ?: return "금융 거래 정보를 분석하지 못했습니다. 원본을 확인해 주세요."
        if (!settings.autoEntry) return "자동 입력이 꺼져 있어 저장되지 않았습니다."
        return assess(message, current).reason
    }

    private suspend fun assess(message: LedgerMessage, parsed: ParsedMessage): Assessment {
        val occurred = parsed.occurredAt ?: return Assessment("거래 일시를 확정하지 못했습니다.")
        val amount = parsed.amount ?: return Assessment("거래 금액 또는 유형을 확정하지 못했습니다.")
        val received = Instant.ofEpochMilli(message.receivedAt).atZone(ZoneId.systemDefault()).toLocalDateTime()
        if (kotlin.math.abs(java.time.temporal.ChronoUnit.HOURS.between(occurred, received)) > 24) {
            return Assessment("수신 시각과 거래 일시의 차이가 커서 확인이 필요합니다.")
        }
        val dao = database.ledger()
        val assets = dao.assetList()
        val profiles = database.assetData().profileList().associateBy(AssetProfile::assetId)
        val assetSettings = AssetSettings(profiles = profiles)
        val transfer = parsed.kind == TradeKind.TRANSFER
        val route = if (transfer) linkedTransferAssets(message, parsed, assets, assetSettings) else null
        if (transfer && route == null) return Assessment("본인 계좌 간 이체 또는 양쪽 자산을 확인하지 못했습니다.")
        val asset = route?.first ?: linkedMessageAsset(message, assets, assetSettings)
            ?: return Assessment("자산 연결이 없거나 여러 자산과 일치합니다.")
        val merchant = normalizedMerchant(parsed.title)
        val category = if (transfer) null else {
            if (merchant.isEmpty()) return Assessment("거래처를 확정하지 못했습니다.")
            val id = dao.messageHistory(parsed.kind)
                .filter { normalizedMerchant(it.title) == merchant }.mapNotNull { it.categoryId }.distinct().singleOrNull()
                ?: return Assessment("거래 이력에서 분류를 하나로 확정하지 못했습니다.")
            val item = dao.category(id)
            val parent = item?.parentId?.let { dao.category(it) }
            if (item?.selectable(parent) != true ||
                (item.parentId != null && CategoryPreferences(context).read()[item.kind] == false)) {
                return Assessment("사용 가능한 분류를 찾지 못했습니다.")
            }
            id
        }
        val day = occurred.toLocalDate()
        val minute = occurred.hour * 60 + occurred.minute
        val epochMinute = day.toEpochDay() * 1440 + minute
        val firstDay = day.minusDays(1).toEpochDay()
        val lastDay = day.plusDays(1).toEpochDay()
        fun nearby(trade: Trade) = kotlin.math.abs(trade.day * 1440 + trade.minute - epochMinute) <= 2
        val possibleDuplicate = dao.messageTradeCandidates(parsed.kind, amount, firstDay, lastDay).any { trade ->
            nearby(trade) && if (transfer) trade.assetId == asset.id && trade.destinationId == route?.second?.id
            else trade.assetId == asset.id || normalizedMerchant(trade.title) == merchant
        } || when {
            transfer -> dao.messageTradeCandidates(TradeKind.EXPENSE, amount, firstDay, lastDay)
                .any { nearby(it) && it.assetId == asset.id } ||
                dao.messageTradeCandidates(TradeKind.INCOME, amount, firstDay, lastDay)
                    .any { nearby(it) && it.assetId == route?.second?.id }
            amount > 0 -> dao.messageTradeCandidates(TradeKind.TRANSFER, amount, firstDay, lastDay)
                .any { nearby(it) && asset.id == if (parsed.kind == TradeKind.INCOME) it.destinationId else it.assetId }
            else -> false
        }
        if (possibleDuplicate) return Assessment("비슷한 거래가 이미 있습니다. 중복 여부를 확인해 주세요.")
        return Assessment("이미 가져온 알림이거나 자동 저장이 완료되지 않았습니다. 내용을 확인해 주세요.",
            TradeDraft(kind = parsed.kind, day = day, time = occurred.toLocalTime(), amount = amount.toString(),
                assetId = asset.id, destinationId = route?.second?.id, categoryId = category, title = parsed.title))
    }

    suspend fun importSms(days: Int): Int {
        require(context.hasMessagePermission(Manifest.permission.READ_SMS)) { "문자 읽기 권한을 허용해 주세요." }
        val resolver = context.contentResolver
        val first = LocalDate.now().minusDays((days - 1).toLong()).atStartOfDay(ZoneId.systemDefault()).toInstant().toEpochMilli()
        val projection = arrayOf(Telephony.Sms.ADDRESS, Telephony.Sms.DATE, Telephony.Sms.BODY, Telephony.Sms.DATE_SENT)
        var count = 0
        try {
            resolver.query(Telephony.Sms.Inbox.CONTENT_URI, projection, "${Telephony.Sms.DATE} >= ?",
                arrayOf(first.toString()), "${Telephony.Sms.DATE} DESC")?.use { messages ->
                while (messages.moveToNext()) {
                    if (collect("sms", messages.getString(0).orEmpty(), messages.getLong(1),
                            messages.getString(2).orEmpty(), live = false,
                            sourceTimestamp = messages.getLong(3).takeIf { it > 0 } ?: messages.getLong(1))) count++
                }
            }
        } catch (_: SecurityException) {
            throw IllegalArgumentException("문자 읽기 권한을 확인해 주세요.")
        }
        return count
    }

    private fun notifyInbox() {
        if (Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) return
        val manager = context.getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(NotificationChannel("ledger-inbox", "문자함", NotificationManager.IMPORTANCE_DEFAULT))
        val launch = context.packageManager.getLaunchIntentForPackage(context.packageName)
        val pending = launch?.let {
            android.app.PendingIntent.getActivity(context, 0, it, android.app.PendingIntent.FLAG_IMMUTABLE)
        }
        val notification = NotificationCompat.Builder(context, "ledger-inbox")
            .setSmallIcon(android.R.drawable.ic_dialog_email)
            .setContentTitle("MONEYNOTE 문자함")
            .setContentText("확인이 필요한 금융 알림이 있습니다.")
            .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
            .setContentIntent(pending).setAutoCancel(true).build()
        try {
            manager.notify(201, notification)
        } catch (_: SecurityException) {
            // The permission can be revoked between the check and delivery.
        }
    }
}

class LedgerSmsReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Telephony.Sms.Intents.SMS_RECEIVED_ACTION ||
            !MessageSettings(context).receivesSms || !context.hasMessagePermission(Manifest.permission.RECEIVE_SMS)) return
        val parts = Telephony.Sms.Intents.getMessagesFromIntent(intent)
        val first = parts.firstOrNull() ?: return
        val pending = goAsync()
        collectionScope.launch {
            try {
                MessageCollection(context.applicationContext).collect("sms", first.originatingAddress.orEmpty(),
                    Instant.now().toEpochMilli(), parts.joinToString("") { it.messageBody.orEmpty() }, live = true,
                    sourceTimestamp = first.timestampMillis)
            } catch (_: android.database.sqlite.SQLiteException) {
                // Raw message content is never logged.
            } finally {
                pending.finish()
            }
        }
    }
}

class LedgerNotificationListener : NotificationListenerService() {
    override fun onNotificationPosted(sbn: StatusBarNotification) {
        if (!hasListenerAccess() || sbn.packageName !in MessageSettings(this).enabledApps ||
            sbn.notification.flags and Notification.FLAG_GROUP_SUMMARY != 0) return
        val extras = sbn.notification.extras
        val title = extras.getCharSequence(Notification.EXTRA_TITLE)?.toString().orEmpty()
        val body = (extras.getCharSequence(Notification.EXTRA_BIG_TEXT) ?: extras.getCharSequence(Notification.EXTRA_TEXT))
            ?.toString().orEmpty()
        if (body.isBlank()) return
        collectionScope.launch {
            try {
                MessageCollection(applicationContext).collect("app", sbn.packageName, sbn.postTime,
                    if (title.isBlank() || body.startsWith(title)) body else "$title\n$body", live = true)
            } catch (_: android.database.sqlite.SQLiteException) {
                // Raw notification content is never logged.
            }
        }
    }
}
