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
import java.time.LocalTime

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class LedgerTransferTest {
    @Test fun transferUpdatesBothBalancesAndOnlyTheFeeChangesNetWorth() = runBlocking {
        val context = RuntimeEnvironment.getApplication()
        val db = Room.inMemoryDatabaseBuilder(context, LedgerDatabase::class.java).build()
        try {
            val dao = db.ledger()
            val repo = LedgerRepository(db)
            val bank = Asset("bank", AssetKind.BANK, "가상 은행", 100_000, 0)
            val savings = Asset("saving", AssetKind.SAVINGS, "잔액 자산", 1000, 0)
            val investment = Asset("invest", AssetKind.INVESTMENT, "테스트 자산", 2000, 0)
            val assets = listOf(bank, savings, investment)
            repo.putAssets(assets)
            val transfer = TradeDraft(kind = TradeKind.TRANSFER, assetId = bank.id, destinationId = savings.id,
                amount = "3000", day = LocalDate.of(2026, 1, 1), time = LocalTime.of(9, 10))
            repo.save(transfer)
            var records = dao.observeTrades().first()
            assertBalances(assets, records, 97_000, 4000, 2000)
            assertEquals(103_000.toBigInteger(), assets.sumOf { balance(it, records) })
            assertEquals(emptyLedgerTotals, totals(records))

            val edit = repo.load(transfer.id).copy(amount = "4500", feeAmount = "150", destinationId = investment.id)
            repo.save(edit)
            records = dao.observeTrades().first()
            assertBalances(assets, records, 95_350, 1000, 6500)
            assertEquals(102_850.toBigInteger(), assets.sumOf { balance(it, records) })
            val fee = requireNotNull(dao.transferFee(transfer.id))
            assertEquals(TradeKind.EXPENSE, fee.kind)
            assertEquals(150L, fee.amount)
            assertEquals(transfer.id, fee.transferId)
            assertEquals(150.toBigInteger(), totals(records).expense)
            val totals = assetSettlement(records, emptyList(), assets)
            assertEquals(150.toBigInteger(), totals.cashAndBankExpense)
            assertEquals(4500.toBigInteger(), totals.cashAndBankTransfers)
            assertEquals(transfer.id, repo.load(fee.id).id)
            val current = repo.load(transfer.id)
            assertTrue(runCatching { repo.save(current.copy(destinationId = bank.id)) }.isFailure)
            assertTrue(runCatching { repo.save(current.copy(amount = "0")) }.isFailure)
            assertTrue(runCatching { repo.save(current.copy(feeAmount = "0")) }.isFailure)
            assertTrue(runCatching { repo.save(edit) }.isFailure)
            assertTrue(runCatching { repo.delete(fee.id, fee.revision) }.isFailure)
            assertEquals(records, dao.observeTrades().first())
            val unmodifiableFee = fee.copy(revision = Long.MAX_VALUE)
            dao.updateTrade(unmodifiableFee)
            assertTrue(runCatching { repo.save(current.copy(amount = "7000", feeAmount = "200")) }.isFailure)
            assertEquals(records.single { it.id == transfer.id }, dao.trade(transfer.id))
            assertEquals(unmodifiableFee, dao.transferFee(transfer.id))
            dao.updateTrade(fee)
            repo.save(current.copy(feeAmount = "200", assetId = savings.id, day = current.day.plusDays(1)))
            val changedFee = requireNotNull(dao.transferFee(transfer.id))
            assertEquals(fee.id, changedFee.id)
            assertEquals(savings.id, changedFee.assetId)
            assertEquals(current.day.plusDays(1).toEpochDay(), changedFee.day)
            assertEquals(200L, changedFee.amount)
            val updated = requireNotNull(dao.trade(transfer.id))
            repo.delete(transfer.id, updated.revision)
            assertTrue(dao.observeTrades().first().isEmpty())
            assertNull(dao.trade(fee.id))
            assertBalances(assets, dao.observeTrades().first(), 100_000, 1000, 2000)
        } finally { db.close() }
    }

    @Test fun newBackupRestoresLinkedFeeAndRemovingFeeDoesNotRemoveTransfer() = runBlocking {
        val context = RuntimeEnvironment.getApplication()
        val db = Room.inMemoryDatabaseBuilder(context, LedgerDatabase::class.java).build()
        val file = File.createTempFile("transfer-backup", ".sqlite", context.cacheDir)
        try {
            val dao = db.ledger()
            val repo = LedgerRepository(db)
            repo.seed()
            repo.save(TradeDraft(kind = TradeKind.EXPENSE, assetId = "default-CARD", amount = "900",
                categoryId = "default-EXPENSE-0"))
            val payment = TradeDraft(kind = TradeKind.TRANSFER, assetId = "default-BANK", destinationId = "default-CARD",
                amount = "900", feeAmount = "25")
            repo.save(payment)
            val original = dao.observeTrades().first()
            val store = LedgerBackupStore(context, db)
            store.createSnapshot(file)
            val plan = store.inspectFile(file)
            assertEquals(6, plan.databaseVersion)
            repo.save(repo.load(payment.id).copy(feeAmount = ""))
            assertNull(dao.transferFee(payment.id))
            assertNotNull(dao.trade(payment.id))
            store.restore(plan)
            assertEquals(original, dao.observeTrades().first())
            val assets = dao.observeAssets().first()
            val restored = assetSettlement(original, emptyList(), assets)
            assertEquals(925.toBigInteger(), restored.expense)
            assertEquals(900.toBigInteger(), restored.cardExpense)
            assertEquals(900.toBigInteger(), restored.cashAndBankTransfers)
            assertEquals(0.toBigInteger(), balance(requireNotNull(dao.asset("default-CARD")), original))
            assertEquals(1, dao.observeTrades().first().count { it.transferId == payment.id })
        } finally {
            db.close()
            deleteBackupFile(file)
        }
    }

    private fun assertBalances(assets: List<Asset>, records: List<Trade>, vararg expected: Long) {
        assertEquals(expected.map { it.toBigInteger() }, assets.map { balance(it, records) })
    }
}
