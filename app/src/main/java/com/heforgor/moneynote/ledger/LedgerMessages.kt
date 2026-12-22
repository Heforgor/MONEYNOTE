package com.heforgor.moneynote.ledger

import androidx.room.Dao
import androidx.room.Entity
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import kotlinx.coroutines.flow.Flow
import java.security.MessageDigest
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.temporal.ChronoUnit

internal const val MESSAGE_RULE_VERSION = 2
internal val DEFAULT_REMOVALS = listOf("감사합니다.", "사용", "승인", "정상", "내역")

@Entity(tableName = "ledger_messages")
internal data class LedgerMessage(
    @PrimaryKey val id: String,
    val channel: String,
    val sender: String,
    val receivedAt: Long,
    val body: String,
    val pending: Boolean = true
)

@Entity(tableName = "favorite_trades")
internal data class FavoriteTrade(
    @PrimaryKey val sourceId: String,
    val kind: TradeKind,
    val amount: String,
    val categoryId: String?,
    val assetId: String?,
    val destinationId: String?,
    val title: String,
    val memo: String,
    val tagIds: String,
    val position: Int
) {
    fun draft() = TradeDraft(kind = kind, amount = amount, categoryId = categoryId, assetId = assetId,
        destinationId = destinationId, title = title, memo = memo, tagIds = tagIds.split(',').filter(String::isNotBlank).toSet())

    companion object {
        fun from(draft: TradeDraft, position: Int) = FavoriteTrade(draft.id, draft.kind, draft.amount, draft.categoryId,
            draft.assetId, draft.destinationId, draft.title, draft.memo, draft.tagIds.joinToString(","), position)
    }
}

@Dao
internal interface LedgerToolsDao {
    @Query("SELECT * FROM ledger_messages WHERE pending = 1 ORDER BY receivedAt DESC, id")
    fun observeMessages(): Flow<List<LedgerMessage>>

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertMessage(message: LedgerMessage): Long

    @Query("SELECT EXISTS(SELECT 1 FROM ledger_messages WHERE id = :id)")
    suspend fun hasMessage(id: String): Boolean

    @Query("UPDATE ledger_messages SET pending = 0, sender = '', body = '' WHERE id IN (:ids) AND pending = 1")
    suspend fun consumeMessages(ids: List<String>): Int

    @Query("SELECT * FROM favorite_trades ORDER BY position, sourceId")
    fun observeFavorites(): Flow<List<FavoriteTrade>>

    @Query("SELECT * FROM favorite_trades ORDER BY position, sourceId")
    suspend fun favorites(): List<FavoriteTrade>

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertFavorite(favorite: FavoriteTrade)

    @Query("DELETE FROM favorite_trades WHERE sourceId = :id")
    suspend fun deleteFavorite(id: String)

    @Query("UPDATE favorite_trades SET position = :position WHERE sourceId = :id")
    suspend fun orderFavorite(id: String, position: Int)
}

internal fun messageFingerprint(channel: String, sender: String, receivedAt: Long, body: String): String {
    val bytes = MessageDigest.getInstance("SHA-256").digest("$channel\u0000$sender\u0000$receivedAt\u0000$body".toByteArray())
    return bytes.joinToString("") { "%02x".format(it.toInt() and 255) }
}

private val approvalNumber = Regex("(?:승인번호|거래번호)[ :：#]*([A-Za-z0-9]{8,32})(?![A-Za-z0-9])")
private val cancellationNumber = Regex("취소[ ]*(?:승인번호|거래번호|번호)[ :：#]*([A-Za-z0-9]{8,32})(?![A-Za-z0-9])")

internal fun crossSourceMessageId(body: String, parsed: ParsedMessage): String? {
    val amount = parsed.amount ?: return null
    val day = parsed.occurredAt?.toLocalDate() ?: return null
    val institution = when (parsed.institution) {
        "KB국민카드" -> "국민카드"
        "KB국민은행" -> "국민은행"
        else -> parsed.institution ?: return null
    }
    val pattern = if (amount < 0) cancellationNumber else approvalNumber
    val reference = pattern.findAll(body).map { it.groupValues[1].uppercase(java.util.Locale.ROOT) }
        .distinct().toList().singleOrNull() ?: return null
    return messageFingerprint("reference", institution, day.toEpochDay(), "${parsed.kind}:$amount:$reference")
}

internal fun normalizePhone(value: String): String {
    val digits = value.filter { it in '0'..'9' }
    return if (value.trimStart().startsWith("+82") && digits.length > 9) "0" + digits.drop(2) else digits
}

internal fun ruleParts(value: String): List<String> =
    value.split(';').map(String::trim).filter(String::isNotEmpty)

