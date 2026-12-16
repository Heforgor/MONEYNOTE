package com.heforgor.moneynote.ledger

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import androidx.room.Room
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class LedgerMemoTest {
    private val context: Context get() = RuntimeEnvironment.getApplication()
    private val databaseName = "ledger-memo-test.db"

    @After fun cleanDatabase() { context.deleteDatabase(databaseName) }

    @Test fun migrationFromExportedVersionOnePreservesTradeAndAsset() = runBlocking {
        createOldDatabase(1) { prior ->
            prior.execSQL("INSERT INTO assets VALUES ('old-cash', 'CASH', '현금', 1000, 0, 1)")
            prior.execSQL("INSERT INTO trades VALUES ('old-trade', 'EXPENSE', 12, 30, 300, 'old-cash', NULL, NULL, '커피', '거래 메모', 1)")
        }
        withDatabase { db ->
            val dao = db.ledger()
            val before = dao.trade("old-trade")!!
            assertEquals("거래 메모", before.memo)
            assertEquals(300L, before.amount)
            val asset = dao.asset("old-cash")!!
            assertEquals(700L.toBigInteger(), balance(asset, dao.observeTrades().first()))
            assertTrue(dao.observeMemos().first().isEmpty())
            LedgerRepository(db).saveMemo(memo("note", 12))
            assertEquals(before, dao.trade("old-trade"))
            assertEquals(asset, dao.asset("old-cash"))
        }
    }

    @Test fun migrationFromVersionTwoPreservesIndependentMemoAndEnablesBudgets() = runBlocking {
        createOldDatabase(2) { prior ->
            prior.execSQL("INSERT INTO day_memos VALUES ('old-note', 12, '제목', '저장 메모', 'ROSE', 1, 100, 200)")
        }
        withDatabase { db ->
            val original = DayMemo("old-note", 12, "제목", "저장 메모", MemoColor.ROSE, true, 100, 200)
            assertEquals(original, db.ledger().memo(original.id))
            assertTrue(db.ledger().observeBudgets().first().isEmpty())
            LedgerRepository(db).saveBudget(Budget("whole", null, 2500))
            assertEquals(2500L, db.ledger().budgetFor(null)?.amount)
            assertEquals(original, db.ledger().memo(original.id))
        }
    }

    @Test fun repeatedSaveKeepsOneIdentityAndDayPinColorAndDeletePersist() = runBlocking {
        withDatabase { db ->
            val repo = LedgerRepository(db)
            repo.saveMemo(memo("first", 12))
            repo.saveMemo(memo("second", 12))
            val first = db.ledger().memo("first")!!
            repo.saveMemo(first.copy(pinned = true, color = MemoColor.MINT, title = "수정"))
            assertEquals(listOf("first", "second"), db.ledger().observeMemos().first().map { it.id })
            repo.saveMemo(db.ledger().memo("first")!!.copy(day = 13))
            assertEquals(first.createdAt, db.ledger().memo("first")?.createdAt)
        }
        withDatabase { db ->
            val stored = db.ledger().observeMemos().first()
            assertEquals(2, stored.size)
            val moved = stored.first { it.id == "first" }
            assertEquals(13L, moved.day)
            assertEquals(MemoColor.MINT, moved.color)
            assertTrue(moved.pinned)
            LedgerRepository(db).deleteMemo(moved.id)
            assertEquals(listOf("second"), db.ledger().observeMemos().first().map { it.id })
            assertTrue(db.ledger().observeTrades().first().isEmpty())
        }
    }

    @Test fun invalidSaveDoesNotCreateOrOverwriteMemo() = runBlocking {
        withDatabase { db ->
            val repo = LedgerRepository(db)
            val note = memo("unchanged", 14)
            repo.saveMemo(note)
            val old = db.ledger().memo(note.id)
            assertTrue(runCatching { repo.saveMemo(note.copy(title = "", body = " ")) }.isFailure)
            assertTrue(runCatching { repo.saveMemo(note.copy(id = "blank", title = "", body = "")) }.isFailure)
            assertEquals(old, db.ledger().memo(note.id))
            assertNull(db.ledger().memo("blank"))
        }
    }

    @Test fun versionThreeTransferSurvivesMigrationAndOldBackupRestore() = runBlocking {
        createOldDatabase(3) { db ->
            db.execSQL("PRAGMA application_id = $MONEYNOTE_SQLITE_ID")
            db.execSQL("INSERT INTO assets VALUES ('first','BANK','첫 자산',9000,0,1)")
            db.execSQL("INSERT INTO assets VALUES ('second','BANK','둘째 자산',1000,0,1)")
            db.execSQL("""INSERT INTO trades (id, kind, day, minute, amount, assetId, destinationId, categoryId, title, memo, revision)
                VALUES ('old-transfer','TRANSFER',20000,123,2500,'first','second',NULL,'가상 이체','',2)""")
        }
        val oldBackup = File.createTempFile("old-ledger", ".sqlite", context.cacheDir)
        try {
            context.getDatabasePath(databaseName).copyTo(oldBackup, overwrite = true)
            withDatabase { db ->
                val store = LedgerBackupStore(context, db)
                val dao = db.ledger()
                val oldTrade = requireNotNull(dao.trade("old-transfer"))
                assertEquals("first", oldTrade.assetId)
                assertEquals("second", oldTrade.destinationId)
                assertEquals(2500L, oldTrade.amount)
                assertNull(dao.transferFee(oldTrade.id))
                val originalAssets = dao.observeAssets().first()
                assertEquals(0.toBigInteger(), assetSettlement(listOf(oldTrade), emptyList(), originalAssets).cashAndBankTransfers)
                val plan = store.inspectFile(oldBackup)
                assertEquals(3, plan.databaseVersion)
                dao.deleteTrade(oldTrade.id)
                store.restore(plan)
                assertEquals(listOf(oldTrade), dao.observeTrades().first())
                assertEquals(originalAssets, dao.observeAssets().first())
            }
        } finally {
            deleteBackupFile(oldBackup)
        }
    }

    @Test fun versionFiveBackupAndNewFavoritesRoundTripWithoutInboxContent() = runBlocking {
        createOldDatabase(5) { db ->
            db.execSQL("PRAGMA application_id = $MONEYNOTE_SQLITE_ID")
            db.execSQL("INSERT INTO assets VALUES ('old-bank','BANK','가상 자산',4500,0,1)")
        }
        val older = File.createTempFile("version-five", ".sqlite", context.cacheDir)
        val current = File.createTempFile("version-six", ".sqlite", context.cacheDir)
        try {
            context.getDatabasePath(databaseName).copyTo(older, overwrite = true)
            withDatabase { db ->
                val backup = LedgerBackupStore(context, db)
                val oldPlan = backup.inspectFile(older)
                assertEquals(5, oldPlan.databaseVersion)
                assertEquals(4500L, db.ledger().asset("old-bank")?.openingBalance)
                backup.restore(oldPlan)
                val toolbar = db.tools()
                val saved = FavoriteTrade.from(TradeDraft(assetId = "old-bank", title = "가상 서식", amount = "12"), 0)
                val sample = LedgerMessage("sample", "sms", "12341234", 1L, "가상 원문")
                toolbar.insertFavorite(saved)
                toolbar.insertMessage(sample)
                backup.createSnapshot(current)
                openBackupReadOnly(current).use { file ->
                    file.readRows("SELECT * FROM ledger_messages").use { assertFalse(it.moveToFirst()) }
                }
                toolbar.deleteFavorite(saved.sourceId)
                backup.restore(backup.inspectFile(current))
                assertEquals(listOf(saved), toolbar.favorites())
                assertEquals(listOf(sample), toolbar.observeMessages().first())
            }
        } finally {
            deleteBackupFile(older)
            deleteBackupFile(current)
        }
    }

    @Test fun versionFourPreservesLinkedTransferFeesThroughAssetSchemaUpdate() = runBlocking {
        createOldDatabase(4) { db ->
            db.execSQL("PRAGMA application_id = $MONEYNOTE_SQLITE_ID")
            db.execSQL("INSERT INTO assets VALUES ('one','BANK','동일명',4500,0,0)")
            db.execSQL("INSERT INTO assets VALUES ('two','BANK','동일명',1000,0,1)")
            db.execSQL("""INSERT INTO trades (id,kind,day,minute,amount,assetId,destinationId,title,memo,revision)
                VALUES ('principal','TRANSFER',20000,1,600,'one','two','가상 거래','',1)""")
            db.execSQL("""INSERT INTO trades (id,kind,day,minute,amount,assetId,title,memo,revision,transferId)
                VALUES ('fee','EXPENSE',20000,1,30,'one','수수료','',1,'principal')""")
        }
        val backup = File.createTempFile("version-four", ".sqlite", context.cacheDir)
        try {
            context.getDatabasePath(databaseName).copyTo(backup, overwrite = true)
            withDatabase { db ->
                val dao = db.ledger()
                val store = LedgerBackupStore(context, db)
                val before = dao.observeTrades().first()
                val plan = store.inspectFile(backup)
                assertEquals(4, plan.databaseVersion)
                assertEquals(30L, dao.transferFee("principal")?.amount)
                assertFalse(requireNotNull(dao.asset("one")).active)
                assertTrue(db.assetData().observeSettings().first().profiles.isEmpty())
                dao.deleteTrade("principal")
                store.restore(plan)
                assertEquals(before, dao.observeTrades().first())
                assertEquals("two", dao.trade("principal")?.destinationId)
                assertEquals(600L, dao.trade("principal")?.amount)
            }
        } finally { deleteBackupFile(backup) }
    }

    private fun createOldDatabase(version: Int, populate: (SQLiteDatabase) -> Unit) {
        val oldSchema = File("schemas/com.heforgor.moneynote.ledger.LedgerDatabase/$version.json")
            .let { if (it.exists()) it else File("app", it.path) }
        val schema = JSONObject(oldSchema.readText()).getJSONObject("database")
        val file = context.getDatabasePath(databaseName)
        file.parentFile?.mkdirs()
        SQLiteDatabase.openOrCreateDatabase(file, null).use { prior ->
            val entities = schema.getJSONArray("entities")
            for (index in 0 until entities.length()) {
                val entity = entities.getJSONObject(index)
                prior.execSQL(entity.getString("createSql").replace("\${TABLE_NAME}", entity.getString("tableName")))
                val indices = entity.optJSONArray("indices") ?: continue
                for (i in 0 until indices.length()) {
                    prior.execSQL(indices.getJSONObject(i).getString("createSql")
                        .replace("\${TABLE_NAME}", entity.getString("tableName")))
                }
            }
            val setup = schema.getJSONArray("setupQueries")
            for (i in 0 until setup.length()) prior.execSQL(setup.getString(i))
            populate(prior)
            prior.version = version
        }
    }

    private suspend fun withDatabase(block: suspend (LedgerDatabase) -> Unit) {
        val db = Room.databaseBuilder(context, LedgerDatabase::class.java, databaseName)
            .addMigrations(LedgerDatabase.MIGRATION_1_2, LedgerDatabase.MIGRATION_2_3, LedgerDatabase.MIGRATION_3_4,
                LedgerDatabase.MIGRATION_4_5, LedgerDatabase.MIGRATION_5_6).build()
        try {
            block(db)
        } finally {
            db.close()
        }
    }

    private fun memo(id: String, day: Long) = DayMemo(id, day, "메모", "본문", MemoColor.DEFAULT, false, 0, 0)
}
