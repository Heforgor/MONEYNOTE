package com.heforgor.moneynote.ledger

import android.content.ContentValues
import android.content.Context
import android.database.Cursor
import android.database.sqlite.SQLiteDatabase
import android.net.Uri
import androidx.room.withTransaction
import androidx.sqlite.db.SupportSQLiteDatabase
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.math.BigInteger
import java.time.LocalDate

internal const val MONEYNOTE_SQLITE_ID = 0x4D4E4F54

// Parents precede their children when rows are copied.
internal val ledgerBackupTables = listOf(
    "assets", "categories", "tags", "day_memos", "trades", "trade_tags", "trade_photos", "budgets"
)

private val assetBackupTables = listOf("asset_groups", "asset_profiles", "asset_adjustments", "card_exclusions")
private val version5Tables = ledgerBackupTables + assetBackupTables
private const val PRIVATE_INBOX = "ledger_messages"
private val currentBackupTables = version5Tables + listOf("favorite_trades", PRIVATE_INBOX)

private fun backupTables(version: Int) = when {
    version >= 6 -> currentBackupTables
    version == 5 -> version5Tables
    else -> ledgerBackupTables
}

internal data class BackupAudit(
    val counts: Map<String, Int>,
    val income: BigInteger,
    val expense: BigInteger,
    val transfers: BigInteger,
    val balances: Map<String, BigInteger>,
    val assetRecords: Map<String, Int> = emptyMap()
)

internal data class RestorePlan(
    val file: File,
    val format: String,
    val sourceTrades: Int,
    val audit: BackupAudit,
    val omitted: Map<String, Int> = emptyMap(),
    val legacy: LegacyConversion? = null,
    val databaseVersion: Int
) {
    fun summary() = RestoreSummary(format, sourceTrades, audit.counts, omitted)
}

internal data class RestoreSummary(
    val format: String,
    val sourceTrades: Int,
    val counts: Map<String, Int>,
    val omitted: Map<String, Int>
)

internal class LedgerBackupStore(private val context: Context, private val db: LedgerDatabase) {
    private val workDir get() = File(context.noBackupFilesDir, "ledger-backup").apply { mkdirs() }

    suspend fun backup(uri: Uri) = withContext(Dispatchers.IO) {
        val temporary = File.createTempFile("snapshot-", ".sqlite", workDir)
        try {
            createSnapshot(temporary)
            val output = context.contentResolver.openOutputStream(uri, "wt")
                ?: throw IllegalArgumentException("백업 파일을 열 수 없습니다.")
            output.use { stream -> temporary.inputStream().use { it.copyTo(stream) } }
        } finally {
            deleteBackupFile(temporary)
        }
    }

    // A read transaction sees all committed pages, including changes still in the live WAL.
    suspend fun createSnapshot(file: File) = db.withTransaction {
        snapshotInsideTransaction(db.openHelper.writableDatabase, file)
    }

    suspend fun inspect(uri: Uri): RestorePlan = withContext(Dispatchers.IO) {
        val temporary = File.createTempFile("restore-", ".sqlite", workDir)
        try {
            val source = context.contentResolver.openInputStream(uri)
                ?: throw IllegalArgumentException("선택한 파일을 열 수 없습니다.")
            source.use { input -> temporary.outputStream().use { input.copyTo(it) } }
            inspectFile(temporary)
        } catch (failure: Exception) {
            deleteBackupFile(temporary)
            throw failure
        }
    }

