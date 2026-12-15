package com.heforgor.moneynote.ledger

import android.content.Context
import androidx.room.Room
import androidx.room.RoomDatabase
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.io.File
import java.math.BigInteger
import java.security.MessageDigest
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class LedgerBackupTest {
    private val context: Context get() = RuntimeEnvironment.getApplication()
    private val name = "ledger-backup-test.db"
    private fun open() = Room.databaseBuilder(context, LedgerDatabase::class.java, name)
        .setJournalMode(RoomDatabase.JournalMode.WRITE_AHEAD_LOGGING)
        .build()

    private suspend fun withDatabase(test: suspend (LedgerDatabase) -> Unit) {
        val db = open()
        try {
            test(db)
        } finally {
            db.close()
        }
    }

    @After fun cleanup() { context.deleteDatabase(name) }

    @Test fun nativeSnapshotRestoresCommittedDataAndUpdatesOpenObservers() = runBlocking {
        val file = File.createTempFile("backup-test", ".sqlite", context.cacheDir)
        val day = LocalDate.of(2026, 1, 2).toEpochDay()
        val expense = Trade("expense", TradeKind.EXPENSE, day, 142, 2100, "default-CARD",
            null, "default-EXPENSE-0", "식비", "메모", 1L)
        val income = Trade("income", TradeKind.INCOME, day, 143, 9800, "default-BANK",
            null, "default-INCOME-0", "수입", "", 1L)
        val payment = Trade("payment", TradeKind.TRANSFER, day, 144, 1600,
            "default-BANK", "default-CARD", null, "", "", 1L)
        val memo = DayMemo("memo", day, "제목", "독립 메모", MemoColor.SAND, true, 1, 2)
        val budget = Budget("budget", "default-EXPENSE-0", 3000)
        val jpeg = byteArrayOf(1, 2, 3)
        try {
            withDatabase { db ->
                val dao = db.ledger()
                val store = LedgerBackupStore(context, db)
                LedgerRepository(db).seed()
                dao.insertTrade(expense)
                dao.insertTrade(income)
                dao.insertTrade(payment)
                dao.putTag(Tag("tag", "태그", false))
                dao.insertLinks(listOf(TradeTag(expense.id, "tag")))
                dao.insertPhoto(TradePhoto("photo", expense.id, jpeg))
                dao.putMemo(memo)
                dao.putBudget(budget)
                store.createSnapshot(file)
                assertFalse(File(file.path + "-wal").exists())
                val plan = store.inspectFile(file)
                assertEquals(3, plan.sourceTrades)
                assertEquals(2100.toBigInteger(), plan.audit.expense)
                assertEquals(9800.toBigInteger(), plan.audit.income)
                assertEquals(1600.toBigInteger(), plan.audit.transfers)
                assertEquals((-500).toBigInteger(), plan.audit.balances["default-CARD"])
                assertEquals(8200.toBigInteger(), plan.audit.balances["default-BANK"])

                dao.deleteTrade(expense.id)
                dao.insertTrade(expense.copy(id = "local"))
                dao.deleteMemo(memo.id)
                val observed = async(start = CoroutineStart.UNDISPATCHED) {
                    withTimeout(5000) { dao.observeTrades().first { rows -> rows.any { it.id == expense.id } } }
                }
                store.restore(plan)
                assertEquals(setOf(income, expense, payment), observed.await().toSet())
                store.restore(plan)
                assertEquals(3, dao.observeTrades().first().size)
                assertEquals(listOf("tag"), dao.tagIds(expense.id))
                assertArrayEquals(jpeg, dao.photo("photo"))
                assertEquals(memo, dao.memo(memo.id))
                assertEquals(budget, dao.budget(budget.id))
                assertNull(dao.trade("local"))
            }
            withDatabase { reopened ->
                assertEquals(expense, reopened.ledger().trade(expense.id))
                assertEquals(memo, reopened.ledger().memo(memo.id))
            }
        } finally { deleteBackupFile(file) }
    }

    @Test fun invalidInputAndReplacementFailurePreserveExistingData() = runBlocking {
        val file = File.createTempFile("backup-test", ".sqlite", context.cacheDir)
        val bad = File.createTempFile("invalid-backup", ".sqlite", context.cacheDir)
        try {
            bad.writeText("invalid")
            withDatabase { db ->
                val dao = db.ledger()
                val store = LedgerBackupStore(context, db)
                LedgerRepository(db).seed()
                store.createSnapshot(file)
                val good = store.inspectFile(file)
                val current = Trade("current", TradeKind.EXPENSE, 20_000, 500, 3900,
                    "default-CASH", null, "default-EXPENSE-0", "", "", 1L)
                dao.insertTrade(current)
                assertTrue(runCatching { store.inspectFile(bad) }.isFailure)
                assertEquals(current, dao.trade(current.id))
                val mismatched = good.copy(audit = good.audit.copy(expense = BigInteger.ONE))
                assertTrue(runCatching { store.restore(mismatched) }.isFailure)
                assertEquals(listOf(current), dao.observeTrades().first())
            }
        } finally {
            deleteBackupFile(file)
            deleteBackupFile(bad)
        }
    }

    @Test fun suppliedBackupPreservesAmountsDatesRelationshipsAndBothChosenTransferDirections() = runBlocking {
        val file = System.getenv("MONEYNOTE_LEGACY_TEST_FILE")?.let(::File)
        assumeTrue("Read-only external SQLite fixture was not supplied", file?.isFile == true)
        val sourceFile = requireNotNull(file)
        val before = digest(sourceFile)
        withDatabase { db ->
            val store = LedgerBackupStore(context, db)
            LedgerRepository(db).seed()
            val original = store.inspectFile(sourceFile)
            val converted = requireNotNull(original.legacy)
            assertEquals(89, original.sourceTrades)
            assertEquals(converted.omitted.toString(), 87, converted.trades.size)
            assertEquals(1, converted.pending.size)
            assertTrue(runCatching { converted.resolve(emptyMap()) }.isFailure)
            val pair = converted.pending.single()
            openBackupReadOnly(sourceFile).use { source ->
                val expectedBase = converted.assets.associate { it.id to BigInteger.ZERO }.toMutableMap()
                var income = BigInteger.ZERO
                var expense = BigInteger.ZERO
                source.readRows("""SELECT DO_TYPE, assetUid, SUM(CAST(ZMONEY AS INTEGER))
                    FROM INOUTCOME WHERE COALESCE(IS_DEL,0)=0 AND DO_TYPE IN (0,1)
                    GROUP BY DO_TYPE, assetUid""").use { rows ->
                    while (rows.moveToNext()) {
                        val asset = rows.getString(1)
                        val amount = rows.getLong(2).toBigInteger()
                        if (rows.getInt(0) == 0) {
                            income += amount
                            expectedBase[asset] = expectedBase.getValue(asset) + amount
                        } else {
                            expense += amount
                            expectedBase[asset] = expectedBase.getValue(asset) - amount
                        }
                    }
                }
                for (choice in listOf(pair.first, pair.second)) {
                    val resolved = converted.resolve(mapOf(pair.id to choice.assetId))
                    store.restore(original.copy(audit = resolved.audit, legacy = resolved))
                    val stored = db.ledger().observeTrades().first().associateBy { it.id }
                    assertEquals(88, stored.size)
                    val actual = backupAudit(db.openHelper.writableDatabase::query)
                    val expectedBalances = expectedBase.toMutableMap()
                    val destination = requireNotNull(choice.destinationId)
                    val value = choice.amount.toBigInteger()
                    expectedBalances[choice.assetId] = expectedBalances.getValue(choice.assetId) - value
                    expectedBalances[destination] = expectedBalances.getValue(destination) + value
                    assertTrue("Totals and per-asset balances agree", actual.income == income &&
                        actual.expense == expense && actual.balances == expectedBalances && actual.transfers == value)
                    assertTrue("Selected outgoing account was preserved", stored[choice.id] == choice)
                    source.readRows("""SELECT uid, WDATE, ZDATE, ZMONEY, assetUid, ctgUid
                        FROM INOUTCOME WHERE COALESCE(IS_DEL,0)=0 AND DO_TYPE IN (0,1)""").use { rows ->
                        while (rows.moveToNext()) {
                            val item = stored[rows.getString(0)]
                            assertNotNull(item)
                            val date = LocalDate.parse(rows.getString(1)).toEpochDay()
                            val local = Instant.ofEpochMilli(rows.getLong(2)).atZone(ZoneId.of("Asia/Seoul"))
                            assertTrue("Original UID, date, time, amount, asset and category agree",
                                item != null && item.day == date && item.minute == local.hour * 60 + local.minute &&
                                    item.amount == rows.getLong(3) && item.assetId == rows.getString(4) &&
                                    item.categoryId == rows.getString(5))
                        }
                    }
                }
            }
        }
        withDatabase { db ->
            LedgerRepository(db).seed()
            assertEquals(10, db.ledger().observeAssets().first().size)
            assertEquals(61, db.ledger().observeCategories().first().size)
            assertEquals(88, db.ledger().observeTrades().first().size)
        }
        assertTrue("The external source was unchanged", before.contentEquals(digest(sourceFile)))
    }

    private fun digest(file: File): ByteArray = file.inputStream().use {
        MessageDigest.getInstance("SHA-256").digest(it.readBytes())
    }
}
