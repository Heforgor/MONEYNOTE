package com.heforgor.moneynote.ledger

import java.math.BigDecimal
import java.math.BigInteger
import java.math.RoundingMode
import java.time.LocalDate
import java.time.YearMonth

internal data class LedgerDateRange(val first: LocalDate, val last: LocalDate) {
    private val days = first.toEpochDay()..last.toEpochDay()
    operator fun contains(day: Long): Boolean = day in days
    operator fun contains(day: LocalDate): Boolean = day.toEpochDay() in this
}

internal fun monthRange(month: YearMonth) = LedgerDateRange(month.atDay(1), month.atEndOfMonth())
internal fun yearRange(year: Int) = LedgerDateRange(LocalDate.of(year, 1, 1), LocalDate.of(year, 12, 31))

internal fun ledgerWeek(day: LocalDate): LedgerDateRange {
    val sunday = day.minusDays((day.dayOfWeek.value % 7).toLong())
    return LedgerDateRange(sunday, sunday.plusDays(6))
}

internal fun ledgerMonthWeeks(month: YearMonth): List<LedgerDateRange> {
    val first = ledgerWeek(month.atDay(1)).first
    return generateSequence(ledgerWeek(month.atEndOfMonth())) { week ->
        week.first.minusWeeks(1).takeIf { it >= first }?.let(::ledgerWeek)
    }.toList()
}

internal fun ledgerMonths(year: Int, trades: List<Trade>): Map<YearMonth, Totals> {
    val range = yearRange(year)
    return trades.asSequence().filter { it.day in range }
        .groupBy { YearMonth.from(LocalDate.ofEpochDay(it.day)) }
        .mapValues { totals(it.value) }
}

internal val emptyLedgerTotals = Totals(BigInteger.ZERO, BigInteger.ZERO)

internal data class BudgetUsage(val budget: Budget, val spent: BigInteger) {
    val remaining: BigInteger get() = budget.amount.toBigInteger() - spent
    val progress: Float get() = spent.min(budget.amount.toBigInteger()).toBigDecimal()
        .divide(budget.amount.toBigDecimal(), 5, RoundingMode.HALF_UP).toFloat()
}

internal fun budgetUsage(budgets: List<Budget>, categories: List<Category>, monthTrades: List<Trade>): List<BudgetUsage> {
    val parentByCategory = categories.associate { it.id to it.parentId }
    val spending = mutableMapOf<String, BigInteger>()
    var totalExpense = BigInteger.ZERO
    for (trade in monthTrades) {
        if (trade.kind != TradeKind.EXPENSE) continue
        val amount = trade.amount.toBigInteger()
        totalExpense += amount
        val category = trade.categoryId ?: continue
        spending[category] = spending.getOrDefault(category, BigInteger.ZERO) + amount
        val parent = parentByCategory[category]
        if (parent != null && parent != category) {
            spending[parent] = spending.getOrDefault(parent, BigInteger.ZERO) + amount
        }
    }
    return orderedBudgets(budgets, categories).map { budget ->
        BudgetUsage(budget, budget.categoryId?.let { spending[it] ?: BigInteger.ZERO } ?: totalExpense)
    }
}

internal fun orderedBudgets(budgets: List<Budget>, categories: List<Category>): List<Budget> {
    val order = categories.mapIndexed { index, category -> category.id to index }.toMap()
    return budgets.sortedBy { if (it.categoryId == null) -1 else order[it.categoryId] ?: Int.MAX_VALUE }
}

internal data class AssetSettlement(
    val expense: BigInteger, val previousExpense: BigInteger,
    val cashAndBankExpense: BigInteger, val cardExpense: BigInteger, val cashAndBankTransfers: BigInteger
) {
    val previousRatio: BigDecimal? get() = if (previousExpense.signum() == 0) null else expense.toBigDecimal()
        .movePointRight(2).divide(previousExpense.toBigDecimal(), 1, RoundingMode.HALF_UP).stripTrailingZeros()
}

internal fun assetSettlement(current: List<Trade>, previous: List<Trade>, assets: List<Asset>): AssetSettlement {
    val kinds = assets.associate { it.id to it.kind }
    var cash = BigInteger.ZERO
    var card = BigInteger.ZERO
    var outgoing = BigInteger.ZERO
    for (trade in current) {
        val source = kinds[trade.assetId]
        val destination = kinds[trade.destinationId]
        val cashOrBank = source == AssetKind.CASH || source == AssetKind.BANK
        when (trade.kind) {
            TradeKind.EXPENSE -> if (cashOrBank) cash += trade.amount.toBigInteger()
                else if (kinds[trade.assetId] == AssetKind.CARD) card += trade.amount.toBigInteger()
            TradeKind.TRANSFER -> {
                // Settlement excludes only the specified internal routes; other established routes retain their scope.
                val internal = (source == AssetKind.BANK && (destination == AssetKind.BANK || destination == AssetKind.CASH)) ||
                    (source == AssetKind.CASH && destination == AssetKind.BANK)
                if (cashOrBank && !internal) outgoing += trade.amount.toBigInteger()
            }
            TradeKind.INCOME -> Unit
        }
    }
    return AssetSettlement(totals(current).expense, totals(previous).expense, cash, card, outgoing)
}
