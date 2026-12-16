package com.heforgor.moneynote.ledger

import androidx.compose.ui.unit.dp
import androidx.room.Room
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.math.BigInteger
import java.time.LocalDate

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class LedgerStatisticsTest {
    private val leap = LocalDate.of(2024, 2, 29)
    private val next = leap.plusDays(1)
    private val group = Category("parent", TradeKind.EXPENSE, "식비", "🍽", 0)
    private val other = Category("other", TradeKind.EXPENSE, "식비", "", 1, active = false)
    private val child = Category("child", TradeKind.EXPENSE, "기타", "", 0, group.id)
    private val hiddenChild = Category("archived", TradeKind.EXPENSE, "이전 분류", "", 1, group.id, active = false)
    private val income = Category("salary", TradeKind.INCOME, "수입", "", 0)
    private val categories = listOf(group, other, child, hiddenChild, income)

    @Test fun pieLabelsFitWhenFractionalSpacingFillsBothColumns() {
        val groups = List(8) { index ->
            StatisticsGroup(index.toString(), "Group $index", "", BigInteger.ONE)
        }
        val diameter = 300.dp * 0.53f
        val height = diameter + 60.dp
        val row = 42.dp * 1.2f
        val labels = pieLabels(statisticsSlices(groups, BigInteger.valueOf(8)), height, diameter * 0.77f / 2, row)

        assertEquals(8, labels.size)
        labels.groupBy { it.right }.values.forEach { column ->
            assertEquals(4, column.size)
            assertTrue(column.first().top >= 6.dp)
            assertTrue(column.last().top + row <= height - 6.dp + 0.001.dp)
            column.zipWithNext().forEach { (upper, lower) ->
                assertTrue(lower.top >= upper.top + row - 0.001.dp)
            }
        }
    }

    @Test fun pieLabelsFollowSliceAnglesAndStayOutsideThePieWithinTheChart() {
        val groups = List(10) { index ->
            StatisticsGroup(index.toString(), "Group $index", "", BigInteger.ONE)
        }
        val slices = statisticsSlices(groups, BigInteger.TEN)
        val labels = pieLabels(slices, 310.dp, 80.dp, 42.dp)
        val lefts = labels.map { pieLabelLeft(it, 400.dp, 310.dp, 80.dp, 42.dp, 80.dp) }
        assertEquals(10, labels.size)
        labels.zip(lefts).forEach { (label, left) ->
            assertTrue(left >= 4.dp && left + 80.dp <= 396.dp)
            val innerEdge = if (label.right) left else left + 80.dp
            val dx = kotlin.math.abs((innerEdge - 200.dp).value)
            val dy = (kotlin.math.abs((label.top + 21.dp - 155.dp).value) - 21f).coerceAtLeast(0f)
            assertTrue(dx * dx + dy * dy >= 90f * 90f - 0.1f)
        }
        for (right in listOf(false, true)) {
            val column = labels.zip(lefts).filter { it.first.right == right }
            val middle = column.minBy { kotlin.math.abs((it.first.top + 21.dp - 155.dp).value) }
            val pole = column.maxBy { kotlin.math.abs((it.first.top + 21.dp - 155.dp).value) }
            val inward = if (right) middle.second - pole.second else pole.second - middle.second
            assertTrue(inward > 20.dp)
        }
    }

    @Test fun periodsUseInclusiveSundayLeapDayAndYearBoundaries() {
        val weekly = StatisticsRange(StatisticsPeriod.WEEK, LocalDate.of(2024, 12, 31))
        assertEquals(LocalDate.of(2024, 12, 29), weekly.range.first)
        assertEquals(LocalDate.of(2025, 1, 4), weekly.range.last)
        assertEquals(weekly.range.first.plusWeeks(1), weekly.step(1).range.first)
        assertEquals(8, weekly.chartPeriods().size)
        val month = StatisticsRange(StatisticsPeriod.MONTH, leap)
        assertEquals(leap, month.range.last)
        assertEquals(next, month.step(1).range.first)
        assertEquals(12, month.select(StatisticsPeriod.YEAR).chartPeriods().size)
        val custom = month.select(StatisticsPeriod.CUSTOM)
        assertEquals(month.range, custom.range)
        assertNull(custom.withCustomDate(start = true, date = next))
        assertNull(custom.withCustomDate(start = false, date = leap.minusMonths(1)))
        val data = StatisticsIndex(listOf(
            trade("before", amount = 11, day = leap.minusDays(1)),
            trade("boundary", amount = 21, day = leap),
            trade("after", amount = 31, day = next)
        ), categories)
        assertEquals(52.toBigInteger(), data.summary(
            requireNotNull(custom.withCustomDate(true, leap)?.withCustomDate(false, next)).range
        ).total.expense)
        assertEquals(32.toBigInteger(), data.summary(month.range).total.expense)
    }

    @Test fun parentDetailUsesIdsAndDistinguishesRealOtherFromUnassigned() {
        val trades = listOf(
            trade("direct", amount = 80), trade("actual-other", child.id, 25),
            trade("archived-child", hiddenChild.id, 20), trade("same-name", other.id, 40),
            trade("uncategorized", null, 10), trade("salary", income.id, 1000, kind = TradeKind.INCOME)
        )
        val index = StatisticsIndex(trades, categories)
        val query = StatisticsRange(StatisticsPeriod.MONTH, leap)
        val summary = index.summary(query.range)
        val key = statisticsCategoryKey(group.id)
        assertEquals(totals(trades), summary.total)
        assertEquals(summary.total.expense, summary.expense.sumOf { it.amount })
        assertEquals(listOf(125, 40, 10).map { it.toBigInteger() }, summary.expense.map { it.amount })
        val root = index.detail(query, TradeKind.EXPENSE, key, STATS_ALL, showChildren = true)
        assertEquals(root.amount, root.trades.sumOf { it.amount.toBigInteger() })
        assertEquals(setOf("direct", "actual-other", "archived-child"), root.trades.map { it.id }.toSet())
        assertEquals(listOf(STATS_ALL, statisticsCategoryKey(child.id), statisticsCategoryKey(hiddenChild.id),
            STATS_UNASSIGNED_CHILD), root.children.map { it.group.key })
        assertFalse(root.children.first { it.group.key == statisticsCategoryKey(hiddenChild.id) }.available)
        assertEquals(25.toBigInteger(), index.detail(query, TradeKind.EXPENSE, key,
            statisticsCategoryKey(child.id), true).amount)
        assertEquals(80.toBigInteger(), index.detail(query, TradeKind.EXPENSE, key, STATS_UNASSIGNED_CHILD, true).amount)
        assertEquals(root.amount, index.detail(query, TradeKind.EXPENSE, key,
            statisticsCategoryKey(child.id), false).amount)
        assertEquals(STATS_ALL, index.detail(query, TradeKind.EXPENSE, key,
            statisticsCategoryKey(hiddenChild.id), true).activeChild)
        assertEquals(10.toBigInteger(), index.detail(query, TradeKind.EXPENSE, STATS_UNCLASSIFIED,
            STATS_ALL, true).amount)
    }

    @Test fun chartPeriodsStaySeparateFromCustomTotalsAndHandleZero() {
        val index = StatisticsIndex(listOf(
            trade("early", amount = 50, day = leap.minusMonths(1)),
            trade("equal", amount = 200, day = leap),
            trade("after-end", amount = 900, day = next),
            trade("year-end", amount = 32, day = LocalDate.of(2024, 12, 31))
        ), categories)
        val custom = StatisticsRange(StatisticsPeriod.CUSTOM, leap, leap, leap)
        val key = statisticsCategoryKey(group.id)
        val detail = index.detail(custom, TradeKind.EXPENSE, key, STATS_ALL, false)
        assertEquals(200.toBigInteger(), detail.amount)
        assertEquals(8, detail.points.size)
        assertEquals(50.toBigInteger(), detail.points[6].amount)
        assertEquals(200.toBigInteger(), detail.points.last().amount)
        assertEquals(leap, detail.chartRange.last)
        val annual = index.detail(custom.select(StatisticsPeriod.YEAR), TradeKind.EXPENSE, key, STATS_ALL, false)
        assertEquals(32.toBigInteger(), annual.points.last().amount)
        assertEquals(12, annual.points.size)
        assertTrue(annual.points.any { it.amount == BigInteger.ZERO })
        val weekly = index.detail(custom.select(StatisticsPeriod.WEEK), TradeKind.EXPENSE, key, STATS_ALL, false)
        assertEquals(8, weekly.points.size)
        assertEquals(1100.toBigInteger(), weekly.points.last().amount)
    }

    @Test fun pieUsesExactAmountsWhileOnlyDisplayPercentagesAreRounded() {
        fun group(label: String, amount: Long) = StatisticsGroup(label, label, "", amount.toBigInteger())
        val groups = listOf(group("하나", 10_000_000), group("둘", 1), group("셋", 0))
        val total = 10_000_001.toBigInteger()
        val slices = statisticsSlices(groups, total)
        assertEquals(listOf("하나", "둘"), slices.map { it.group.name })
        assertEquals(0.0, slices.first().start, 0.0)
        assertEquals(360.0, slices.sumOf { it.sweep }, 0.000001)
        assertTrue(slices.last().sweep > 0)
        assertEquals("100.0", statisticsPercent(1.toBigInteger(), 1.toBigInteger(), 1)?.toPlainString())
        assertEquals("33", statisticsPercent(1.toBigInteger(), 3.toBigInteger(), 0)?.toPlainString())
        assertEquals(360.0, statisticsSlices(listOf(group("단일", 1)), BigInteger.ONE).single().sweep, 0.0)
        assertTrue(statisticsSlices(emptyList(), BigInteger.ZERO).isEmpty())
        assertTrue(statisticsSlices(listOf(group("차감", -1), group("일반", 5)), 4.toBigInteger()).isEmpty())
        assertNull(statisticsPercent(BigInteger.ONE, BigInteger.ZERO, 0))
    }

    @Test fun observedEditsAndDeletionUpdateStatisticsWithoutRetypingPaymentOrModifyingHistory() = runBlocking {
        val db = Room.inMemoryDatabaseBuilder(RuntimeEnvironment.getApplication(), LedgerDatabase::class.java).build()
        try {
            val repo = LedgerRepository(db)
            repo.seed()
            val dao = db.ledger()
            val anchor = StatisticsRange(StatisticsPeriod.MONTH, leap)
            val expense = TradeDraft(kind = TradeKind.EXPENSE, assetId = "default-CARD",
                categoryId = "default-EXPENSE-0", amount = "900", title = "카드정산 결제", day = leap)
            val payment = TradeDraft(kind = TradeKind.TRANSFER, assetId = "default-BANK",
                destinationId = "default-CARD", amount = "900", feeAmount = "25", day = leap)
            repo.save(expense)
            repo.save(payment)
            val before = dao.observeTrades().first()
            val categoryRows = dao.observeCategories().first()
            assertEquals(925.toBigInteger(), StatisticsIndex(before, categoryRows).summary(anchor.range).total.expense)
            assertEquals(before, dao.observeTrades().first())
            repo.save(repo.load(expense.id).copy(amount = "1000"))
            val changed = dao.observeTrades().first()
            val index = StatisticsIndex(changed, categoryRows)
            assertEquals(1025.toBigInteger(), index.summary(anchor.range).total.expense)
            assertEquals(25.toBigInteger(), index.detail(anchor, TradeKind.EXPENSE, STATS_UNCLASSIFIED, STATS_ALL, false).amount)
            assertEquals("default-CARD", dao.trade(payment.id)?.destinationId)
            assertEquals(900L, dao.trade(payment.id)?.amount)
            repo.delete(expense.id, requireNotNull(dao.trade(expense.id)).revision)
            assertEquals(25.toBigInteger(), StatisticsIndex(dao.observeTrades().first(), categoryRows)
                .summary(anchor.range).total.expense)
        } finally { db.close() }
    }

    private fun trade(id: String, category: String? = group.id, amount: Long,
        day: LocalDate = leap, kind: TradeKind = TradeKind.EXPENSE) =
        Trade(id, kind, day.toEpochDay(), 10, amount, "asset", null, category, "", "", 1)
}
