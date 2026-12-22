package com.heforgor.moneynote.ledger

import android.content.Context
import androidx.room.*
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import kotlinx.coroutines.flow.Flow
import java.util.UUID

internal fun ledgerId(): String = UUID.randomUUID().toString()

@Entity(
    tableName = "trades",
    foreignKeys = [
        ForeignKey(Asset::class, ["id"], ["assetId"]),
        ForeignKey(Asset::class, ["id"], ["destinationId"]),
        ForeignKey(Category::class, ["id"], ["categoryId"]),
        ForeignKey(Trade::class, ["id"], ["transferId"], onDelete = ForeignKey.CASCADE)
    ],
    indices = [Index("day"), Index("assetId"), Index("destinationId"), Index("categoryId"),
        Index(value = ["transferId"], unique = true)]
)
internal data class Trade(
    @PrimaryKey val id: String,
    val kind: TradeKind,
    val day: Long,
    val minute: Int,
    val amount: Long,
    val assetId: String,
    val destinationId: String?,
    val categoryId: String?,
    val title: String,
    val memo: String,
    val revision: Long,
    val transferId: String? = null
)

@Entity(
    tableName = "categories",
    foreignKeys = [ForeignKey(Category::class, ["id"], ["parentId"])],
    indices = [Index("parentId")]
)
internal data class Category(
    @PrimaryKey val id: String,
    val kind: TradeKind,
    val name: String,
    val icon: String,
    val orderIndex: Int,
    val parentId: String? = null,
    val subcategories: Boolean = false,
    val active: Boolean = true
)

@Entity(tableName = "assets")
internal data class Asset(
    @PrimaryKey val id: String,
    val kind: AssetKind,
    val name: String,
    val openingBalance: Long,
    val orderIndex: Int,
    val active: Boolean = true
)

@Entity(tableName = "tags")
internal data class Tag(@PrimaryKey val id: String, val name: String, val active: Boolean = true)

@Entity(
    tableName = "trade_tags",
    primaryKeys = ["tradeId", "tagId"],
    foreignKeys = [
        ForeignKey(Trade::class, ["id"], ["tradeId"], onDelete = ForeignKey.CASCADE),
        ForeignKey(Tag::class, ["id"], ["tagId"])
    ],
    indices = [Index("tagId")]
)
internal data class TradeTag(val tradeId: String, val tagId: String)

@Entity(
    tableName = "trade_photos",
    foreignKeys = [ForeignKey(Trade::class, ["id"], ["tradeId"], onDelete = ForeignKey.CASCADE)],
    indices = [Index("tradeId")]
)
internal data class TradePhoto(@PrimaryKey val id: String, val tradeId: String, val jpeg: ByteArray)

@Entity(tableName = "day_memos", indices = [Index("day")])
internal data class DayMemo(
    @PrimaryKey val id: String,
    val day: Long,
    val title: String,
    val body: String,
    val color: MemoColor,
    val pinned: Boolean,
    val createdAt: Long,
    val updatedAt: Long
)

internal enum class MemoColor { DEFAULT, ROSE, SAND, MINT, BLUE }

@Entity(
    tableName = "budgets",
    foreignKeys = [ForeignKey(Category::class, ["id"], ["categoryId"])],
    indices = [Index(value = ["categoryId"], unique = true)]
)
internal data class Budget(@PrimaryKey val id: String, val categoryId: String?, val amount: Long)

internal data class MessageCategoryHistory(val title: String, val categoryId: String?)

@Dao
internal interface LedgerDao {
    @Query("SELECT * FROM trades ORDER BY day DESC, minute DESC, id")
    fun observeTrades(): Flow<List<Trade>>
    @Query("SELECT * FROM categories ORDER BY orderIndex, id")
    fun observeCategories(): Flow<List<Category>>
    @Query("SELECT * FROM assets ORDER BY orderIndex, id")
    fun observeAssets(): Flow<List<Asset>>
    @Query("SELECT * FROM tags ORDER BY name, id")
    fun observeTags(): Flow<List<Tag>>

