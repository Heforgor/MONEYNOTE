package com.heforgor.moneynote.ledger

import java.math.BigInteger
import java.time.LocalDate
import java.time.YearMonth

internal data class AssetTotals(val assets: BigInteger, val debt: BigInteger) {
    val net: BigInteger get() = assets - debt
}

internal fun assetBalance(asset: Asset, snapshot: LedgerSnapshot, day: LocalDate): BigInteger {
    val profile = snapshot.assetSettings.profile(asset.id)
    if (profile.openedDay?.let { it > day.toEpochDay() } == true) return BigInteger.ZERO
    return balance(asset, snapshot.trades.filter { it.day <= day.toEpochDay() }) +
        snapshot.assetSettings.adjustments.asSequence().filter { it.assetId == asset.id && it.day <= day.toEpochDay() }
            .fold(BigInteger.ZERO) { sum, item -> sum + item.delta.toBigInteger() }
}

internal fun assetTotals(snapshot: LedgerSnapshot, day: LocalDate): AssetTotals {
    val eligible = snapshot.assets.filter { asset ->
        val profile = snapshot.assetSettings.profile(asset.id)
        profile.includeInTotal && (profile.openedDay == null || profile.openedDay <= day.toEpochDay())
    }.associate { it.id to it.openingBalance.toBigInteger() }.toMutableMap()
    for (trade in snapshot.trades) {
        if (trade.day > day.toEpochDay()) continue
        eligible.computeIfPresent(trade.assetId) { _, value -> value + assetTradeDelta(trade, trade.assetId) }
        trade.destinationId?.let { id ->
            eligible.computeIfPresent(id) { _, value -> value + assetTradeDelta(trade, id) }
        }
    }
    for (adjustment in snapshot.assetSettings.adjustments) {
        if (adjustment.day <= day.toEpochDay()) {
            eligible.computeIfPresent(adjustment.assetId) { _, value -> value + adjustment.delta.toBigInteger() }
        }
    }
    return AssetTotals(
        eligible.values.filter { it.signum() > 0 }.fold(BigInteger.ZERO, BigInteger::add),
        eligible.values.filter { it.signum() < 0 }.fold(BigInteger.ZERO, BigInteger::subtract)
    )
}

internal fun assetTradeDelta(trade: Trade, assetId: String): BigInteger = when {
    trade.assetId == assetId -> trade.amount.toBigInteger().let { if (trade.kind == TradeKind.INCOME) it else -it }
    trade.kind == TradeKind.TRANSFER && trade.destinationId == assetId -> trade.amount.toBigInteger()
    else -> BigInteger.ZERO
}

internal data class AssetEntry(
    val id: String, val day: Long, val minute: Int, val delta: BigInteger,
    val trade: Trade? = null, val running: BigInteger = BigInteger.ZERO
)

internal fun assetEntries(asset: Asset, snapshot: LedgerSnapshot): List<AssetEntry> {
    val entries = snapshot.trades.asSequence().filter { it.assetId == asset.id || it.destinationId == asset.id }
        .map { AssetEntry(it.id, it.day, it.minute, assetTradeDelta(it, asset.id), it) } +
        snapshot.assetSettings.adjustments.asSequence().filter { it.assetId == asset.id }
            .map { AssetEntry(it.id, it.day, it.minute, it.delta.toBigInteger()) }
    var running = asset.openingBalance.toBigInteger()
    return entries.sortedWith(compareBy<AssetEntry> { it.day }.thenBy { it.minute }.thenBy { it.id })
        .map { running += it.delta; it.copy(running = running) }.toList()
}

internal data class AssetPoint(val label: String, val flow: Totals, val balance: BigInteger)

internal fun assetPoints(
    periods: List<Pair<String, LedgerDateRange>>, snapshot: LedgerSnapshot, asset: Asset?, today: LocalDate
): List<AssetPoint> {
    val entries = asset?.let { assetEntries(it, snapshot) }.orEmpty()
    return periods.map { (label, range) ->
        val end = minOf(range.last, today)
        val flow = if (asset == null) totals(snapshot.trades.filter { it.day in range && it.day <= end.toEpochDay() })
        else assetFlow(entries.filter { it.day in range && it.day <= end.toEpochDay() })
        AssetPoint(label, flow, if (asset == null) assetTotals(snapshot, end).net else assetBalance(asset, snapshot, end))
    }
}

internal fun assetFlow(entries: List<AssetEntry>): Totals {
    var incoming = BigInteger.ZERO
    var outgoing = BigInteger.ZERO
    for (entry in entries) {
        if (entry.trade == null) continue
        if (entry.delta.signum() > 0) incoming += entry.delta else outgoing -= entry.delta
    }
    return Totals(incoming, outgoing)
}

