package com.heforgor.moneynote.ledger

import java.math.BigInteger
import java.time.LocalDate
import java.time.YearMonth
import org.junit.Assert.*
import org.junit.Test

class LedgerReportsTest {
    @Test fun weeksOverlapAcrossMonthsAndYearsWithoutDuplicatingMonthOrYearTotals() {
        val november = YearMonth.of(2026, 11)
        val december = november.plusMonths(1)
        val shared = ledgerWeek(LocalDate.of(2026, 12, 2))
        assertEquals(LocalDate.of(2026, 11, 29), shared.first)
        assertEquals(LocalDate.of(2026, 12, 5), shared.last)
        assertEquals(shared, ledgerMonthWeeks(november).first())
        assertEquals(shared, ledgerMonthWeeks(december).last())
        assertEquals(listOf(5, 5, 4), listOf(november, december, YearMonth.of(2026, 2)).map { ledgerMonthWeeks(it).size })

        val newYearWeek = ledgerWeek(LocalDate.of(2027, 1, 1))
        val entries = listOf(
            trade(TradeKind.EXPENSE, 100, day = shared.first),
            trade(TradeKind.EXPENSE, 200, day = shared.last),
            trade(TradeKind.INCOME, 300, day = newYearWeek.first),
            trade(TradeKind.INCOME, 400, day = newYearWeek.last)
        )
        assertEquals(300.toBigInteger(), totals(entries.filter { it.day in shared }).expense)
        assertEquals(700.toBigInteger(), totals(entries.filter { it.day in newYearWeek }).income)
        assertEquals(newYearWeek, ledgerMonthWeeks(december).first())
        assertEquals(newYearWeek, ledgerMonthWeeks(december.plusMonths(1)).last())
        val months = ledgerMonths(2026, entries)
        assertEquals(100.toBigInteger(), months[november]?.expense)
        assertEquals(200.toBigInteger(), months[december]?.expense)
        assertEquals(300.toBigInteger(), totals(entries.filter { it.day in yearRange(2026) }).income)
    }

    @Test fun budgetsAreIndependentAndParentIncludesChildExpenses() {
        val food = Category("food", TradeKind.EXPENSE, "식비", "", 0, subcategories = true)
        val coffee = Category("coffee", TradeKind.EXPENSE, "커피", "", 0, parentId = food.id)
        val entries = listOf(
            trade(TradeKind.EXPENSE, 500, category = food.id), trade(TradeKind.EXPENSE, 750, category = coffee.id),
            trade(TradeKind.EXPENSE, 800), trade(TradeKind.TRANSFER, 900, category = coffee.id),
            trade(TradeKind.INCOME, 900, category = coffee.id)
        )
        val budgets = listOf(Budget("all", null, 3000), Budget("food-budget", food.id, 1000),
            Budget("coffee-budget", coffee.id, 1000))
        val results = budgetUsage(budgets, listOf(food, coffee), entries).associateBy { it.budget.id }
        assertEquals(2050.toBigInteger(), results["all"]?.spent)
        assertEquals(1250.toBigInteger(), results["food-budget"]?.spent)
        assertEquals((-250).toBigInteger(), results["food-budget"]?.remaining)
        assertEquals(1f, results["food-budget"]!!.progress, 0f)
        assertEquals(250.toBigInteger(), results["coffee-budget"]?.remaining)
        assertTrue(budgetUsage(budgets, listOf(food, coffee), emptyList()).all { it.spent == BigInteger.ZERO })
    }

    @Test fun assetSettlementCountsCardPaymentsOnceAndHandlesZeroComparison() {
        val assets = listOf(
            Asset("cash", AssetKind.CASH, "현금", 0, 0),
            Asset("bank", AssetKind.BANK, "은행", 0, 0),
            Asset("bank2", AssetKind.BANK, "은행2", 0, 1),
            Asset("card", AssetKind.CARD, "카드", 0, 0),
            Asset("savings", AssetKind.SAVINGS, "은행이라고 표시된 저축", 0, 0),
            Asset("investment", AssetKind.INVESTMENT, "은행이라고 표시된 투자", 0, 0)
        )
        val current = listOf(
            trade(TradeKind.EXPENSE, 100, asset = "cash"),
            trade(TradeKind.EXPENSE, 200, asset = "bank"),
            trade(TradeKind.EXPENSE, 300, asset = "card"),
            trade(TradeKind.TRANSFER, 200, asset = "bank", destination = "card"),
            trade(TradeKind.TRANSFER, 40, asset = "bank", destination = "bank2"),
            trade(TradeKind.TRANSFER, 30, asset = "cash", destination = "bank"),
            trade(TradeKind.TRANSFER, 40, asset = "bank2", destination = "cash"),
            trade(TradeKind.TRANSFER, 50, asset = "bank", destination = "savings"),
            trade(TradeKind.TRANSFER, 60, asset = "bank", destination = "investment"),
            trade(TradeKind.TRANSFER, 70, asset = "savings", destination = "bank"),
            trade(TradeKind.TRANSFER, 80, asset = "investment", destination = "bank"),
            trade(TradeKind.TRANSFER, 90, asset = "cash", destination = "card"),
            trade(TradeKind.TRANSFER, 20, asset = "card", destination = "cash")
        )
        val value = assetSettlement(current, listOf(trade(TradeKind.EXPENSE, 400)), assets)
        assertEquals(600.toBigInteger(), value.expense)
        assertEquals(300.toBigInteger(), value.cashAndBankExpense)
        assertEquals(300.toBigInteger(), value.cardExpense)
        assertEquals(400.toBigInteger(), value.cashAndBankTransfers)
        assertEquals("150", value.previousRatio?.toPlainString())
        assertNull(assetSettlement(current, emptyList(), assets).previousRatio)
    }

    @Test fun exportPeriodsUseActualLeapAndYearBoundaries() {
        val all = listOf(trade(TradeKind.EXPENSE, 100, day = LocalDate.of(2023, 4, 8)))
        val periods = ledgerExportPeriods(YearMonth.of(2024, 3), all)
        assertEquals(LocalDate.of(2024, 2, 29), periods[1].last)
        assertEquals(LocalDate.of(2024, 1, 1), periods[2].first)
        assertEquals(LocalDate.of(2023, 12, 31), periods[3].last)
        assertEquals(LocalDate.of(2023, 4, 8), periods[4].first)
        assertTrue(periods[4].all)
        assertEquals(LocalDate.of(2023, 12, 31), ledgerExportPeriods(YearMonth.of(2024, 1), emptyList())[1].last)
    }

    private fun trade(
        kind: TradeKind, amount: Long, day: LocalDate = LocalDate.of(2026, 12, 1),
        asset: String = "cash", destination: String? = null, category: String? = null
    ) = Trade("test", kind, day.toEpochDay(), 0, amount, asset, destination, category, "", "", 1)
}