    @Query("SELECT * FROM day_memos ORDER BY day DESC, pinned DESC, updatedAt DESC, id")
    fun observeMemos(): Flow<List<DayMemo>>
    @Query("SELECT * FROM day_memos WHERE id = :id")
    suspend fun memo(id: String): DayMemo?
    @Upsert suspend fun putMemo(memo: DayMemo)
    @Query("DELETE FROM day_memos WHERE id = :id")
    suspend fun deleteMemo(id: String)

    @Query("SELECT * FROM budgets ORDER BY categoryId IS NOT NULL, id")
    fun observeBudgets(): Flow<List<Budget>>
    @Query("SELECT * FROM budgets WHERE id = :id")
    suspend fun budget(id: String): Budget?
    @Query("SELECT * FROM budgets WHERE categoryId IS :categoryId LIMIT 1")
    suspend fun budgetFor(categoryId: String?): Budget?
    @Upsert suspend fun putBudget(budget: Budget)
    @Query("DELETE FROM budgets WHERE id = :id")
    suspend fun deleteBudget(id: String)

    @Query("""
        SELECT t.day, t.minute, t.kind, t.title, t.amount, t.memo,
            COALESCE(parent.name, category.name, '') AS category,
            CASE WHEN category.parentId IS NULL THEN '' ELSE category.name END AS subcategory,
            CASE WHEN t.kind = 'TRANSFER' THEN '' ELSE source.name END AS asset,
            CASE WHEN t.kind = 'TRANSFER' THEN source.name ELSE '' END AS outgoing,
            COALESCE(destination.name, '') AS incoming,
            COALESCE((SELECT group_concat(name, ', ') FROM (
                SELECT tag.name AS name FROM trade_tags AS link JOIN tags AS tag ON tag.id = link.tagId
                WHERE link.tradeId = t.id ORDER BY tag.name, tag.id
            )), '') AS tags
        FROM trades AS t
        JOIN assets AS source ON source.id = t.assetId
        LEFT JOIN assets AS destination ON destination.id = t.destinationId
        LEFT JOIN categories AS category ON category.id = t.categoryId
        LEFT JOIN categories AS parent ON parent.id = category.parentId
        WHERE t.day BETWEEN :first AND :last
        ORDER BY t.day DESC, t.minute DESC, t.id
    """)
    suspend fun exportRows(first: Long, last: Long): List<ExportTrade>

    @Query("SELECT * FROM trades WHERE id = :id")
    suspend fun trade(id: String): Trade?
    @Query("SELECT * FROM trades WHERE transferId = :id")
    suspend fun transferFee(id: String): Trade?
    @Query("SELECT * FROM trades WHERE assetId = :id OR destinationId = :id")
    suspend fun assetTrades(id: String): List<Trade>
    @Query("SELECT * FROM assets")
    suspend fun assetList(): List<Asset>
    @Query("SELECT * FROM trade_tags")
    fun observeTradeTags(): Flow<List<TradeTag>>
    @Query("SELECT DISTINCT title, categoryId FROM trades WHERE kind = :kind AND categoryId IS NOT NULL")
    suspend fun messageHistory(kind: TradeKind): List<MessageCategoryHistory>

    @Query("SELECT * FROM trades WHERE kind = :kind AND amount = :amount AND day BETWEEN :first AND :last")
    suspend fun messageTradeCandidates(kind: TradeKind, amount: Long, first: Long, last: Long): List<Trade>
    @Query("SELECT * FROM assets WHERE id = :id")
    suspend fun asset(id: String): Asset?
    @Query("SELECT * FROM categories WHERE id = :id")
    suspend fun category(id: String): Category?
    @Query("SELECT * FROM tags WHERE id = :id")
    suspend fun tag(id: String): Tag?
    @Query("SELECT tagId FROM trade_tags WHERE tradeId = :id")
    suspend fun tagIds(id: String): List<String>
    @Query("SELECT id FROM trade_photos WHERE tradeId = :id ORDER BY rowid")
    suspend fun photoIds(id: String): List<String>
    @Query("SELECT jpeg FROM trade_photos WHERE id = :id")
    suspend fun photo(id: String): ByteArray?

