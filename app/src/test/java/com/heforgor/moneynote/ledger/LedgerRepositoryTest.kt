package com.heforgor.moneynote.ledger

import android.content.Context
import androidx.room.Room
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class LedgerRepositoryTest {
    private val context: Context get() = RuntimeEnvironment.getApplication()
    private val name = "ledger-test.db"
    private lateinit var db: LedgerDatabase
    private lateinit var repository: LedgerRepository

    @Before fun open() {
        context.deleteDatabase(name)
        reopen()
        runBlocking { repository.seed() }
    }

    @After fun close() {
        db.close()
        context.deleteDatabase(name)
    }

    @Test fun inboxConsumptionIsAtomicAndFavoriteDoesNotDependOnOriginal() = runBlocking {
        val message = LedgerMessage("synthetic-message", "sms", "12341234", 0, "테스트 취소 5,000원")
        val toolbar = db.tools()
        assertTrue(toolbar.insertMessage(message) > 0)
        assertEquals(-1L, toolbar.insertMessage(message))
        val refund = expense(bank, 5000).copy(amount = "-5000", title = "가상 취소")
        assertTrue(runCatching { repository.saveMessage(message.id, refund.copy(assetId = null)) }.isFailure)
        assertEquals(listOf(message), toolbar.observeMessages().first())
        assertTrue(repository.dao.observeTrades().first().isEmpty())

        repository.saveMessage(message.id, refund)
        assertTrue(toolbar.observeMessages().first().isEmpty())
        assertTrue(runCatching { repository.saveMessage(message.id, refund.copy(id = ledgerId())) }.isFailure)
        assertEquals((-5000L).toBigInteger(), totals(repository.dao.observeTrades().first()).expense)
        assertEquals(5000L.toBigInteger(), balance(repository.dao.asset(bank)!!, repository.dao.observeTrades().first()))
        val stored = repository.load(refund.id)
        toolbar.insertFavorite(FavoriteTrade.from(stored, 0))
        repository.delete(stored.id, stored.revision!!)
        val favorite = toolbar.favorites().single().draft()
        assertEquals("-5000", favorite.amount)
        assertEquals("가상 취소", favorite.title)
        assertNotEquals(stored.id, favorite.id)
    }

    @Test fun creditCardPaymentChangesBalancesWithoutCountingExpenseAgain() = runBlocking {
        repository.save(expense(card, 500))
        val payment = TradeDraft(kind = TradeKind.TRANSFER, amount = "350",
            assetId = bank, destinationId = card)
        repository.save(payment)
        val entries = repository.dao.observeTrades().first()
        assertEquals(500L.toBigInteger(), totals(entries).expense)
        assertEquals(0L.toBigInteger(), totals(entries).income)
        assertEquals((-350L).toBigInteger(), balance(repository.dao.asset(bank)!!, entries))
        assertEquals((-150L).toBigInteger(), balance(repository.dao.asset(card)!!, entries))
        val saved = repository.load(payment.id)
        repository.save(saved.copy(amount = "200"))
        assertEquals((-300L).toBigInteger(), balance(repository.dao.asset(card)!!, repository.dao.observeTrades().first()))
        repository.delete(payment.id, repository.load(payment.id).revision!!)
        assertEquals((-500L).toBigInteger(), balance(repository.dao.asset(card)!!, repository.dao.observeTrades().first()))
        assertEquals(0L.toBigInteger(), balance(repository.dao.asset(bank)!!, repository.dao.observeTrades().first()))
    }

    @Test fun copyingCreatesAnUnsavedDraftWithIndependentPhotos() = runBlocking {
        val image = DraftPhoto(ledgerId(), byteArrayOf(1, 2, 3))
        val original = expense(bank, 22).copy(title = "점심", memo = "복사할 메모", photos = listOf(image))
        repository.save(original)

        val copy = repository.copyDraft(original.id)
        assertNotEquals(original.id, copy.id)
        assertNull(copy.revision)
        assertNull(repository.dao.trade(copy.id))
        assertEquals(original.day, copy.day)
        assertEquals(original.time, copy.time)
        val requested = java.time.LocalDateTime.of(2025, 2, 3, 13, 25, 40)
        val todayCopy = repository.copyDraft(original.id, requested)
        assertEquals(requested.toLocalDate(), todayCopy.day)
        assertEquals(requested.toLocalTime().withSecond(0), todayCopy.time)
        assertNull(repository.dao.trade(todayCopy.id))
        assertEquals(original.day, repository.load(original.id).day)
        assertEquals(original.title, copy.title)
        assertEquals(original.memo, copy.memo)
        assertNotEquals(image.id, copy.photos.single().id)
        assertArrayEquals(image.jpeg, copy.photos.single().jpeg)

        repository.save(copy)
        assertEquals(44L.toBigInteger(), totals(repository.dao.observeTrades().first()).expense)
        assertArrayEquals(image.jpeg, repository.dao.photo(image.id))
        assertArrayEquals(image.jpeg, repository.dao.photo(copy.photos.single().id))
    }

    @Test fun duplicateAndInvalidTransferDoNotCreateAnotherRecord() = runBlocking {
        val draft = expense(bank, 22)
        val attempts = List(2) { async { runCatching { repository.save(draft) } } }.awaitAll()
        assertEquals(1, attempts.count { it.isSuccess })
        val invalid = TradeDraft(kind = TradeKind.TRANSFER, assetId = bank, destinationId = bank, amount = "10")
        assertTrue(runCatching { repository.save(invalid) }.isFailure)
        assertEquals(listOf(draft.id), repository.dao.observeTrades().first().map { it.id })
    }

    @Test fun failedAttachmentInsertRollsBackTradeAndLinks() = runBlocking {
        val photo = DraftPhoto(ledgerId(), byteArrayOf(1, 2, 3))
        val original = expense(bank, 12).copy(photos = listOf(photo))
        repository.save(original)
        val failed = expense(bank, 19).copy(photos = listOf(photo))
        assertTrue(runCatching { repository.save(failed) }.isFailure)
        assertNull(repository.dao.trade(failed.id))
        assertArrayEquals(photo.jpeg, repository.dao.photo(photo.id))
        assertEquals(12L.toBigInteger(), totals(repository.dao.observeTrades().first()).expense)
    }

    @Test fun editsAndSoftDeletedReferencesSurviveReopenAndPhotoDeletionIsScoped() = runBlocking {
        val firstPhoto = DraftPhoto(ledgerId(), byteArrayOf(9))
        val secondPhoto = DraftPhoto(ledgerId(), byteArrayOf(8))
        val tag = Tag(ledgerId(), "출장")
        repository.dao.putTag(tag)
        val draft = expense(bank, 30).copy(tagIds = setOf(tag.id), photos = listOf(firstPhoto, secondPhoto))
        repository.save(draft)
        repository.dao.putTag(tag.copy(active = false))
        repository.putCategories(listOf(repository.dao.category(draft.categoryId!!)!!.copy(active = false)))
        repository.putAssets(listOf(repository.dao.asset(bank)!!.copy(active = false)))
        db.close()
        reopen()
        repository.seed()
        val saved = repository.load(draft.id)
        assertEquals(setOf(tag.id), saved.tagIds)
        assertEquals(false, repository.dao.asset(bank)?.active)
        assertEquals(2, saved.photos.size)
        repository.save(saved.copy(amount = "31", photos = saved.photos.filterNot { it.id == firstPhoto.id }))
        assertNull(repository.dao.photo(firstPhoto.id))
        assertArrayEquals(secondPhoto.jpeg, repository.dao.photo(secondPhoto.id))
        assertEquals("31", repository.load(draft.id).amount)
        assertTrue(runCatching { repository.save(saved) }.isFailure)
    }

    @Test fun incompleteBatchWritesNothingAndIdentifiesTheDraft() = runBlocking {
        val valid = expense(bank, 1500)
        val missingAsset = expense(bank, 2000).copy(assetId = null)
        val failed = runCatching { repository.saveBatch(listOf(valid, missingAsset)) }.exceptionOrNull()
        assertTrue(failed is TradeInputException)
        assertEquals(missingAsset.id, (failed as TradeInputException).draftId)
        assertEquals(RequiredTradeField.ASSET, failed.field)
        assertEquals("자산을 선택해 주세요.", failed.message)
        assertTrue(repository.dao.observeTrades().first().isEmpty())
        val missingCategory = expense(bank, 3000).copy(categoryId = null)
        val categoryFailure = runCatching { repository.saveBatch(listOf(valid, missingCategory)) }.exceptionOrNull()
        assertEquals(RequiredTradeField.CATEGORY, (categoryFailure as TradeInputException).field)
        assertTrue(repository.dao.observeTrades().first().isEmpty())
    }

    @Test fun lateBatchFailureRollsBackEarlierWritesAndCanBeRetried() = runBlocking {
        val duplicatePhoto = DraftPhoto(ledgerId(), byteArrayOf(8))
        val first = expense(bank, 1500).copy(photos = listOf(duplicatePhoto))
        val second = expense(bank, 2000).copy(photos = listOf(duplicatePhoto))
        assertTrue(runCatching { repository.saveBatch(listOf(first, second)) }.isFailure)
        assertTrue(repository.dao.observeTrades().first().isEmpty())
        assertNull(repository.dao.photo(duplicatePhoto.id))

        repository.saveBatch(listOf(first, second.copy(photos = emptyList())))
        val stored = repository.dao.observeTrades().first()
        assertEquals(setOf(first.id, second.id), stored.map { it.id }.toSet())
        assertEquals(3500L.toBigInteger(), totals(stored).expense)
        assertEquals((-3500L).toBigInteger(), balance(repository.dao.asset(bank)!!, stored))
    }

    @Test fun batchCannotDuplicateAnIndividuallySavedOrSimultaneouslySavedDraft() = runBlocking {
        val first = expense(bank, 35)
        val second = expense(bank, 45)
        repository.save(first)
        assertTrue(runCatching { repository.saveBatch(listOf(second, first)) }.isFailure)
        assertNull(repository.dao.trade(second.id))
        val attempts = List(2) { async { runCatching { repository.saveBatch(listOf(second)) } } }.awaitAll()
        assertEquals(1, attempts.count { it.isSuccess })
        assertEquals(2, repository.dao.observeTrades().first().size)
    }

    private fun reopen() {
        db = Room.databaseBuilder(context, LedgerDatabase::class.java, name).build()
        repository = LedgerRepository(db)
    }

    private fun expense(assetId: String, amount: Long) =
        TradeDraft(assetId = assetId, amount = amount.toString(), categoryId = "default-EXPENSE-0")

    private val bank = "default-BANK"
    private val card = "default-CARD"
}
