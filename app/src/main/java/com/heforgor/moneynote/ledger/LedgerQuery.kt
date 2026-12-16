package com.heforgor.moneynote.ledger

import java.math.BigInteger
import java.time.LocalDate
import java.time.YearMonth
import java.util.Locale

internal fun ledgerSearchKey(text: String): String = text.filterNot(Char::isWhitespace).lowercase(Locale.ROOT)

internal class LedgerSearchIndex(entries: List<Trade>) {
    private val indexed = entries.map { Entry(it, ledgerSearchKey(it.title), ledgerSearchKey(it.memo)) }
    private data class Entry(val trade: Trade, val title: String, val memo: String)

    fun suggestions(query: String): List<String> {
        val key = ledgerSearchKey(query)
        if (key.isEmpty()) return emptyList()
        return indexed.asSequence().filter { key in it.title }.distinctBy { it.title }
            .take(8).map { it.trade.title }.toList()
    }

    fun results(query: String): List<Trade> {
        val key = ledgerSearchKey(query)
        return indexed.filter { key in it.title || key in it.memo }.map(Entry::trade)
    }
}

internal enum class SearchPeriod(val title: String) {
    ALL("전체"), WEEK("주간"), MONTH("월간"), YEAR("연간"), CUSTOM("기간")
}

internal fun searchDays(period: SearchPeriod, anchor: LocalDate, start: Long?, end: Long?): LongRange? = when (period) {
    SearchPeriod.ALL -> null
    SearchPeriod.WEEK -> ledgerWeek(anchor).let { it.first.toEpochDay()..it.last.toEpochDay() }
    SearchPeriod.MONTH -> monthRange(YearMonth.from(anchor)).let { it.first.toEpochDay()..it.last.toEpochDay() }
    SearchPeriod.YEAR -> yearRange(anchor.year).let { it.first.toEpochDay()..it.last.toEpochDay() }
    SearchPeriod.CUSTOM -> if (start != null && end != null && start <= end) start..end else null
}

internal fun assetMatches(trade: Trade, assets: Set<String>): Boolean =
    assets.isEmpty() || trade.assetId in assets || (trade.kind == TradeKind.TRANSFER && trade.destinationId in assets)

internal fun categoryMatches(trade: Trade, selected: Set<String>, parents: Map<String, String?>): Boolean =
    trade.categoryId in selected || parents[trade.categoryId] in selected

internal fun filterLedger(
    entries: List<Trade>, assets: Set<String>, income: Set<String>, expense: Set<String>,
    parents: Map<String, String?>
): List<Trade> = entries.filter { trade ->
    assetMatches(trade, assets) && ((income.isEmpty() && expense.isEmpty()) || when (trade.kind) {
        TradeKind.INCOME -> categoryMatches(trade, income, parents)
        TradeKind.EXPENSE -> categoryMatches(trade, expense, parents)
        TradeKind.TRANSFER -> false
    })
}

internal fun matchingAmounts(entries: List<Trade>): List<String> {
    val totals = totals(entries)
    val transfer = entries.asSequence().filter { it.kind == TradeKind.TRANSFER }
        .fold(BigInteger.ZERO) { amount, trade -> amount + trade.amount.toBigInteger() }
    return listOf(totals.income, totals.expense, transfer).map(::formatMoney)
}

internal fun filterRatio(selected: BigInteger, total: BigInteger): Float =
    if (total.signum() <= 0) 0f else (selected.toDouble() / total.toDouble()).coerceIn(0.0, 1.0).toFloat()
