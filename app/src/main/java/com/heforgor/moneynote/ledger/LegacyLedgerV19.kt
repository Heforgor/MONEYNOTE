package com.heforgor.moneynote.ledger

import android.content.ContentValues
import android.database.Cursor
import android.database.sqlite.SQLiteDatabase
import androidx.sqlite.db.SupportSQLiteDatabase
import java.math.BigInteger
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

internal data class LegacyTransferPair(val id: String, val first: Trade, val second: Trade)

internal data class LegacyConversion(
    val sourceTrades: Int,
    val assets: List<Asset>,
    val categories: List<Category>,
    val tags: List<Tag>,
    val memos: List<DayMemo>,
    val trades: List<Trade>,
    val links: List<TradeTag>,
    val pending: List<LegacyTransferPair>,
    val omitted: Map<String, Int>
) {
    val audit: BackupAudit
        get() {
            val total = totals(trades)
            return BackupAudit(
                mapOf("assets" to assets.size, "categories" to categories.size, "tags" to tags.size,
                    "day_memos" to memos.size, "trades" to trades.size, "trade_tags" to links.size,
                    "trade_photos" to 0, "budgets" to 0),
                total.income, total.expense,
                trades.filter { it.kind == TradeKind.TRANSFER }
                    .fold(BigInteger.ZERO) { sum, item -> sum + item.amount.toBigInteger() },
                assets.associate { it.id to balance(it, trades) }
            )
        }

    fun resolve(outgoing: Map<String, String>): LegacyConversion {
        val aliases = mutableMapOf<String, String>()
        val transfers = pending.map { pair ->
            val source = outgoing[pair.id]
            val trade = listOf(pair.first, pair.second).singleOrNull { it.assetId == source }
                ?: throw IllegalArgumentException("복원할 이체의 출금 자산을 선택해 주세요.")
            aliases[pair.first.id] = trade.id
            aliases[pair.second.id] = trade.id
            trade
        }
        return copy(
            trades = trades + transfers, pending = emptyList(),
            links = links.map { it.copy(tradeId = aliases[it.tradeId] ?: it.tradeId) }.distinct()
        )
    }

    fun insertInto(db: SupportSQLiteDatabase) {
        require(pending.isEmpty()) { "확인되지 않은 이체가 있습니다." }
        for (asset in assets) db.addRow("assets", "id" to asset.id, "kind" to asset.kind.name,
            "name" to asset.name, "openingBalance" to asset.openingBalance, "orderIndex" to asset.orderIndex,
            "active" to asset.active)
        for (category in categories.sortedBy { it.parentId != null }) db.addRow("categories",
            "id" to category.id, "kind" to category.kind.name, "name" to category.name, "icon" to category.icon,
            "orderIndex" to category.orderIndex, "parentId" to category.parentId,
            "subcategories" to category.subcategories, "active" to category.active)
        for (tag in tags) db.addRow("tags", "id" to tag.id, "name" to tag.name, "active" to tag.active)
        for (memo in memos) db.addRow("day_memos", "id" to memo.id, "day" to memo.day, "title" to memo.title,
            "body" to memo.body, "color" to memo.color.name, "pinned" to memo.pinned,
            "createdAt" to memo.createdAt, "updatedAt" to memo.updatedAt)
        for (trade in trades) db.addRow("trades", "id" to trade.id, "kind" to trade.kind.name,
            "day" to trade.day, "minute" to trade.minute, "amount" to trade.amount,
            "assetId" to trade.assetId, "destinationId" to trade.destinationId, "categoryId" to trade.categoryId,
            "title" to trade.title, "memo" to trade.memo, "revision" to trade.revision)
        for (link in links) db.addRow("trade_tags", "tradeId" to link.tradeId, "tagId" to link.tagId)
    }

    private fun SupportSQLiteDatabase.addRow(table: String, vararg columns: Pair<String, Any?>) {
        val row = ContentValues(columns.size)
        for ((key, value) in columns) {
            when (value) {
                null -> row.putNull(key)
                is String -> row.put(key, value)
                is Int -> row.put(key, value)
                is Long -> row.put(key, value)
                is Boolean -> row.put(key, value)
                else -> error("지원하지 않는 내부 값 형식입니다.")
            }
        }
        insert(table, SQLiteDatabase.CONFLICT_ABORT, row)
    }
}