internal fun blocksMessage(body: String, sender: String, phones: List<String>, phrases: List<String>): Boolean {
    val normalized = normalizePhone(sender)
    return (normalized.isNotEmpty() && phones.any { normalizePhone(it) == normalized }) ||
        phrases.any { rule -> ruleParts(rule).let { it.isNotEmpty() && it.all { part -> body.contains(part, true) } } }
}

internal data class ParsedMessage(
    val kind: TradeKind,
    val amount: Long?,
    val occurredAt: LocalDateTime?,
    val title: String,
    val institution: String?,
    val ownTransfer: Boolean = false
)

private val financeEvent = Regex("부분\\s*취소|(?:승인|결제)\\s*취소|취소|환불|승인|결제|입금|출금|이체|송금")
private val standaloneEvent = Regex("^(?:(?:본인|내)\\s*계좌(?:\\s*간)?\\s*)?(?:부분\\s*취소|(?:승인|결제)\\s*취소|취소|환불|승인|결제|입금|출금|이체|송금)(?:\\s*완료)?$")
private val ownAccount = Regex("(?:본인|내)\\s*계좌(?:\\s*간)?\\s*(?:이체|송금)")
private const val NUMBER = "[0-9]{1,3}(?:,[0-9]{3})+|[0-9]+"
private val amountToken = Regex("(?<![0-9,])($NUMBER)[ \\t]*원")
private val bareAmount = Regex("^(?<amount>$NUMBER)$")
private val labeledAmount = Regex("^\\s*(?<event>부분\\s*취소|취소|환불|승인|결제|입금|출금|이체|송금)\\s*(?:금액|액)\\s*[:：]?\\s*(?<amount>$NUMBER)(?:\\s*원)?\\s*$")
private val nearbyMarker = Regex("누적|잔액|한도|출금가능|포인트|예정|원거래|기존|수수료|(?:취소|환불|승인|결제|이체|송금|입금|출금)\\s*(?:금액|액)")
private val excludedAmountMarkers = setOf("누적", "잔액", "한도", "출금가능", "포인트", "예정", "원거래", "기존", "수수료")
private val nonTransaction = Regex("\\(광고\\)|\\[광고]|인증번호|인증 코드|일회용\\s*비밀번호|카드번호를 입력|(?:이체|결제|송금)\\s*요청|(?:결제|납부)\\s*예정|(?:승인|결제|이체|송금)\\s*(?:거절|실패)")
private val institutionToken = Regex("KB국민카드|국민카드|KB국민은행|국민은행|신한카드|신한은행|삼성카드|현대카드|롯데카드|하나카드|하나은행|우리카드|우리은행|IBK기업은행|기업은행|NH농협카드|NH농협은행|농협은행|BC카드|케이뱅크|카카오뱅크|토스뱅크|삼성\\s*(?:월렛|페이)|네이버\\s*페이|카카오\\s*페이|토스페이|PAYCO", RegexOption.IGNORE_CASE)
private val bankHeader = Regex("(?m)^\\s*\\[(KB|신한|우리|하나|NH|농협|IBK)]", RegexOption.IGNORE_CASE)
private val bankNames = mapOf("KB" to "KB국민은행", "신한" to "신한은행", "우리" to "우리은행",
    "하나" to "하나은행", "NH" to "농협은행", "농협" to "농협은행", "IBK" to "IBK기업은행")
private val walletApps = setOf("com.samsung.android.spay", "com.naverfin.payapp", "com.nhnent.payapp", "viva.republica.toss")
private val appInstitutions = mapOf(
    "com.samsung.android.spay" to "삼성 월렛", "com.naverfin.payapp" to "네이버페이",
    "com.nhnent.payapp" to "PAYCO", "viva.republica.toss" to "토스",
    "com.kbcard.cxh.appcard" to "KB국민카드", "com.kbstar.kbbank" to "KB국민은행",
    "com.kakaobank.channel" to "카카오뱅크", "com.kbankwith.smartbank" to "케이뱅크",
    "com.ibk.android.ionebank" to "IBK기업은행", "com.shinhan.sbanking" to "신한은행",
    "com.wooribank.smart.npib" to "우리은행", "nh.smart.banking" to "농협은행",
    "com.hanabank.ebk.channel.android.hananbank" to "하나은행"
)
private val dateTimeToken = Regex("(?<![0-9])(?:(20[0-9]{2})[./-])?([0-9]{1,2})[./-]([0-9]{1,2})[. ]*[ \\t]+([0-9]{1,2}):([0-9]{2})(?![0-9])")
private val accountLabels = Regex("^(?:출금|입금)\\s*계좌\\s*[:：]?\\s*(.*)$")
private val maskedId = Regex("(?<![0-9*])(?:[0-9][ -]?){0,16}[*•×]{2,}(?:[ -]?[0-9]){2,8}(?![0-9*])")
private val titleField = Regex("^(?:가맹점명?|거래처|사용처|보낸\\s*분|받는\\s*분|적요)\\s*[:：]\\s*(.+)$")