    // Ownership of the file remains with the caller, or the pending restore screen.
    suspend fun inspectFile(file: File): RestorePlan = withContext(Dispatchers.IO) {
        openBackupReadOnly(file).use { source ->
            require(sqliteIntegrity(source::readRows)) { "SQLite 파일이 손상되었습니다." }
            val appId = source.readRows("PRAGMA application_id").use { it.readInt() }
            val version = source.readRows("PRAGMA user_version").use { it.readInt() }
            when {
                appId == MONEYNOTE_SQLITE_ID -> {
                    db.withTransaction { verifyNative(source, db.openHelper.writableDatabase, version) }
                    val audit = backupAudit(source::readRows)
                    RestorePlan(file, "MONEYNOTE", audit.counts.getValue("trades"), audit, databaseVersion = version)
                }
                version == 19 && appId == 0 -> {
                    val converted = importLegacyV19(source)
                    RestorePlan(file, "편한가계부 SQLite 19", converted.sourceTrades,
                        converted.audit, converted.omitted, converted, databaseVersion = version)
                }
                else -> throw IllegalArgumentException("지원하는 MONEYNOTE 또는 편한가계부 SQLite 백업이 아닙니다.")
            }
        }
    }

    suspend fun restore(plan: RestorePlan) = withContext(Dispatchers.IO) {
        val recovery = File.createTempFile("before-restore-", ".sqlite", workDir)
        try {
            db.withTransaction {
                val live = db.openHelper.writableDatabase
                snapshotInsideTransaction(live, recovery)
                for (table in currentBackupTables.asReversed().filterNot { it == PRIVATE_INBOX }) live.execSQL("DELETE FROM `$table`")
                val converted = plan.legacy
                if (converted != null) {
                    converted.insertInto(live)
                } else {
                    openBackupReadOnly(plan.file).use { source ->
                        val version = source.readRows("PRAGMA user_version").use { it.readInt() }
                        verifyNative(source, live, version)
                        for (table in backupTables(version).filterNot { it == PRIVATE_INBOX }) {
                            copyTable(source::readRows, table) { row -> live.insert(table, SQLiteDatabase.CONFLICT_ABORT, row) }
                        }
                    }
                }
                require(noForeignKeyErrors(live::query) && backupAudit(live::query) == plan.audit) {
                    "복원 데이터의 연결 관계 또는 금액 검증이 실패했습니다. 기존 데이터를 유지했습니다."
                }
                live.execSQL("PRAGMA application_id = $MONEYNOTE_SQLITE_ID")
            }
        } finally {
            // A failed replacement transaction has already rolled back to the original rows.
            deleteBackupFile(recovery)
        }
    }

    private fun snapshotInsideTransaction(live: SupportSQLiteDatabase, file: File) {
        val version = live.query("PRAGMA user_version").use { it.readInt() }
        verifyAppTables(live::query, version)
        SQLiteDatabase.openOrCreateDatabase(file, null).use { target ->
            target.setForeignKeyConstraintsEnabled(true)
            target.beginTransaction()
            try {
                for (table in backupTables(version) + "room_master_table") {
                    live.query("SELECT sql FROM sqlite_master WHERE type = 'table' AND name = ?", arrayOf(table))
                        .use { cursor ->
                            check(cursor.moveToFirst()) { "백업할 DB 스키마를 확인할 수 없습니다." }
                            target.execSQL(cursor.getString(0))
                        }
                    if (table != PRIVATE_INBOX) copyTable(live::query, table) { row ->
                        target.insertWithOnConflict(table, null, row, SQLiteDatabase.CONFLICT_ABORT)
                    }
                }
                live.query("SELECT sql FROM sqlite_master WHERE type = 'index' AND sql IS NOT NULL").use { indices ->
                    while (indices.moveToNext()) target.execSQL(indices.getString(0))
                }
                target.execSQL("PRAGMA user_version = $version")
                target.execSQL("PRAGMA application_id = $MONEYNOTE_SQLITE_ID")
                target.setTransactionSuccessful()
            } finally {
                target.endTransaction()
            }
            require(sqliteIntegrity(target::readRows) && noForeignKeyErrors(target::readRows)) {
                "백업 스냅샷 검증에 실패했습니다."
            }
        }
    }
}

internal fun deleteBackupFile(file: File) {
    SQLiteDatabase.deleteDatabase(file)
}

