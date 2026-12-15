package com.heforgor.moneynote.ledger

import java.time.LocalDateTime
import org.junit.Assert.*
import org.junit.Test

class QuickEntryParserTest {
    private val now = LocalDateTime.of(2026, 12, 15, 14, 37, 12)
    private val cafe = Category("cafe", TradeKind.EXPENSE, "카페/간식", "☕", 0)
    private val food = Category("food", TradeKind.EXPENSE, "식비", "🍚", 1)
    private val cash = Asset("cash", AssetKind.CASH, "현금", 0L, 0)
    private val snapshot = LedgerSnapshot(categories = listOf(cafe, food), assets = listOf(cash))

    @Test fun recognizesWonAndLocalTimestamp() {
        for (input in listOf("커피 4000원", "커피 4,000원", "커피4,000 원", "커피 4 000", "커피 0004000")) {
            val draft = recognizeQuickExpense(input, snapshot, now)!!
            assertEquals("커피", draft.title)
            assertEquals("4000", draft.amount)
            assertEquals(TradeKind.EXPENSE, draft.kind)
            assertEquals(now.toLocalDate(), draft.day)
            assertEquals(now.toLocalTime().withSecond(0), draft.time)
            assertEquals(cafe.id, draft.categoryId)
            assertNull(draft.assetId)
        }
        assertEquals(food.id, recognizeQuickExpense("치킨 2,000원", snapshot)?.categoryId)
    }

    @Test fun rejectsInvalidOrAmbiguousAmounts() {
        for (text in listOf(
            "4000원", "커피", "커피 0원", "커피 -4000원", "커피 - 4000원",
            "커피 1.5원", "커피 4,00원", "커피 1, 20원", "커피 9999999999999999원"
        )) {
            assertNull(text, recognizeQuickExpense(text, snapshot))
        }
    }

    @Test fun usesActiveHistoryAndUserCategoriesBeforeKeywordFallback() {
        val custom = Category("custom", TradeKind.EXPENSE, "외식", "🍴", 2)
        val trade = Trade("trade", TradeKind.EXPENSE, 1, 2, 3, cash.id,
            null, custom.id, "치킨", "", 1)
        val history = snapshot.copy(categories = snapshot.categories + custom, trades = listOf(trade))
        assertEquals(custom.id, recognizeQuickExpense("치킨 3000", history)?.categoryId)
        assertEquals(custom.id, recognizeQuickExpense("외식 3000", history)?.categoryId)
        assertNull(recognizeQuickExpense("외식 3000", history.copy(
            categories = snapshot.categories + custom.copy(active = false)
        ))?.categoryId)
        assertNull(recognizeQuickExpense("택시 커피 3000", history)?.categoryId)
    }

    @Test fun selectsOnlyUniquelyNamedExplicitAssets() {
        val draft = recognizeQuickExpense("커피 @현금 3,000원", snapshot)!!
        assertEquals("커피", draft.title)
        assertEquals(cash.id, draft.assetId)
        val ambiguous = snapshot.copy(assets = listOf(cash, cash.copy(id = "other")))
        assertNull(recognizeQuickExpense("커피 @현금 3,000원", ambiguous)?.assetId)
    }
}