    @Insert suspend fun insertTrade(trade: Trade)
    @Update suspend fun updateTrade(trade: Trade)
    @Query("DELETE FROM trades WHERE id = :id")
    suspend fun deleteTrade(id: String)
    @Query("DELETE FROM trade_tags WHERE tradeId = :id")
    suspend fun clearTags(id: String)
    @Insert suspend fun insertLinks(links: List<TradeTag>)
    @Query("DELETE FROM trade_photos WHERE tradeId = :tradeId AND id = :photoId")
    suspend fun deletePhoto(tradeId: String, photoId: String)
    @Insert suspend fun insertPhoto(photo: TradePhoto)
    @Query("SELECT EXISTS(SELECT 1 FROM trades WHERE assetId = :id OR destinationId = :id)")
    suspend fun hasTrades(id: String): Boolean
    @Insert(onConflict = OnConflictStrategy.IGNORE) suspend fun seedCategories(categories: List<Category>)
    @Insert(onConflict = OnConflictStrategy.IGNORE) suspend fun seedAssets(assets: List<Asset>)
    @Query("SELECT * FROM categories WHERE parentId = :id")
    suspend fun childCategories(id: String): List<Category>
    @Query("SELECT count(*) FROM trades WHERE categoryId IN (:ids)")
    suspend fun categoryTradeCount(ids: List<String>): Int
    @Query("SELECT count(*) FROM budgets WHERE categoryId IN (:ids)")
    suspend fun categoryBudgetCount(ids: List<String>): Int
    @Query("UPDATE trades SET categoryId = :destination, revision = revision + 1 WHERE categoryId IN (:ids)")
    suspend fun moveCategoryTrades(ids: List<String>, destination: String)
    @Query("DELETE FROM categories WHERE id IN (:ids)")
    suspend fun deleteCategories(ids: List<String>)
    @Upsert suspend fun putCategories(categories: List<Category>)
    @Upsert suspend fun putAssets(assets: List<Asset>)
    @Upsert suspend fun putTag(tag: Tag)
}

@Database(
    entities = [Trade::class, Category::class, Asset::class, Tag::class, TradeTag::class, TradePhoto::class, DayMemo::class, Budget::class,
        AssetGroup::class, AssetProfile::class, AssetAdjustment::class, CardExclusion::class,
        LedgerMessage::class, FavoriteTrade::class],
    version = 6,
    exportSchema = true
)
internal abstract class LedgerDatabase : RoomDatabase() {
    abstract fun ledger(): LedgerDao
    abstract fun assetData(): AssetDao
    abstract fun tools(): LedgerToolsDao