internal data class CardCycle(val first: LocalDate, val last: LocalDate, val closes: LocalDate, val due: LocalDate)
internal data class CardWindows(val billed: CardCycle, val open: CardCycle)

internal fun cardWindows(today: LocalDate, closeDay: Int, paymentDay: Int): CardWindows {
    require(closeDay in 1..31 && paymentDay in 1..31)
    fun day(month: YearMonth, number: Int) = month.atDay(minOf(number, month.lengthOfMonth()))
    fun cycle(month: YearMonth): CardCycle {
        val closing = day(month, closeDay)
        val candidate = day(month, paymentDay)
        return CardCycle(day(month.minusMonths(1), closeDay), closing.minusDays(1), closing,
            if (candidate >= closing) candidate else day(month.plusMonths(1), paymentDay))
    }
    val month = YearMonth.from(today)
    val last = if (day(month, closeDay) <= today) month else month.minusMonths(1)
    return CardWindows(cycle(last), cycle(last.plusMonths(1)))
}

internal const val DEFAULT_CARD_DAY = 1

internal data class CardDebt(
    val windows: CardWindows, val scheduled: BigInteger?, val unbilled: BigInteger?, val undated: BigInteger
)

internal fun cardDebt(asset: Asset, snapshot: LedgerSnapshot, today: LocalDate): CardDebt {
    val profile = snapshot.assetSettings.profile(asset.id)
    val actualDebt = (-assetBalance(asset, snapshot, today)).max(BigInteger.ZERO)
    val windows = cardWindows(today, profile.closingDay ?: DEFAULT_CARD_DAY, profile.paymentDay ?: DEFAULT_CARD_DAY)
    val unsettledStart = windows.open.first.toEpochDay()
    var old = (-asset.openingBalance.toBigInteger()).max(BigInteger.ZERO)
    var billed = BigInteger.ZERO
    var unbilled = BigInteger.ZERO
    var credit = asset.openingBalance.toBigInteger().max(BigInteger.ZERO)
    val entries = assetEntries(asset, snapshot).takeWhile { it.day <= today.toEpochDay() }
    for (entry in entries) {
        if (entry.delta.signum() < 0) {
            val debit = -entry.delta
            val prepaid = credit.min(debit)
            val remaining = debit - prepaid
            credit -= prepaid
            when {
                entry.trade?.kind != TradeKind.EXPENSE || entry.trade.transferId != null -> old += remaining
                entry.day < unsettledStart -> billed += remaining
                else -> unbilled += remaining
            }
        } else if (entry.trade?.kind == TradeKind.TRANSFER && entry.trade.destinationId == asset.id) {
            // An actual payment reduces the oldest debt first. The calendar never marks a bill paid.
            var paymentLeft = entry.delta
            val oldPaid = paymentLeft.min(old)
            old -= oldPaid
            paymentLeft -= oldPaid
            val billedPaid = paymentLeft.min(billed)
            billed -= billedPaid
            paymentLeft -= billedPaid
            val unbilledPaid = paymentLeft.min(unbilled)
            unbilled -= unbilledPaid
            credit += paymentLeft - unbilledPaid
        }
    }
    // A credit without a payment or refund reference cannot be allocated to a statement safely.
    if (old + billed + unbilled != actualDebt) return CardDebt(windows, null, null, actualDebt)
    return CardDebt(windows, billed, unbilled, old)
}

internal data class CardPerformance(
    val range: LedgerDateRange, val amount: BigInteger, val goal: BigInteger?
) {
    val remaining: BigInteger? get() = goal?.minus(amount)
}

internal fun cardPerformance(card: Asset, snapshot: LedgerSnapshot, month: YearMonth, today: LocalDate): CardPerformance {
    val settings = snapshot.assetSettings.profile(card.id)
    val divisor = if (settings.mode == CardPerformanceMode.AVERAGE) 3L else 1L
    val range = LedgerDateRange(month.minusMonths(divisor - 1).atDay(1), month.atEndOfMonth())
    val spent = snapshot.trades.asSequence().filter {
        it.assetId == card.id && it.kind == TradeKind.EXPENSE && it.transferId == null &&
            it.day in range && it.day <= today.toEpochDay() && it.id !in snapshot.assetSettings.exclusions
    }.fold(BigInteger.ZERO) { sum, trade -> sum + trade.amount.toBigInteger() }
    // The average is displayed in whole won, rounded down.
    return CardPerformance(LedgerDateRange(range.first, minOf(range.last, today).coerceAtLeast(range.first)),
        spent / divisor.toBigInteger(), settings.goal?.toBigInteger())
}