private data class LegacyGroup(val type: Int, val active: Boolean)
private data class LegacyCurrency(val krw: Boolean, val main: Boolean)
private data class LegacyLeg(val group: String, val code: Int, val trade: Trade, val stamp: Long)
private val koreaZone = ZoneId.of("Asia/Seoul")

internal fun importLegacyV19(source: SQLiteDatabase): LegacyConversion {
    val tables = source.rows("SELECT name FROM sqlite_master WHERE type='table' AND sql LIKE 'CREATE TABLE%'") {
        it.getString(0).uppercase(java.util.Locale.ROOT)
    }.toSet()
    require(setOf("INOUTCOME", "ASSETS", "ASSETGROUP", "ZCATEGORY", "CURRENCY",
        "TAG", "TX_TAG", "MEMO", "ANDROID_METADATA").all(tables::contains)) {
        "편한가계부 버전 19의 필수 테이블이 없습니다."
    }
    val korean = source.rows("SELECT locale FROM android_metadata") { it.getString(0) }
        .any { it in setOf("ko", "ko_KR", "ko-KR") }
    require(korean || source.count("INOUTCOME", "COALESCE(IS_DEL,0)=0") == 0) {
        "원본 시간대를 확인할 수 없습니다. 한국 시간 형식의 편한가계부 백업만 지원합니다."
    }
    val skipped = linkedMapOf<String, Int>()
    fun report(label: String, count: Int = 1) {
        if (count > 0) skipped[label] = skipped.getOrDefault(label, 0) + count
    }

    val currencies = source.rows("SELECT uid, ISO, IS_MAIN_CURRENCY, IS_DEL FROM CURRENCY") {
        it.uid(0) to LegacyCurrency(it.getString(1) == "KRW" && it.getInt(3) == 0, it.getInt(2) == 1)
    }.uniqueMap()
    val main = currencies.values.singleOrNull { it.main }
    fun isKrw(id: String?): Boolean = (if (id == null) main else currencies[id])?.krw == true
    report("기타 통화 설정", currencies.values.count { !it.krw })
    val groups = source.rows("SELECT uid, TYPE, IS_DEL FROM ASSETGROUP") {
        it.uid(0) to LegacyGroup(it.getInt(1), it.getInt(2) == 0)
    }.uniqueMap()
    report("독립 자산 그룹 설정", groups.size)

    // In the supplied v19 schema, the group labels corroborate bank 1, card 2 and cash 11.
    // ASSETS stores configuration flags here; there is no opening balance column in this schema.
    val seenAssets = hashSetOf<String>()
    val assets = source.rows(
        """SELECT uid, NIC_NAME, ORDERSEQ, groupUid, currencyUid, cardAssetUid, CARD_DAY_FIN,
            CARD_DAY_PAY, IS_TRANS_EXPENSE, IS_CARD_AUTO_PAY, ZDATA, ZDATA1, ZDATA2 FROM ASSETS ORDER BY ORDERSEQ, ID"""
    ) { row ->
        val id = row.uid(0)
        require(seenAssets.add(id)) { "원본에 중복 자산 UID가 있습니다." }
        val group = groups[row.ref(3)] ?: throw IllegalArgumentException("자산 그룹 연결이 끊겨 있습니다.")
        val kind = when (group.type) {
            1 -> AssetKind.BANK
            2 -> AssetKind.CARD
            11 -> AssetKind.CASH
            else -> null
        }
        if (kind == null || !isKrw(row.ref(4))) {
            report("미지원 자산 유형·외화 자산")
            null
        } else {
            if (kind == AssetKind.CARD &&
                (row.ref(5) != null || row.ref(6) != null || row.ref(7) != null || row.getInt(9) != 0)) {
                report("카드 정산일·결제일·연결 설정")
            }
            if (row.getInt(8) != 0 || (10..12).any { row.ref(it) != null }) {
                report("자산의 추가 설정")
            }
            Asset(id, kind, row.getString(1).orEmpty(), 0L, row.getInt(2), group.active)
        }
    }.filterNotNull()
    val assetIds = assets.mapTo(hashSetOf()) { it.id }

    val initialCategories = source.rows(
        "SELECT uid, NAME, ORDERSEQ, TYPE, pUid, C_IS_DEL FROM ZCATEGORY ORDER BY ORDERSEQ, ID"
    ) { row ->
        val id = row.uid(0)
        val kind = when (row.getInt(3)) {
            0 -> TradeKind.INCOME
            1 -> TradeKind.EXPENSE
            else -> null
        }
        id to kind?.let {
            Category(id, it, row.getString(1).orEmpty(), "", row.getInt(2), row.ref(4), active = row.getInt(5) == 0)
        }
    }.uniqueMap()
    val supported = initialCategories.values.filterNotNull().associateBy { it.id }
    val categories = supported.values.filter { item ->
        val parentId = item.parentId ?: return@filter true
        val parent = supported[parentId]
        parent?.kind == item.kind && parent.parentId == null
    }.let { supportedTree ->
        val parents = supportedTree.mapNotNull { it.parentId }.toSet()
        supportedTree.map { it.copy(subcategories = it.id in parents) }
    }
    report("미지원 분류 유형·계층", initialCategories.size - categories.size)
    val categoryById = categories.associateBy { it.id }
    val tags = source.rows("SELECT uid, name, isDel FROM TAG ORDER BY orderSeq, id") {
        Tag(it.uid(0), it.getString(1).orEmpty(), it.getInt(2) == 0)
    }.also { records ->
        require(records.map { it.id }.distinct().size == records.size) { "원본에 중복 태그 UID가 있습니다." }
    }
    val tagIds = tags.filter { it.active }.mapTo(hashSetOf()) { it.id }

    val trades = mutableListOf<Trade>()
    val legs = mutableListOf<LegacyLeg>()
    val seenTrades = hashSetOf<String>()
    source.readRows(
        """SELECT uid, assetUid, toAssetUid, ctgUid, DO_TYPE, ZMONEY, IN_ZMONEY, AMOUNT_ACCOUNT,
            WDATE, ZDATE, ZCONTENT, txUidTrans, currencyUid, txUidFee, cardDivideUid FROM INOUTCOME
            WHERE COALESCE(IS_DEL,0)=0 ORDER BY AID"""
    ).use { rows ->
        while (rows.moveToNext()) {
            val id = rows.uid(0)
            require(seenTrades.add(id)) { "원본에 중복 거래 UID가 있습니다." }
            val asset = rows.ref(1)
            val destination = rows.ref(2)
            val category = rows.ref(3)
            val code = rows.getString(4)?.toIntOrNull()
            val transfer = code == 3 || code == 4
            val kind = when (code) {
                0 -> TradeKind.INCOME
                1 -> TradeKind.EXPENSE
                3, 4 -> TradeKind.TRANSFER
                else -> null
            }
            if (kind == null) { report("미지원 거래 유형"); continue }
            if (!isKrw(rows.ref(12))) { report("외화 거래"); continue }
            require(asset in seenAssets && (!transfer || destination in seenAssets)) { "원본 거래의 자산 연결이 끊겨 있습니다." }
            if (asset !in assetIds || (transfer && destination !in assetIds)) {
                report("미지원 자산에 연결된 거래")
                continue
            }
            val amount = rows.exactWon(5)
            if (amount == null || (6..7).any { column ->
                    rows.ref(column) != null && rows.exactWon(column) != amount
                }) {
                report("일치하지 않는 원화 금액의 거래")
                continue
            }
            val date = rows.getString(8)?.let(::parseLegacyDay)
            val stamp = rows.getString(9)?.toLongOrNull()
            val local = stamp?.let { Instant.ofEpochMilli(it).atZone(koreaZone) }
            require(date != null && local != null && date == local.toLocalDate()) {
                "원본 거래 날짜와 한국 시간대의 시각이 일치하지 않습니다."
            }
            if (!transfer) {
                require(destination == null && rows.ref(11) == null) { "원본 거래와 이체 관계가 모순됩니다." }
                if (category != null) {
                    require(initialCategories.containsKey(category)) { "원본 거래의 분류 연결이 끊겨 있습니다." }
                    if (category !in categoryById) { report("미지원 분류에 연결된 거래"); continue }
                    require(categoryById[category]?.kind == kind) { "원본 거래 유형과 분류 유형이 일치하지 않습니다." }
                }
            } else {
                require(asset != destination && category == null && rows.ref(11) != null) {
                    "원본 이체의 자산 또는 상대 행 연결이 유효하지 않습니다."
                }
            }
            if (rows.ref(13) != null) report("이체 수수료 연결 설정")
            if (rows.ref(14) != null) report("카드 할부 연결 설정")
            val trade = Trade(id, kind, date.toEpochDay(), local.hour * 60 + local.minute, amount,
                requireNotNull(asset), if (transfer) destination else null, category, rows.getString(10).orEmpty(), "", 1L)
            if (transfer) legs += LegacyLeg(requireNotNull(rows.ref(11)), requireNotNull(code), trade, requireNotNull(stamp))
            else trades += trade
        }
    }
    val pending = legs.groupBy { it.group }.mapNotNull { (id, group) ->
        val first = group.singleOrNull { it.code == 3 }
        val second = group.singleOrNull { it.code == 4 }
        if (group.size != 2 || first == null || second == null ||
            first.trade.assetId != second.trade.destinationId || first.trade.destinationId != second.trade.assetId ||
            first.trade.amount != second.trade.amount || first.stamp != second.stamp) {
            report("상대 행을 검증할 수 없는 이체 원본행", group.size)
            null
        } else {
            // Both amounts are unsigned and the account references are reciprocal. The code alone
            // does not establish which side paid, so the preview requires explicit confirmation.
            LegacyTransferPair(id, first.trade, second.trade)
        }
    }
    val tradeIds = trades.mapTo(hashSetOf()) { it.id }.apply {
        for (pair in pending) { add(pair.first.id); add(pair.second.id) }
    }
    val allLinks = source.rows("SELECT txUid, tagUid FROM TX_TAG WHERE COALESCE(isDel,0)=0") {
        TradeTag(it.getString(0).orEmpty(), it.getString(1).orEmpty())
    }
    val links = allLinks.filter { it.tradeId in tradeIds && it.tagId in tagIds }.distinct()
    report("삭제되었거나 복원할 수 없는 태그 연결", allLinks.size - links.size)

    val memos = source.rows(
        "SELECT uid, memoDate, title, content, color, pinned, memoTime, utime FROM MEMO WHERE COALESCE(isDel,0)=0"
    ) { row ->
        val day = row.getString(1)?.let(::parseLegacyDay)
        if (day == null) {
            report("날짜를 확인할 수 없는 독립 메모")
            null
        } else {
            val color = row.getString(4).orEmpty()
            if (color.isNotBlank()) report("원본 메모 배경색")
            val saved = row.legacyTime(6) ?: day.atStartOfDay(koreaZone).toInstant().toEpochMilli()
            DayMemo(row.uid(0), day.toEpochDay(), row.getString(2).orEmpty(), row.getString(3).orEmpty(),
                MemoColor.DEFAULT, row.getInt(5) == 1, saved, row.legacyTime(7) ?: saved)
        }
    }.filterNotNull().also { records ->
        require(records.map { it.id }.distinct().size == records.size) { "원본에 중복 메모 UID가 있습니다." }
    }

    val unsupportedTables = mapOf(
        "BUDGET" to ("편한가계부 예산 설정" to "COALESCE(IS_DEL,0)=0"),
        "BUDGET_AMOUNT" to ("편한가계부 기간별 예산 금액" to "COALESCE(IS_DEL,0)=0"),
        "FAVTRANSACTION" to ("즐겨찾기" to "COALESCE(IS_DEL,0)=0"),
        "REPEATTRANSACTION" to ("반복 거래" to "COALESCE(IS_DEL,0)=0"),
        "MESSAGEMACRO2" to ("문자 자동 입력 규칙" to "1"),
        "SMS_RAW_READ" to ("문자 수신 기록" to "COALESCE(IS_DEL,0)=0"),
        "PHOTO" to ("사진 경로 정보" to "COALESCE(IS_DEL,0)=0"),
        "ZETC" to ("편한가계부 전용 환경설정" to "COALESCE(isDel,0)=0"),
        "CODE_DATA" to ("편한가계부 전용 코드" to "COALESCE(isDel,0)=0"),
        "CODE_LINK" to ("편한가계부 전용 코드 연결" to "COALESCE(isDel,0)=0")
    )
    for ((table, configuration) in unsupportedTables) {
        if (table in tables) report(configuration.first, source.count(table, configuration.second))
    }
    val active = "COALESCE(IS_DEL,0)=0"
    report("삭제된 원본 거래행", source.count("INOUTCOME", "NOT ($active)"))
    report("거래 문자 원문", source.count("INOUTCOME", "$active AND length(trim(coalesce(SMS_ORIGIN,'')))>0"))
    report("거래 문자 분석 보조 필드", source.count("INOUTCOME", "$active AND length(trim(coalesce(SMS_PARSE_CONTENT,'')))>0"))
    report("추가 원본 거래 필드(ZDATA)", source.count("INOUTCOME", "$active AND length(trim(coalesce(ZDATA,'')))>0"))
    return LegacyConversion(source.count("INOUTCOME", "1"), assets, categories, tags, memos, trades, links, pending, skipped)
}