internal fun normalizedMerchant(title: String): String = java.text.Normalizer
    .normalize(title, java.text.Normalizer.Form.NFKC)
    .lowercase(java.util.Locale.ROOT).filter(Char::isLetterOrDigit)

internal fun analyzeMessage(body: String, receivedAt: Long, removals: List<String>, senderApp: String? = null): ParsedMessage? {
    if (body.isBlank() || nonTransaction.containsMatchIn(body)) return null
    val lines = body.lineSequence().map(String::trim).filter(String::isNotEmpty).toList()
    val parsedAmounts = lines.map { line ->
        val brand = institutionToken.find(line)?.takeIf { it.range.first == 0 }
            ?: bankHeader.find(line)?.takeIf { it.range.first == 0 }
        val fields = if (brand == null) line else line.substring(brand.range.last + 1).trimStart()
        labeledAmount.matchEntire(fields)
    }
    val institution = institutionToken.find(body)?.value
        ?: bankHeader.find(body)?.groupValues?.get(1)?.uppercase(java.util.Locale.ROOT)?.let(bankNames::get)
        ?: appInstitutions[senderApp]
    val eventLines = lines.filterNot { accountLabels.matches(it) || it.contains("원거래") || it.contains("원승인") }
    val events = eventLines.flatMap { financeEvent.findAll(it).map(MatchResult::value).toList() }
    val preferredEvents = eventLines.filter(standaloneEvent::matches).mapNotNull { financeEvent.find(it)?.value }.distinct()
    val ownTransfer = ownAccount.containsMatchIn(body)
    val labeledEvents = parsedAmounts.mapNotNull { it?.groups?.get("event")?.value }.distinct()
    val event = events.firstOrNull { it.contains("취소") || it == "환불" }
        ?: preferredEvents.singleOrNull()
        ?: labeledEvents.singleOrNull()
        ?: events.firstOrNull { it == "이체" || it == "송금" }
        ?: events.firstOrNull() ?: return null
    val kind = when {
        ownTransfer || event == "이체" || event == "송금" -> TradeKind.TRANSFER
        event == "입금" -> TradeKind.INCOME
        else -> TradeKind.EXPENSE
    }
    val refund = event.contains("취소") || event == "환불"
    val parsedTime = dateTimeToken.findAll(body).filter { token ->
        val lineStart = body.lastIndexOf('\n', token.range.first - 1) + 1
        val prefix = body.substring(lineStart, token.range.first)
        !prefix.contains("원거래") && !prefix.contains("원승인")
    }.toList()
    val wonAmounts = lines.flatMap { line ->
        if (accountLabels.matches(line)) emptyList()
        else amountToken.findAll(line).mapNotNull { token ->
            if (maskedId.findAll(line).any { token.range.first in it.range }) return@mapNotNull null
            val marker = nearbyMarker.findAll(line.substring(0, token.range.first)).lastOrNull()?.value.orEmpty()
            if (marker in excludedAmountMarkers) null else token.groupValues[1] to marker
        }.toList()
    }
    // A unitless number is only an amount directly below a standalone event,
    // or in an explicit amount field. Account numbers and balance rows stay out.
    val structured = lines.mapIndexedNotNull { index, line ->
        if (parsedAmounts[index] != null) return@mapIndexedNotNull parsedAmounts[index]?.let {
            it.groups["amount"]!!.value to it.groups["event"]!!.value
        }
        val prior = lines.getOrNull(index - 1)?.takeIf(standaloneEvent::matches)
        val value = bareAmount.matchEntire(line)?.groups?.get("amount")?.value
        if (prior != null && value != null && (',' in value || value.length <= 6)) value to prior else null
    }
    val labeled = structured.ifEmpty { wonAmounts.filter { (_, marker) -> marker.isNotEmpty() } }
    val candidates = if (refund && labeled.isNotEmpty()) {
        labeled.filter { (_, marker) -> marker.contains("취소") || marker.contains("환불") }
    } else labeled.ifEmpty { wonAmounts }
    val clearType = (preferredEvents + labeledEvents).map { it == "입금" }.distinct().size <= 1 || ownTransfer
    val value = candidates.singleOrNull()?.first?.replace(",", "")?.let(::parseAmount)?.takeIf { clearType }
    val meaningful = structured.isNotEmpty() || wonAmounts.isNotEmpty() ||
        (institution != null && (parsedTime.isNotEmpty() || preferredEvents.isNotEmpty() ||
            lines.any { maskedId.containsMatchIn(it) } || parsedAmounts.any { it != null }))
    if (!meaningful || (institution == null && parsedTime.isEmpty() && structured.isEmpty() &&
        preferredEvents.isEmpty() && !lines.any { it.contains("금액") })) return null
    val received = Instant.ofEpochMilli(receivedAt).atZone(ZoneId.systemDefault()).toLocalDateTime()
    val occurredAt = parsedTime.singleOrNull()?.let { token ->
        runCatching {
            val (year, month, day, hour, minute) = token.destructured
            val defaultYear = received.year
            val date = if (year.isNotEmpty()) LocalDate.of(year.toInt(), month.toInt(), day.toInt()) else
                (defaultYear - 1..defaultYear + 1).mapNotNull {
                    runCatching { LocalDate.of(it, month.toInt(), day.toInt()) }.getOrNull()
                }.minBy { kotlin.math.abs(ChronoUnit.DAYS.between(received.toLocalDate(), it)) }
            date.atTime(hour.toInt(), minute.toInt())
        }.getOrNull()
    }
    val explicitTitle = lines.mapNotNull { titleField.matchEntire(it)?.groupValues?.get(1) }.singleOrNull()
    val titleLine = explicitTitle ?: lines.lastOrNull { line ->
        line.length in 2..100 && line.any(Char::isLetter) && !amountToken.containsMatchIn(line) &&
            !dateTimeToken.containsMatchIn(line) && !financeEvent.containsMatchIn(line) &&
            !line.startsWith("[") && !nearbyMarker.containsMatchIn(line) &&
            !accountLabels.matches(line) && !maskedId.containsMatchIn(line) && !institutionToken.containsMatchIn(line)
    }.orEmpty()
    val title = removals.fold(titleLine) { current, word ->
        if (word.isBlank()) current else current.replace(word, "", ignoreCase = true)
    }.trim().take(300)
    return ParsedMessage(kind, if (refund) value?.let { -it } else value, occurredAt, title, institution, ownTransfer)
}