internal fun openBackupReadOnly(file: File): SQLiteDatabase = SQLiteDatabase.openDatabase(
    file.absolutePath, null, SQLiteDatabase.OPEN_READONLY or SQLiteDatabase.NO_LOCALIZED_COLLATORS
)

internal fun SQLiteDatabase.readRows(sql: String): Cursor = rawQuery(sql, null)

private fun Cursor.readInt(): Int {
    check(moveToFirst())
    return getInt(0)
}

private fun sqliteIntegrity(query: (String) -> Cursor): Boolean =
    query("PRAGMA integrity_check").use { it.moveToFirst() && it.getString(0) == "ok" && !it.moveToNext() }

private fun noForeignKeyErrors(query: (String) -> Cursor): Boolean =
    query("PRAGMA foreign_key_check").use { !it.moveToFirst() }

private fun verifyAppTables(query: (String) -> Cursor, version: Int) {
    val names = query(
        "SELECT name FROM sqlite_master WHERE type = 'table' AND name NOT LIKE 'sqlite_%' " +
            "AND name NOT IN ('android_metadata', 'room_master_table')"
    ).use { cursor -> buildSet { while (cursor.moveToNext()) add(cursor.getString(0)) } }
    require(names == backupTables(version).toSet()) { "지원하는 MONEYNOTE 스키마가 아닙니다." }
}

private fun verifyNative(source: SQLiteDatabase, live: SupportSQLiteDatabase, version: Int) {
    val liveVersion = live.query("PRAGMA user_version").use { it.readInt() }
    val beforeTransferFees = version == 3
    require(source.readRows("PRAGMA application_id").use { it.readInt() } == MONEYNOTE_SQLITE_ID &&
        version in 3..liveVersion) {
        "이 앱 버전에서 지원하지 않는 MONEYNOTE 백업입니다."
    }
    verifyAppTables(source::readRows, version)
    fun identity(query: (String) -> Cursor): String? =
        query("SELECT identity_hash FROM room_master_table WHERE id = 42")
            .use { if (it.moveToFirst()) it.getString(0) else null }
    val expectedIdentity = when (version) {
        3 -> LedgerDatabase.V3_IDENTITY
        4 -> LedgerDatabase.V4_IDENTITY
        5 -> LedgerDatabase.V5_IDENTITY
        else -> identity(live::query)
    }
    require(identity(source::readRows) == expectedIdentity) { "MONEYNOTE 백업 스키마가 일치하지 않습니다." }
    for (table in backupTables(version)) {
        fun info(query: (String) -> Cursor): Map<String, List<String>> =
            query("PRAGMA table_info(`$table`)").use { columns ->
                buildMap {
                    while (columns.moveToNext()) {
                        put(columns.getString(1), listOf(columns.getString(2).uppercase(java.util.Locale.ROOT),
                            columns.getString(3), columns.getString(5)))
                    }
                }
            }
        val expected = info(live::query).let {
            if (beforeTransferFees && table == "trades") it - "transferId" else it
        }
        require(info(source::readRows) == expected) { "MONEYNOTE 백업 테이블 구성이 다릅니다." }
    }
    if (version >= 6) {
        source.readRows("SELECT kind, amount FROM favorite_trades").use { rows ->
            while (rows.moveToNext()) {
                val kind = TradeKind.entries.firstOrNull { it.name == rows.getString(0) }
                require(kind != null && parseTradeAmount(rows.getString(1), kind) != null) {
                    "자주 사용하는 내역의 금액 또는 거래 유형이 유효하지 않습니다."
                }
            }
        }
    }
    require(noForeignKeyErrors(source::readRows)) { "백업의 데이터 연결 관계가 유효하지 않습니다." }
}

private fun hasTransferFees(query: (String) -> Cursor): Boolean = query("PRAGMA table_info(trades)").use {
    while (it.moveToNext()) if (it.getString(1) == "transferId") return@use true
    false
}

