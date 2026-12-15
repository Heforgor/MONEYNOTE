package com.heforgor.moneynote.ledger

import java.math.BigDecimal
import java.math.BigInteger
import java.math.RoundingMode
import java.time.LocalDate
import java.time.YearMonth
import java.time.format.DateTimeFormatter
import java.util.Locale

internal enum class StatisticsPeriod(val label: String) {
    WEEK("주간"), MONTH("월간"), YEAR("연간"), CUSTOM("기간")
}

internal val statisticsDateFormat: DateTimeFormatter = DateTimeFormatter.ofPattern("yy.MM.dd", Locale.KOREA)
private val statisticsMonthFormat = DateTimeFormatter.ofPattern("yyyy년 M월", Locale.KOREA)
private val chartWeekFormat = DateTimeFormatter.ofPattern("M.d", Locale.KOREA)

internal data class StatisticsRange(
    val period: StatisticsPeriod,
    val anchor: LocalDate,
    val customStart: LocalDate? = null,
    val customEnd: LocalDate? = null
) {
    val range: LedgerDateRange get() = when (period) {
        StatisticsPeriod.WEEK -> ledgerWeek(anchor)
        StatisticsPeriod.MONTH -> monthRange(YearMonth.from(anchor))
        StatisticsPeriod.YEAR -> yearRange(anchor.year)
        StatisticsPeriod.CUSTOM -> LedgerDateRange(requireNotNull(customStart), requireNotNull(customEnd))
    }

    val label: String get() = when (period) {
        StatisticsPeriod.MONTH -> anchor.format(statisticsMonthFormat)
        StatisticsPeriod.YEAR -> "${anchor.year}년"
        else -> range.statisticsLabel()
    }

    fun select(target: StatisticsPeriod): StatisticsRange {
        if (target == period) return this
        val current = range
        return if (target == StatisticsPeriod.CUSTOM) copy(period = target, customStart = current.first, customEnd = current.last)
        else copy(period = target, anchor = if (period == StatisticsPeriod.CUSTOM) current.last else anchor)
    }

    fun step(offset: Long): StatisticsRange = when (period) {
        StatisticsPeriod.WEEK -> copy(anchor = anchor.plusWeeks(offset))
        StatisticsPeriod.MONTH -> copy(anchor = anchor.plusMonths(offset))
        StatisticsPeriod.YEAR -> copy(anchor = anchor.plusYears(offset))
        StatisticsPeriod.CUSTOM -> this
    }

    fun withCustomDate(start: Boolean, date: LocalDate): StatisticsRange? {
        val current = range
        val first = if (start) date else current.first
        val last = if (start) current.last else date
        return if (first > last) null else copy(customStart = first, customEnd = last)
    }

    fun chartPeriods(): List<Pair<String, LedgerDateRange>> = when (period) {
        StatisticsPeriod.WEEK -> (7L downTo 0L).map { offset ->
            val week = ledgerWeek(anchor.minusWeeks(offset))
            week.first.format(chartWeekFormat) to week
        }
        StatisticsPeriod.YEAR -> (1..12).map { month ->
            "${month}월" to monthRange(YearMonth.of(anchor.year, month))
        }
        StatisticsPeriod.MONTH, StatisticsPeriod.CUSTOM -> {
            val end = YearMonth.from(if (period == StatisticsPeriod.CUSTOM) range.last else anchor)
            (7L downTo 0L).map { offset ->
                val month = end.minusMonths(offset)
                "${month.monthValue}월" to monthRange(month)
            }
        }
    }
}

internal fun LedgerDateRange.statisticsLabel() =
    "${first.format(statisticsDateFormat)} ~ ${last.format(statisticsDateFormat)}"

internal const val STATS_UNCLASSIFIED = "unclassified"
internal const val STATS_ALL = "all"
internal const val STATS_UNASSIGNED_CHILD = "unassigned-child"
internal fun statisticsCategoryKey(id: String) = "category:$id"

internal data class StatisticsGroup(val key: String, val name: String, val icon: String, val amount: BigInteger)
internal data class StatisticsChild(val group: StatisticsGroup, val available: Boolean)
internal data class StatisticsPoint(val label: String, val amount: BigInteger)
internal data class StatisticsSummary(val total: Totals, val income: List<StatisticsGroup>, val expense: List<StatisticsGroup>) {
    fun groups(kind: TradeKind) = if (kind == TradeKind.INCOME) income else expense
}
internal data class StatisticsDetail(
    val amount: BigInteger,
    val parentAmount: BigInteger,
    val activeChild: String,
    val children: List<StatisticsChild>,
    val trades: List<Trade>,
    val points: List<StatisticsPoint>,
    val chartRange: LedgerDateRange
)

internal class StatisticsIndex(trades: List<Trade>, categories: List<Category>) {
    private val categoriesById = categories.associateBy { it.id }
    private val byDay = trades.filter { it.kind != TradeKind.TRANSFER }.sortedWith(
        compareBy<Trade> { it.day }.thenByDescending { it.minute }.thenBy { it.id }
    )

    private fun lowerBound(day: Long): Int {
        var low = 0
        var high = byDay.size
        while (low < high) {
            val middle = (low + high) ushr 1
            if (byDay[middle].day < day) low = middle + 1 else high = middle
        }
        return low
    }