internal fun linkedTransferAssets(
    message: LedgerMessage, parsed: ParsedMessage, assets: List<Asset>, settings: AssetSettings
): Pair<Asset, Asset>? {
    if (!parsed.ownTransfer) return null
    fun account(label: String): Asset? {
        val field = Regex("(?m)^\\s*$label\\s*계좌\\s*[:：]?\\s*(.+)$")
            .findAll(message.body).map { it.groupValues[1].trim() }.singleOrNull() ?: return null
        val ids = maskedId.findAll(field).map { it.value.replace(Regex("[ -]"), "") }.toSet()
        if (ids.isEmpty()) return null
        return assets.filter { asset ->
            settings.visible(asset) && ruleParts(settings.profile(asset.id).smsKeyword).any { keyword ->
                maskedId.findAll(keyword).any { it.value.replace(Regex("[ -]"), "") in ids }
            }
        }.singleOrNull()
    }
    val out = account("출금") ?: return null
    val incoming = account("입금") ?: return null
    return (out to incoming).takeIf { out.id != incoming.id &&
        listOf(out, incoming).any { matchesMessageSource(message, settings.profile(it.id)) } }
}

private fun matchesMessageSource(message: LedgerMessage, profile: AssetProfile): Boolean = when (message.channel) {
    "sms" -> normalizePhone(message.sender).takeIf(String::isNotEmpty)?.let { sender ->
        ruleParts(profile.phone).any { normalizePhone(it) == sender }
    } == true
    "app" -> profile.app == message.sender
    else -> false
}

internal fun linkedMessageAsset(
    message: LedgerMessage, assets: List<Asset>, settings: AssetSettings
): Asset? {
    val identifiers = maskedId.findAll(message.body).map { it.value.replace(Regex("[ -]"), "") }.toSet()
    val matches = assets.filter { asset ->
        if (!settings.visible(asset)) return@filter false
        val profile = settings.profile(asset.id)
        val keywordMatches = ruleParts(profile.smsKeyword).any { keyword ->
            val identifier = maskedId.matchEntire(keyword)
            when {
                identifier != null -> identifier.value.replace(Regex("[ -]"), "") in identifiers
                keyword.all { it in '0'..'9' } -> keyword.length >= 3 && identifiers.any { it.endsWith(keyword) }
                else -> message.body.contains(keyword, ignoreCase = true)
            }
        }
        val sourceMatches = if (message.channel == "clipboard") keywordMatches else matchesMessageSource(message, profile)
        sourceMatches && (profile.smsKeyword.isBlank() || keywordMatches)
    }
    val specific = matches.filter { ruleParts(settings.profile(it.id).smsKeyword).isNotEmpty() }
    if (matches.isNotEmpty()) return (specific.ifEmpty { matches }).singleOrNull()
    if (message.channel != "app" || message.sender !in walletApps || identifiers.isEmpty()) return null
    return assets.filter { asset ->
        settings.visible(asset) && ruleParts(settings.profile(asset.id).smsKeyword).any { keyword ->
            maskedId.matches(keyword) && keyword.replace(Regex("[ -]"), "") in identifiers
        }
    }.singleOrNull()
}