private fun parseLegacyDay(value: String): LocalDate? = try {
    LocalDate.parse(value.trim())
} catch (_: java.time.format.DateTimeParseException) {
    null
}

private fun Cursor.exactWon(column: Int): Long? {
    val amount = when (getType(column)) {
        Cursor.FIELD_TYPE_INTEGER -> getLong(column)
        Cursor.FIELD_TYPE_FLOAT -> {
            // SQLite REAL can store these integer amounts exactly. Cursor text conversion can round them.
            val stored = getDouble(column)
            getLong(column).takeIf { it.toDouble() == stored }
        }
        Cursor.FIELD_TYPE_STRING -> try {
            getString(column).trim().toBigDecimal().longValueExact()
        } catch (_: NumberFormatException) {
            null
        } catch (_: ArithmeticException) {
            null
        }
        else -> null
    }
    return amount?.takeIf { it in 1..MAX_AMOUNT }
}

private fun Cursor.legacyTime(column: Int): Long? {
    val numeric = getString(column)?.toBigDecimalOrNull() ?: return null
    // Android DB dates are epoch milliseconds; some memo revisions store epoch seconds as REAL.
    return when {
        numeric >= 100_000_000_000L.toBigDecimal() -> numeric.toLong()
        numeric >= 100_000_000L.toBigDecimal() -> numeric.movePointRight(3).toLong()
        else -> null
    }
}

private fun Cursor.ref(column: Int): String? = getString(column)?.trim()?.takeUnless { it.isEmpty() || it == "0" }
private fun Cursor.uid(column: Int): String =
    requireNotNull(ref(column)) { "원본에 필수 UID가 없는 행이 있습니다." }

private fun <T> SQLiteDatabase.rows(sql: String, read: (Cursor) -> T): List<T> =
    readRows(sql).use { cursor -> buildList { while (cursor.moveToNext()) add(read(cursor)) } }

private fun SQLiteDatabase.count(table: String, predicate: String): Int =
    readRows("SELECT count(*) FROM `$table` WHERE $predicate").use { it.moveToFirst(); it.getInt(0) }

private fun <K, V> List<Pair<K, V>>.uniqueMap(): Map<K, V> = toMap().also {
    require(it.size == size) { "원본에 중복 UID가 있습니다." }
}
