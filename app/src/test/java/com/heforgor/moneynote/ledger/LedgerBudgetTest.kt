package com.heforgor.moneynote.ledger

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import org.xmlpull.v1.XmlPullParser
import androidx.room.Room
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.time.LocalDate

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class LedgerBudgetTest {
    private val context: Context get() = RuntimeEnvironment.getApplication()
    private val name = "budget-export-test.db"
    private fun open() = Room.databaseBuilder(context, LedgerDatabase::class.java, name).build()
    @After fun cleanup() { context.deleteDatabase(name) }

    @Test fun repeatedBudgetScopesAreUniqueAndUpdateDeleteAndReopenWork() = runBlocking {
        val db = open()
        val category = "default-EXPENSE-0"
        try {
            val repo = LedgerRepository(db)
            repo.seed()
            val overall = Budget("overall", null, 9000)
            val food = Budget("food", category, 5000)
            repo.saveBudget(overall)
            repo.saveBudget(food)
            assertTrue(runCatching { repo.saveBudget(overall.copy(id = "duplicate")) }.isFailure)
            assertTrue(runCatching { repo.saveBudget(food.copy(id = "duplicate")) }.isFailure)
            assertTrue(runCatching { repo.saveBudget(overall.copy(amount = 0)) }.isFailure)
            assertTrue(runCatching { repo.saveBudget(food.copy(categoryId = "default-INCOME-0")) }.isFailure)
            repo.saveBudget(food.copy(amount = 5500))
            assertEquals(9000L, db.ledger().budget("overall")?.amount)
        } finally { db.close() }
        val reopened = open()
        try {
            assertEquals(5500L, reopened.ledger().budgetFor(category)?.amount)
            LedgerRepository(reopened).deleteBudget("food")
            assertEquals(listOf("overall"), reopened.ledger().observeBudgets().first().map { it.id })
        } finally { reopened.close() }
    }

    @Test fun databaseExportIncludesArchivedLabelsAndOneTransferAndSharesReadOnly() = runBlocking {
        val db = open()
        try {
            val repo = LedgerRepository(db)
            repo.seed()
            val day = LocalDate.of(2026, 12, 15)
            val parent = db.ledger().category("default-EXPENSE-0")!!.copy(subcategories = true)
            val child = Category("child", TradeKind.EXPENSE, "커피", "☕", 0, parentId = parent.id)
            repo.putCategories(listOf(parent, child))
            db.ledger().putTag(Tag("t", "출장"))
            repo.save(TradeDraft(day = day, amount = "4000", assetId = "default-CARD",
                categoryId = child.id, title = "커피", memo = "출장 중", tagIds = setOf("t")))
            repo.save(TradeDraft(day = day, amount = "4000", kind = TradeKind.TRANSFER,
                assetId = "default-BANK", destinationId = "default-CARD"))
            repo.save(TradeDraft(day = day.minusDays(1), amount = "1", kind = TradeKind.INCOME,
                assetId = "default-BANK", categoryId = "default-INCOME-0"))
            db.ledger().putTag(Tag("t", "출장", active = false))
            val rows = db.ledger().exportRows(day.toEpochDay(), day.toEpochDay())
            assertEquals(2, rows.size)
            val expense = rows.single { it.kind == TradeKind.EXPENSE }
            assertEquals("식비", expense.category)
            assertEquals("커피", expense.subcategory)
            assertEquals("출장", expense.tags)
            assertEquals("출장 중", expense.memo)
            val transfer = rows.single { it.kind == TradeKind.TRANSFER }
            assertEquals("", transfer.asset)
            assertEquals("은행", transfer.outgoing)
            assertEquals("카드", transfer.incoming)
            val attachment = writeLedgerAttachment(context.cacheDir, rows)
            try {
                val authority = "${context.packageName}.ledger.photos"
                val provider = context.packageManager.resolveContentProvider(authority, PackageManager.GET_META_DATA)!!
                assertFalse(provider.exported)
                assertTrue(provider.grantUriPermissions)
                provider.loadXmlMetaData(context.packageManager, "android.support.FILE_PROVIDER_PATHS")!!.use { paths ->
                    var scoped = false
                    while (paths.next() != XmlPullParser.END_DOCUMENT) {
                        if (paths.eventType == XmlPullParser.START_TAG && paths.name == "cache-path" &&
                            paths.getAttributeValue(null, "name") == "ledger_exports") {
                            scoped = paths.getAttributeValue(null, "path") == "ledger-exports/"
                        }
                    }
                    assertTrue(scoped)
                }
                // AndroidX FileProvider's filesystem check assumes '/', unlike the Windows test JVM.
                val uri = Uri.parse("content://$authority/ledger_exports/${attachment.name}")
                val intent = gmailAttachmentIntent(uri)
                assertEquals(Intent.ACTION_SEND, intent.action)
                assertEquals("com.google.android.gm", intent.`package`)
                assertEquals(Intent.FLAG_GRANT_READ_URI_PERMISSION, intent.flags)
                assertEquals(uri, intent.clipData!!.getItemAt(0).uri)
                assertEquals(uri, intent.getParcelableExtra(Intent.EXTRA_STREAM, Uri::class.java))
                assertTrue(attachment.parentFile!!.name == "ledger-exports")
            } finally { attachment.delete() }
        } finally { db.close() }
    }
}