    companion object {
        const val NAME = "moneynote-ledger.db"
        val MIGRATION_1_2 = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    """CREATE TABLE IF NOT EXISTS day_memos (
                        id TEXT NOT NULL PRIMARY KEY, day INTEGER NOT NULL, title TEXT NOT NULL,
                        body TEXT NOT NULL, color TEXT NOT NULL, pinned INTEGER NOT NULL,
                        createdAt INTEGER NOT NULL, updatedAt INTEGER NOT NULL
                    )""".trimIndent()
                )
                db.execSQL("CREATE INDEX IF NOT EXISTS index_day_memos_day ON day_memos (day)")
            }
        }
        val MIGRATION_2_3 = object : Migration(2, 3) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    """CREATE TABLE IF NOT EXISTS budgets (
                        id TEXT NOT NULL PRIMARY KEY, categoryId TEXT, amount INTEGER NOT NULL,
                        FOREIGN KEY(categoryId) REFERENCES categories(id) ON UPDATE NO ACTION ON DELETE NO ACTION
                    )""".trimIndent()
                )
                db.execSQL("CREATE UNIQUE INDEX IF NOT EXISTS index_budgets_categoryId ON budgets (categoryId)")
            }
        }
        const val V3_IDENTITY = "408981ed9be71a8b6e2a59c385c52c59"

        val MIGRATION_3_4 = object : Migration(3, 4) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE trades ADD COLUMN transferId TEXT REFERENCES trades(id) ON DELETE CASCADE")
                db.execSQL("CREATE UNIQUE INDEX index_trades_transferId ON trades (transferId)")
            }
        }

        const val V4_IDENTITY = "e379c7189eeca15896cae5e152f535e9"

        val MIGRATION_4_5 = object : Migration(4, 5) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("""CREATE TABLE asset_groups (
                    id TEXT NOT NULL PRIMARY KEY, name TEXT NOT NULL, kind TEXT NOT NULL,
                    position INTEGER NOT NULL, deleted INTEGER NOT NULL)""")
                db.execSQL("""CREATE TABLE asset_profiles (
                    assetId TEXT NOT NULL PRIMARY KEY REFERENCES assets(id) ON DELETE CASCADE,
                    groupId TEXT REFERENCES asset_groups(id), memo TEXT NOT NULL,
                    includeInTotal INTEGER NOT NULL, deleted INTEGER NOT NULL, openedDay INTEGER,
                    paymentAssetId TEXT REFERENCES assets(id), phone TEXT NOT NULL, smsKeyword TEXT NOT NULL,
                    app TEXT NOT NULL, closingDay INTEGER, paymentDay INTEGER, mode TEXT NOT NULL, goal INTEGER)""")
                db.execSQL("CREATE INDEX index_asset_profiles_groupId ON asset_profiles(groupId)")
                db.execSQL("CREATE INDEX index_asset_profiles_paymentAssetId ON asset_profiles(paymentAssetId)")
                db.execSQL("""CREATE TABLE asset_adjustments (
                    id TEXT NOT NULL PRIMARY KEY, assetId TEXT NOT NULL REFERENCES assets(id),
                    day INTEGER NOT NULL, minute INTEGER NOT NULL, delta INTEGER NOT NULL)""")
                db.execSQL("CREATE INDEX index_asset_adjustments_assetId ON asset_adjustments(assetId)")
                db.execSQL("""CREATE TABLE card_exclusions (
                    tradeId TEXT NOT NULL PRIMARY KEY REFERENCES trades(id) ON DELETE CASCADE)""")
            }
        }

        const val V5_IDENTITY = "a40858c62954f1dbf42ef8f40944cf2b"

        val MIGRATION_5_6 = object : Migration(5, 6) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("""CREATE TABLE ledger_messages (
                    id TEXT NOT NULL PRIMARY KEY, channel TEXT NOT NULL, sender TEXT NOT NULL,
                    receivedAt INTEGER NOT NULL, body TEXT NOT NULL, pending INTEGER NOT NULL)""")
                db.execSQL("""CREATE TABLE favorite_trades (
                    sourceId TEXT NOT NULL PRIMARY KEY, kind TEXT NOT NULL, amount TEXT NOT NULL,
                    categoryId TEXT, assetId TEXT, destinationId TEXT, title TEXT NOT NULL,
                    memo TEXT NOT NULL, tagIds TEXT NOT NULL, position INTEGER NOT NULL)""")
            }
        }

        @Volatile private var instance: LedgerDatabase? = null

        fun open(context: Context): LedgerDatabase = instance ?: synchronized(this) {
            instance ?: Room.databaseBuilder(context.applicationContext, LedgerDatabase::class.java, NAME)
                .addMigrations(MIGRATION_1_2, MIGRATION_2_3, MIGRATION_3_4, MIGRATION_4_5, MIGRATION_5_6).build().also { instance = it }
        }
    }
}