private fun copyTable(query: (String) -> Cursor, table: String, insert: (ContentValues) -> Unit) {
    val order = when {
        table == "categories" -> " ORDER BY parentId IS NOT NULL"
        table == "trades" && hasTransferFees(query) -> " ORDER BY transferId IS NOT NULL"
        else -> ""
    }
    query("SELECT * FROM `$table`$order").use { cursor ->
        val names = cursor.columnNames
        while (cursor.moveToNext()) {
            val row = ContentValues(names.size)
            for ((index, name) in names.withIndex()) {
                when (cursor.getType(index)) {
                    Cursor.FIELD_TYPE_NULL -> row.putNull(name)
                    Cursor.FIELD_TYPE_INTEGER -> row.put(name, cursor.getLong(index))
                    Cursor.FIELD_TYPE_STRING -> row.put(name, cursor.getString(index))
                    Cursor.FIELD_TYPE_BLOB -> row.put(name, cursor.getBlob(index))
                    else -> throw IllegalArgumentException("백업에 지원하지 않는 값 형식이 있습니다.")
                }
            }
            insert(row)
        }
    }
}

internal fun backupAudit(query: (String) -> Cursor): BackupAudit {
    val counts = ledgerBackupTables.associateWith { table ->
        query("SELECT count(*) FROM `$table`").use { it.readInt() }
    }
    val balances = mutableMapOf<String, BigInteger>()
    query("SELECT id, kind, openingBalance FROM assets").use { rows ->
        while (rows.moveToNext()) {
            require(rows.getString(1) in AssetKind.entries.map { it.name }) { "지원하지 않는 자산 유형입니다." }
            val amount = rows.getLong(2)
            require(rows.getType(2) == Cursor.FIELD_TYPE_INTEGER && amount in -MAX_AMOUNT..MAX_AMOUNT) {
                "유효하지 않은 초기 잔액입니다."
            }
            balances[rows.getString(0)] = amount.toBigInteger()
        }
    }
    var income = BigInteger.ZERO
    var expense = BigInteger.ZERO
    var transfers = BigInteger.ZERO
    query("SELECT kind, day, minute, amount, assetId, destinationId, categoryId, revision FROM trades").use { rows ->
        while (rows.moveToNext()) {
            val amount = rows.getLong(3)
            require(rows.getType(3) == Cursor.FIELD_TYPE_INTEGER && validTradeAmount(amount, rows.getString(0) == TradeKind.EXPENSE.name) &&
                rows.getLong(1) in LocalDate.MIN.toEpochDay()..LocalDate.MAX.toEpochDay() &&
                rows.getLong(2) in 0L..1439L && rows.getLong(7) > 0) { "유효하지 않은 거래 금액·날짜 또는 시간입니다." }
            val value = amount.toBigInteger()
            val asset = rows.getString(4)
            val destination = rows.getString(5)
            val opening = balances[asset] ?: throw IllegalArgumentException("거래의 자산 연결이 누락되었습니다.")
            when (rows.getString(0)) {
                TradeKind.INCOME.name -> {
                    require(destination == null) { "수입에 입금 자산이 중복 지정되어 있습니다." }
                    income += value
                    balances[asset] = opening + value
                }
                TradeKind.EXPENSE.name -> {
                    require(destination == null) { "지출에 입금 자산이 중복 지정되어 있습니다." }
                    expense += value
                    balances[asset] = opening - value
                }
                TradeKind.TRANSFER.name -> {
                    val target = balances[destination]
                    require(asset != destination && target != null && rows.isNull(6)) { "이체 연결이 유효하지 않습니다." }
                    transfers += value
                    balances[asset] = opening - value
                    balances[requireNotNull(destination)] = target + value
                }
                else -> throw IllegalArgumentException("지원하지 않는 거래 유형입니다.")
            }
        }
    }
    val anomaly = """SELECT 1 WHERE
        EXISTS (SELECT 1 FROM categories WHERE kind NOT IN ('INCOME','EXPENSE'))
        OR EXISTS (SELECT 1 FROM trades t JOIN categories c ON c.id=t.categoryId WHERE t.kind<>c.kind)
        OR EXISTS (SELECT 1 FROM categories c JOIN categories p ON c.parentId=p.id
            WHERE c.kind<>p.kind OR p.parentId IS NOT NULL)
        OR EXISTS (SELECT 1 FROM budgets b LEFT JOIN categories c ON c.id=b.categoryId
            WHERE b.amount<1 OR b.amount>$MAX_AMOUNT OR typeof(b.amount)<>'integer'
                OR (b.categoryId IS NOT NULL AND c.kind<>'EXPENSE'))
        OR (SELECT count(*) FROM budgets WHERE categoryId IS NULL)>1
        OR EXISTS (SELECT 1 FROM trade_photos WHERE length(jpeg) NOT BETWEEN 1 AND $MAX_PHOTO_BYTES)
        OR EXISTS (SELECT 1 FROM day_memos WHERE color NOT IN ('DEFAULT','ROSE','SAND','MINT','BLUE'))"""
    require(query(anomaly).use { !it.moveToFirst() }) { "분류·예산·메모 또는 첨부 데이터가 유효하지 않습니다." }
    if (hasTransferFees(query)) {
        val badFee = """SELECT 1 WHERE EXISTS (
            SELECT 1 FROM trades f LEFT JOIN trades p ON p.id = f.transferId
            WHERE f.transferId IS NOT NULL AND (p.id IS NULL OR p.kind <> 'TRANSFER' OR p.transferId IS NOT NULL
                OR f.kind <> 'EXPENSE' OR f.assetId <> p.assetId OR f.day <> p.day OR f.minute <> p.minute)
            ) OR EXISTS (
            SELECT 1 FROM trades WHERE transferId IS NOT NULL GROUP BY transferId HAVING count(*) > 1
            )"""
        require(query(badFee).use { !it.moveToFirst() }) { "이체 수수료 연결이 유효하지 않습니다." }
    }
    val version = query("PRAGMA user_version").use { it.readInt() }
    val assetRecords = if (version >= 5) {
        query("SELECT assetId, day, minute, delta FROM asset_adjustments").use { rows ->
            while (rows.moveToNext()) {
                val id = rows.getString(0)
                require(rows.getLong(1) in LocalDate.MIN.toEpochDay()..LocalDate.MAX.toEpochDay() &&
                    rows.getLong(2) in 0L..1439L && rows.getType(3) == Cursor.FIELD_TYPE_INTEGER &&
                    rows.getLong(3) != 0L && id in balances) { "잔액 조정 내역이 유효하지 않습니다." }
                balances[id] = balances.getValue(id) + rows.getLong(3).toBigInteger()
            }
        }
        val invalidSettings = """SELECT 1 FROM asset_profiles p JOIN assets a ON a.id=p.assetId
            LEFT JOIN asset_groups g ON g.id=p.groupId LEFT JOIN assets pay ON pay.id=p.paymentAssetId
            WHERE (g.id IS NOT NULL AND g.kind<>a.kind)
            OR (p.closingDay IS NOT NULL AND p.closingDay NOT BETWEEN 1 AND 31)
            OR (p.paymentDay IS NOT NULL AND p.paymentDay NOT BETWEEN 1 AND 31)
            OR (p.goal IS NOT NULL AND (typeof(p.goal)<>'integer' OR p.goal NOT BETWEEN 1 AND $MAX_AMOUNT))
            OR p.mode NOT IN ('PREVIOUS','AVERAGE')
            OR (pay.id IS NOT NULL AND (pay.kind='CARD' OR pay.id=a.id))"""
        require(query(invalidSettings).use { !it.moveToFirst() }) { "자산 설정이 유효하지 않습니다." }
        assetBackupTables.associateWith { table -> query("SELECT count(*) FROM $table").use { it.readInt() } }
            .filterValues { it != 0 }
    } else emptyMap()
    return BackupAudit(counts, income, expense, transfers, balances, assetRecords)
}
