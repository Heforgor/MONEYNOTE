package com.heforgor.moneynote.ledger

import androidx.room.Room
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.io.File
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.YearMonth

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class AssetLedgerTest {
    private val bank = Asset("bank", AssetKind.BANK, "같은 이름", 5000, 0)
    private val other = Asset("other", AssetKind.BANK, "같은 이름", 1000, 1)
    private val card = Asset("card", AssetKind.CARD, "카드", 0, 2)
    private val feb = YearMonth.of(2024, 2)
    private val mar = feb.plusMonths(1)
    private val today = mar.atDay(10)

    @Test fun assetPeriodsUseIdsAndTransfersOnlyCountOnTheIndividualSides() {
        val transfer = trade("transfer", TradeKind.TRANSFER, 700, bank.id, feb.atDay(28), other.id)
        val cardSpend = trade("purchase", TradeKind.EXPENSE, 400, card.id, mar.atDay(2))
        val payment = trade("payment", TradeKind.TRANSFER, 300, bank.id, mar.atDay(5), card.id)
        val adjustment = AssetAdjustment("adjustment", other.id, feb.atDay(29).toEpochDay(), 10, -150)
        val snapshot = LedgerSnapshot(listOf(transfer, cardSpend, payment), assets = listOf(bank, other, card),
            assetSettings = AssetSettings(adjustments = listOf(adjustment)))
        assertEquals(4000.toBigInteger(), assetBalance(bank, snapshot, today))
        assertEquals(1550.toBigInteger(), assetBalance(other, snapshot, today))
        assertEquals(AssetTotals(5550.toBigInteger(), 100.toBigInteger()), assetTotals(snapshot, today))
        val periods = listOf("2월" to monthRange(feb), "3월" to monthRange(mar), "2024" to yearRange(2024))
        val account = assetPoints(periods, snapshot, other, today)
        assertEquals(700.toBigInteger(), account.first().flow.income)
        assertEquals(1550.toBigInteger(), account.last().balance)
        val all = assetPoints(periods, snapshot, null, today)
        assertEquals(5850.toBigInteger(), all.first().balance)
        assertEquals(400.toBigInteger(), all[1].flow.expense)
        assertEquals(0.toBigInteger(), all[1].flow.income)
        assertEquals(2, assetEntries(other, snapshot).size)
    }

    @Test fun cardWindowsClampDatesAndPaymentsReduceOldestUnpaidAmounts() {
        val windows = cardWindows(mar.atDay(1), 1, 1)
        assertEquals(feb.atDay(1), windows.billed.first)
        assertEquals(feb.atDay(29), windows.billed.last)
        assertEquals(mar.atDay(1), windows.billed.due)
        assertEquals(mar.atEndOfMonth(), windows.open.last)
        assertEquals(mar.plusMonths(1).atDay(1), windows.open.due)
        assertEquals(feb.atDay(29), cardWindows(feb.atDay(29), 31, 31).billed.closes)
        assertEquals(LocalDate.of(2025, 1, 5), cardWindows(LocalDate.of(2024, 12, 31), 30, 5).billed.due)
        val old = trade("old", TradeKind.EXPENSE, 300, card.id, feb.minusMonths(1).atDay(12))
        val billed = trade("billed", TradeKind.EXPENSE, 800, card.id, feb.atDay(14))
        val payment = trade("payment", TradeKind.TRANSFER, 450, bank.id, mar.atDay(3), card.id)
        val open = trade("open", TradeKind.EXPENSE, 250, card.id, mar.atDay(5))
        val snapshot = LedgerSnapshot(listOf(open, payment, billed, old), assets = listOf(bank, card),
            assetSettings = AssetSettings(profiles = mapOf(card.id to AssetProfile(card.id, closingDay = 1, paymentDay = 1))))
        val debt = cardDebt(card, snapshot, today)
        assertEquals(650.toBigInteger(), debt.scheduled)
        assertEquals(250.toBigInteger(), debt.unbilled)
        assertEquals(900.toBigInteger(), -assetBalance(card, snapshot, today))
        assertEquals(1100.toBigInteger(), cardDebt(card, snapshot, mar.atDay(2)).scheduled)
        val noSettings = snapshot.copy(assetSettings = AssetSettings())
        assertEquals(debt, cardDebt(card, noSettings, today))
        val closingOnly = AssetProfile(card.id, closingDay = 15)
        val paymentOnly = AssetProfile(card.id, paymentDay = 21)
        for ((profile, expected) in listOf(closingOnly to cardWindows(today, 15, 1), paymentOnly to cardWindows(today, 1, 21))) {
            val configured = noSettings.copy(assetSettings = AssetSettings(profiles = mapOf(card.id to profile)))
            assertEquals(expected, cardDebt(card, configured, today).windows)
        }
        val empty = cardDebt(card, noSettings.copy(trades = emptyList()), today)
        assertEquals(0.toBigInteger(), empty.scheduled)
        assertEquals(0.toBigInteger(), empty.unbilled)
        val unknownCredit = trade("unlinked-credit", TradeKind.INCOME, 100, card.id, today)
        val uncertain = cardDebt(card, noSettings.copy(trades = noSettings.trades + unknownCredit), today)
        assertNull(uncertain.scheduled)
        assertNull(uncertain.unbilled)
        assertEquals(800.toBigInteger(), uncertain.undated)
    }

    @Test fun performanceUsesCalendarMonthsAndExcludesTransfersFeesAndUserChoices() {
        val february = trade("feb", TradeKind.EXPENSE, 300, card.id, feb.atDay(10))
        val before = trade("old", TradeKind.EXPENSE, 600, card.id, feb.minusMonths(2).atDay(10))
        val march = trade("mar", TradeKind.EXPENSE, 1200, card.id, today)
        val future = trade("future", TradeKind.EXPENSE, 50, card.id, today.plusDays(1))
        val payment = trade("pay", TradeKind.TRANSFER, 1500, bank.id, today, card.id)
        val fee = trade("fee", TradeKind.EXPENSE, 25, card.id, today).copy(transferId = payment.id)
        val data = LedgerSnapshot(listOf(before, february, march, future, payment, fee), assets = listOf(bank, card))
        assertEquals(1200.toBigInteger(), cardPerformance(card, data, mar, today).amount)
        val profile = AssetProfile(card.id, mode = CardPerformanceMode.AVERAGE, goal = 200)
        val configured = data.copy(assetSettings = AssetSettings(profiles = mapOf(card.id to profile)))
        assertEquals(500.toBigInteger(), cardPerformance(card, configured, mar, today).amount)
        val excluded = configured.copy(assetSettings = configured.assetSettings.copy(exclusions = setOf(march.id)))
        val performance = cardPerformance(card, excluded, mar, today)
        assertEquals(100.toBigInteger(), performance.amount)
        assertEquals(100.toBigInteger(), performance.remaining)
        assertEquals(totals(configured.trades), totals(excluded.trades))
    }

    @Test fun adjustmentVisibilityDeletionAndBackupPreserveAssetData() = runBlocking {
        val context = RuntimeEnvironment.getApplication()
        val file = File.createTempFile("asset-ledger", ".sqlite", context.cacheDir)
        val db = Room.inMemoryDatabaseBuilder(context, LedgerDatabase::class.java).build()
        try {
            val ledger = db.ledger()
            val store = AssetStore(db)
            val backup = LedgerBackupStore(context, db)
            val dao = db.assetData()
            val group = AssetGroup("group", "가상 그룹", AssetKind.BANK, 0)
            val date = LocalDateTime.of(2024, 3, 1, 9, 30)
            ledger.putAssets(listOf(bank, card))
            val spend = trade("expense", TradeKind.EXPENSE, 800, bank.id, date.toLocalDate())
            val purchase = trade("purchase", TradeKind.EXPENSE, 600, card.id, date.toLocalDate())
            ledger.insertTrade(spend)
            ledger.insertTrade(purchase)
            store.saveGroups(listOf(group))
            val original = AssetProfile(bank.id, memo = "가상 메모")
            store.saveInfo(bank, original, group, 4650, date)
            store.saveInfo(bank, original, group, 4650, date)
            val cardGroup = defaultAssetGroups.first { it.kind == AssetKind.CARD }
            store.saveInfo(card, AssetProfile(card.id, paymentAssetId = bank.id, closingDay = 31, paymentDay = 5,
                phone = "000", smsKeyword = "가상 연결어", app = "가상 앱"), cardGroup, null, date)
            assertTrue(runCatching {
                store.saveInfo(card, requireNotNull(dao.profile(card.id)).copy(paymentAssetId = card.id), cardGroup, null, date)
            }.isFailure)
            store.performance(card.id, CardPerformanceMode.AVERAGE, 2400)
            store.exclude(purchase.id, true)
            assertTrue(purchase.id in dao.exclusions().first())
            store.exclude(purchase.id, false)
            assertFalse(purchase.id in dao.exclusions().first())
            store.exclude(purchase.id, true)
            store.visibility(bank.id, false)
            suspend fun snapshot() = LedgerSnapshot(ledger.observeTrades().first(), assets = ledger.assetList(),
                assetSettings = dao.observeSettings().first())
            assertEquals(AssetTotals(4650.toBigInteger(), 600.toBigInteger()), assetTotals(snapshot(), today))
            assertFalse(snapshot().assetSettings.visible(requireNotNull(ledger.asset(bank.id))))
            store.deleteOrRestore(card.id, true)
            assertEquals(600.toBigInteger(), assetTotals(snapshot(), today).debt)
            assertEquals(purchase, ledger.trade(purchase.id))
            store.deleteOrRestore(card.id, false)
            assertEquals(1, dao.adjustmentsFor(bank.id).size)
            assertEquals(450L, dao.adjustmentsFor(bank.id).single().delta)
            assertEquals(1400.toBigInteger(), totals(snapshot().trades).expense)
            val bankHidden = requireNotNull(ledger.asset(bank.id))
            store.saveInfo(bankHidden, requireNotNull(dao.profile(bank.id)).copy(includeInTotal = false), group, null, date)
            val expected = snapshot()
            store.deleteOrRestore(bank.id, true)
            assertEquals(spend, ledger.trade(spend.id))
            assertEquals(4650.toBigInteger(), assetBalance(bankHidden, snapshot(), today))
            assertEquals(0.toBigInteger(), assetTotals(snapshot(), today).assets)
            store.deleteOrRestore(bank.id, false)
            assertEquals(expected.assetSettings, snapshot().assetSettings)
            store.saveGroups(listOf(group.copy(deleted = true)))
            assertEquals("asset-group-BANK", snapshot().assetSettings.groupFor(bankHidden))
            store.saveGroups(listOf(group))
            assertEquals(group.id, snapshot().assetSettings.groupFor(bankHidden))
            backup.createSnapshot(file)
            val plan = backup.inspectFile(file)
            store.exclude(purchase.id, false)
            store.visibility(bank.id, true)
            store.performance(card.id, CardPerformanceMode.PREVIOUS, null)
            backup.restore(plan)
            assertEquals(expected.assetSettings, snapshot().assetSettings)
            assertEquals(expected.assets.toSet(), snapshot().assets.toSet())
            assertEquals(4650.toBigInteger(), assetBalance(bankHidden, snapshot(), today))
        } finally {
            db.close()
            deleteBackupFile(file)
        }
    }

    private fun trade(id: String, kind: TradeKind, amount: Long, source: String, day: LocalDate, destination: String? = null) =
        Trade(id, kind, day.toEpochDay(), 8, amount, source, destination, null, "", "", 1)
}