    private fun entries(range: LedgerDateRange): List<Trade> =
        byDay.subList(lowerBound(range.first.toEpochDay()), lowerBound(range.last.toEpochDay() + 1))

    private fun category(trade: Trade) = categoriesById[trade.categoryId]?.takeIf { it.kind == trade.kind }

    private fun parent(trade: Trade): Category? {
        val own = category(trade) ?: return null
        return if (own.parentId == null) own else categoriesById[own.parentId]?.takeIf { it.kind == trade.kind }
    }

    private fun parentKey(trade: Trade) = parent(trade)?.id?.let(::statisticsCategoryKey) ?: STATS_UNCLASSIFIED
    private fun childKey(trade: Trade) =
        category(trade)?.takeIf { it.parentId != null }?.id?.let(::statisticsCategoryKey) ?: STATS_UNASSIGNED_CHILD

    fun summary(range: LedgerDateRange): StatisticsSummary {
        val entries = entries(range)
        fun groups(kind: TradeKind) = entries.filter { it.kind == kind }.groupBy(::parentKey).map { (key, trades) ->
            val parent = parent(trades.first())
            StatisticsGroup(key, parent?.name ?: "미분류", parent?.icon.orEmpty(), amount(trades))
        }.sortedWith(compareByDescending<StatisticsGroup> { it.amount }.thenBy { it.name }.thenBy { it.key })
        return StatisticsSummary(totals(entries), groups(TradeKind.INCOME), groups(TradeKind.EXPENSE))
    }

    fun groupInfo(key: String, kind: TradeKind): StatisticsGroup? {
        if (key == STATS_UNCLASSIFIED) return StatisticsGroup(key, "미분류", "", BigInteger.ZERO)
        val category = categoriesById[key.removePrefix("category:")]
            ?.takeIf { it.kind == kind && it.parentId == null } ?: return null
        return StatisticsGroup(key, category.name, category.icon, BigInteger.ZERO)
    }

    fun detail(query: StatisticsRange, kind: TradeKind, key: String, child: String, showChildren: Boolean): StatisticsDetail {
        fun forParent(range: LedgerDateRange) = entries(range).filter { it.kind == kind && parentKey(it) == key }
        val parentTrades = forParent(query.range)
        val parentTotal = amount(parentTrades)
        val parentId = key.removePrefix("category:")
        val showBreakdown = showChildren && key != STATS_UNCLASSIFIED
        val candidates = if (showBreakdown) categoriesById.values.filter {
            it.kind == kind && it.parentId == parentId
        } else emptyList()
        val amountsByChild = if (showBreakdown) parentTrades.groupBy(::childKey).mapValues { amount(it.value) }
            else emptyMap()
        val activeChild = if (showBreakdown && (
            child == STATS_UNASSIGNED_CHILD || candidates.any { it.active && statisticsCategoryKey(it.id) == child }
        )) child else STATS_ALL
        val children = if (!showBreakdown) emptyList() else buildList {
            add(StatisticsChild(StatisticsGroup(STATS_ALL, "전체", "", parentTotal), true))
            candidates.sortedWith(compareBy<Category> { it.orderIndex }.thenBy { it.id }).forEach {
                val id = statisticsCategoryKey(it.id)
                if (it.active || id in amountsByChild) add(StatisticsChild(
                    StatisticsGroup(id, it.name, it.icon, amountsByChild[id] ?: BigInteger.ZERO), it.active
                ))
            }
            if (STATS_UNASSIGNED_CHILD in amountsByChild || activeChild == STATS_UNASSIGNED_CHILD) {
                add(StatisticsChild(StatisticsGroup(STATS_UNASSIGNED_CHILD, "기타", "",
                    amountsByChild[STATS_UNASSIGNED_CHILD] ?: BigInteger.ZERO), true))
            }
        }
        fun select(trades: List<Trade>) = if (activeChild == STATS_ALL) trades
            else trades.filter { childKey(it) == activeChild }
        val selectedTrades = select(parentTrades)
        val periods = query.chartPeriods()
        val points = periods.map { (label, period) ->
            val effective = if (query.period == StatisticsPeriod.CUSTOM) {
                val end = minOf(period.last, query.range.last)
                LedgerDateRange(period.first, end)
            } else period
            StatisticsPoint(label, amount(select(forParent(effective))))
        }
        val chartEnd = if (query.period == StatisticsPeriod.CUSTOM) query.range.last else periods.last().second.last
        return StatisticsDetail(amount(selectedTrades), parentTotal, activeChild, children,
            selectedTrades.sortedWith(compareByDescending<Trade> { it.day }.thenByDescending { it.minute }.thenBy { it.id }),
            points, LedgerDateRange(periods.first().second.first, chartEnd))
    }

    private fun amount(entries: List<Trade>): BigInteger =
        entries.fold(BigInteger.ZERO) { sum, trade -> sum + trade.amount.toBigInteger() }
}

internal fun statisticsPercent(amount: BigInteger, total: BigInteger, decimals: Int): BigDecimal? =
    if (total.signum() <= 0 || amount.signum() < 0) null
    else (amount * 100.toBigInteger()).toBigDecimal().divide(total.toBigDecimal(), decimals, RoundingMode.HALF_UP)

internal fun statisticsPiePossible(groups: List<StatisticsGroup>): Boolean =
    groups.isNotEmpty() && groups.none { it.amount.signum() < 0 } && groups.any { it.amount.signum() > 0 }
