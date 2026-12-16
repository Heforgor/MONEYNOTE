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

internal const val MESSAGE_RULE_VERSION = 1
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
    val institution: String?
)

private val financeType = Regex("부분[ ]*취소|승인[ ]*취소|결제[ ]*취소|취소|승인|결제|입금|출금|이체")
private val amountToken = Regex("(?<![0-9,])([0-9]{1,3}(?:,[0-9]{3})+|[0-9]+)[ \\t]*원")
private val nearbyMarker = Regex("누적|잔액|한도|출금가능|포인트|예정|원거래|기존|취소금액|취소 금액|승인금액|승인 금액|결제금액|결제 금액|이체금액|이체 금액|입금액|출금액")
private val nonTransaction = Regex("인증번호|인증 코드|일회용[ ]*비밀번호|카드번호를 입력|이체[ ]*요청|결제[ ]*요청|결제[ ]*예정|납부[ ]*예정|승인[ ]*거절|결제[ ]*실패|이체[ ]*실패")
private val institutionToken = Regex("KB국민카드|국민카드|KB국민은행|국민은행|신한카드|신한은행|삼성카드|현대카드|롯데카드|하나카드|하나은행|우리카드|우리은행|IBK기업은행|기업은행|NH농협카드|농협은행|BC카드|케이뱅크|카카오뱅크|토스뱅크")
private val dateTimeToken = Regex("(?<![0-9])(?:(20[0-9]{2})[./-])?([0-9]{1,2})[./-]([0-9]{1,2})[. ]*[ \\t]+([0-9]{1,2}):([0-9]{2})(?![0-9])")

internal fun analyzeMessage(body: String, receivedAt: Long, removals: List<String>): ParsedMessage? {
    if (body.isBlank() || nonTransaction.containsMatchIn(body)) return null
    val types = financeType.findAll(body).toList()
    val event = types.firstOrNull { it.value.contains("취소") }
        ?: types.firstOrNull { it.value == "이체" }
        ?: types.firstOrNull() ?: return null
    val kind = when (event.value) {
        "입금" -> TradeKind.INCOME
        "이체" -> TradeKind.TRANSFER
        else -> TradeKind.EXPENSE
    }
    val refund = event.value.contains("취소")
    val amounts = amountToken.findAll(body).mapNotNull { token ->
        val lineStart = body.lastIndexOf('\n', token.range.first - 1) + 1
        val prefix = body.substring(lineStart, token.range.first)
        val marker = nearbyMarker.findAll(prefix).lastOrNull()?.value.orEmpty()
        if (marker in listOf("누적", "잔액", "한도", "출금가능", "포인트", "예정", "원거래", "기존")) null
        else token to marker
    }.toList()
    if (amounts.isEmpty() && !amountToken.containsMatchIn(body)) return null
    val labeled = amounts.filter { (_, marker) -> if (refund) marker.startsWith("취소") else marker.isNotEmpty() }
    val amount = (if (labeled.isEmpty()) amounts.singleOrNull() else labeled.singleOrNull())?.first
    val value = amount?.groupValues?.get(1)?.replace(",", "")?.let(::parseAmount)
    val received = Instant.ofEpochMilli(receivedAt).atZone(ZoneId.systemDefault()).toLocalDateTime()
    val dateCandidates = dateTimeToken.findAll(body).filter { token ->
        val lineStart = body.lastIndexOf('\n', token.range.first - 1) + 1
        val prefix = body.substring(lineStart, token.range.first)
        !prefix.contains("원거래") && !prefix.contains("원승인")
    }.toList()
    val occurredAt = dateCandidates.singleOrNull()?.let { token ->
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
    val institution = institutionToken.find(body)?.value
    val titleLine = body.lineSequence().map(String::trim).lastOrNull { line ->
        line.length in 2..100 && line.any(Char::isLetter) && !amountToken.containsMatchIn(line) &&
            !dateTimeToken.containsMatchIn(line) && !financeType.containsMatchIn(line) &&
            !line.startsWith("[") && (institution == null || !line.contains(institution))
    }.orEmpty()
    val title = removals.fold(titleLine) { current, word ->
        if (word.isBlank()) current else current.replace(word, "", ignoreCase = true)
    }.trim().take(300)
    return ParsedMessage(kind, if (refund) value?.let { -it } else value, occurredAt, title, institution)
}

internal fun linkedMessageAsset(
    message: LedgerMessage, assets: List<Asset>, settings: AssetSettings
): Asset? {
    val matches = assets.filter { asset ->
        if (!settings.visible(asset)) return@filter false
        val profile = settings.profile(asset.id)
        val keywordMatches = ruleParts(profile.smsKeyword).any { message.body.contains(it, ignoreCase = true) }
        val sourceMatches = when (message.channel) {
            "sms" -> normalizePhone(message.sender).takeIf(String::isNotEmpty)?.let { sender ->
                ruleParts(profile.phone).any { normalizePhone(it) == sender }
            } == true
            "app" -> profile.app == message.sender
            "clipboard" -> keywordMatches
            else -> false
        }
        sourceMatches && (profile.smsKeyword.isBlank() || keywordMatches)
    }
    val specific = matches.filter { ruleParts(settings.profile(it.id).smsKeyword).isNotEmpty() }
    return (specific.ifEmpty { matches }).singleOrNull()
}
