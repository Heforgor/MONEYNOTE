package com.heforgor.moneynote.ledger

import androidx.room.Room
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class CategoryManagementTest {
    @Test fun preferencesPersistSeparatelyAndOffModePreservesExistingLinks() = runBlocking {
        val context = RuntimeEnvironment.getApplication()
        val modes = CategoryPreferences(context)
        assertTrue(modes.write(TradeKind.INCOME, true))
        assertTrue(modes.write(TradeKind.EXPENSE, false))
        val persisted = CategoryPreferences(context).read()
        assertEquals(mapOf(TradeKind.INCOME to true, TradeKind.EXPENSE to false), persisted)
        withLedger { db, _ ->
            val dao = db.ledger()
            val repo = LedgerRepository(db) { persisted.getValue(it) }
            val child = expense("child", "parent")
            repo.putCategories(listOf(expense("parent"), child))
            val previous = trade("existing", child.id)
            dao.insertTrade(previous)
            assertTrue(runCatching { repo.save(TradeDraft(amount = "20", assetId = "default-CASH", categoryId = child.id)) }.isFailure)
            repo.save(repo.load(previous.id).copy(title = "기존 거래"))
            assertEquals(child.id, dao.trade(previous.id)?.categoryId)
            assertEquals(child, dao.category(child.id))
        }
    }

    @Test fun reorderingParentAndChildRowsPreservesTradeLinks() = runBlocking {
        withLedger { db, repo ->
            val roots = listOf(expense("root-a"), expense("root-b"))
            val children = listOf(expense("child-a", "root-a"), expense("child-b", "root-a"))
            repo.putCategories(roots + children)
            val previous = trade("linked", "child-a")
            db.ledger().insertTrade(previous)

            for (rows in listOf(roots, children)) {
                repo.putCategories(reordered(rows, 0, 1).mapIndexed { index, entry ->
                    entry.copy(orderIndex = index)
                })
                assertEquals(0, db.ledger().category(rows[1].id)?.orderIndex)
                assertEquals(1, db.ledger().category(rows[0].id)?.orderIndex)
            }
            assertEquals("root-a", db.ledger().category("child-a")?.parentId)
            assertEquals(previous, db.ledger().trade(previous.id))
        }
    }

    @Test fun hideKeepsHistoricalCategoriesTransactionsAndBudgets() = runBlocking {
        withLedger { db, repo ->
            val dao = db.ledger()
            repo.putCategories(listOf(expense("parent"), expense("child", "parent")))
            val previous = trade("kept", "child")
            dao.insertTrade(previous)
            val budget = Budget("budget", "parent", 500)
            dao.putBudget(budget)
            repo.removeCategory("parent", CategoryImpact(setOf("child"), 1, 1), null)
            assertEquals(false, dao.category("parent")?.active)
            assertEquals(false, dao.category("child")?.active)
            assertEquals(previous, dao.trade(previous.id))
            assertEquals(budget, dao.budget(budget.id))
        }
    }

    @Test fun moveChangesOnlyCategoryAndRevisionAndRejectsInvalidOrBudgetedMoves() = runBlocking {
        withLedger { db, repo ->
            val dao = db.ledger()
            repo.putCategories(listOf(expense("parent"), expense("other"), expense("child", "parent")))
            val previous = trade("moving", "child")
            dao.insertTrade(previous)
            val impact = CategoryImpact(setOf("child"), 1, 0)
            for (invalid in listOf("parent", "child", "default-INCOME-0", "missing")) {
                assertTrue(runCatching { repo.removeCategory("parent", impact, invalid) }.isFailure)
                assertEquals(previous, dao.trade(previous.id))
            }
            dao.putBudget(Budget("budget", "child", 500))
            assertTrue(runCatching { repo.removeCategory("parent", impact, "other") }.isFailure)
            assertTrue(runCatching { repo.removeCategory("parent", impact.copy(budgets = 1), "other") }.isFailure)
            assertEquals(previous, dao.trade(previous.id))
            assertNotNull(dao.category("child"))
            dao.deleteBudget("budget")

            repo.removeCategory("child", CategoryImpact(emptySet(), 1, 0), "parent")
            val moved = previous.copy(categoryId = "parent", revision = previous.revision + 1)
            assertEquals(moved, dao.trade(previous.id))
            assertNull(dao.category("child"))
            repo.removeCategory("other", CategoryImpact(emptySet(), 0, 0), null)
            assertNull(dao.category("other"))
        }
    }

    private suspend fun withLedger(action: suspend (LedgerDatabase, LedgerRepository) -> Unit) {
        val db = Room.inMemoryDatabaseBuilder(RuntimeEnvironment.getApplication(), LedgerDatabase::class.java).build()
        try {
            val repo = LedgerRepository(db)
            repo.seed()
            action(db, repo)
        } finally { db.close() }
    }

    private fun expense(id: String, parent: String? = null) =
        Category(id, TradeKind.EXPENSE, id, "", 0, parent)

    private fun trade(id: String, category: String) =
        Trade(id, TradeKind.EXPENSE, 20_100, 725, 250, "default-CASH", null, category, "항목", "메모", 1L)
}
