package com.heforgor.moneynote.ledger

import androidx.room.Room
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class PcLedgerTest {
    @Test fun pairingIsSingleUseAndExpiresWithPeerBinding() {
        var now = 0L
        val first = PcPairing { now }
        assertFalse(first.trusted(null, "peer"))
        val token = requireNotNull(first.pair(first.pin, "peer"))
        assertNull(first.pair(first.pin, "peer"))
        assertFalse(first.trusted(token, "other"))
        assertTrue(first.trusted(token, "peer"))
        now = 3_600_000
        assertFalse(first.trusted(token, "peer"))
        val locked = PcPairing { now }
        assertTrue(locked.pin.matches(Regex("[0-9]{4}")))
        assertNull(locked.pair("invalid", "peer"))
        assertTrue(locked.throttled())
        assertNull(locked.pair(locked.pin, "peer"))
        now += 2_000
        repeat(4) {
            assertNull(locked.pair("invalid", "peer"))
            now += 2_000
        }
        assertNull(locked.pair(locked.pin, "peer"))
        val expired = PcPairing { now }
        now += 300_000
        assertNull(expired.pair(expired.pin, "peer"))
    }

    @Test fun mdnsUsesOnlyTheExpectedLocalHost() {
        val address = java.net.InetAddress.getByAddress(byteArrayOf(192.toByte(), 168.toByte(), 1, 3)) as java.net.Inet4Address
        val probe = requireNotNull(readPcDns(pcDnsProbe(address)))
        assertTrue(probe.matchingQuery)
        assertTrue(probe.unicast)
        assertEquals(listOf(address), probe.proposedAddresses)
        assertTrue(requireNotNull(readPcDns(pcDnsPacket(address, goodbye = true))).addresses.isEmpty())
        val response = readPcDns(pcDnsPacket(address))!!
        assertFalse(response.matchingQuery)
        assertEquals(listOf(address), response.addresses)
        assertNull(readPcDns(byteArrayOf(1, 2)))
        assertNull(pcOrigin("elsewhere.local:8080", "192.168.1.3", true))
        assertNull(pcOrigin("moneynote.local:8080", "192.168.1.3", false))
        assertEquals("http://moneynote.local:8080", pcOrigin("moneynote.local:8080", "192.168.1.3", true))
        assertEquals("http://192.168.1.3:8080", pcOrigin("192.168.1.3:8080", "192.168.1.3", false))
    }

    @Test fun legacyMdnsReplyKeepsTransactionIdAndEntireQuestionSection() {
        val address = java.net.InetAddress.getByAddress(byteArrayOf(192.toByte(), 168.toByte(), 1, 3)) as java.net.Inet4Address
        val probe = pcDnsProbe(address)
        // A and AAAA for the same host, with the second name compressed.
        val queryBytes = probe.copyOfRange(0, 33).apply {
            this[0] = 0x12
            this[1] = 0x34
            this[5] = 2
            this[9] = 0
            this[30] = 1
            this[31] = 0
        } + byteArrayOf(0xc0.toByte(), 12, 0, 28, 0, 1)
        val query = requireNotNull(readPcDns(queryBytes))
        assertTrue(query.matchingQuery)
        assertEquals(listOf(1, 28), query.questions.map { it.type })
        val replyBytes = pcDnsPacket(address, legacyQuery = query)
        val reply = requireNotNull(readPcDns(replyBytes))
        assertEquals(0x1234, reply.id)
        assertEquals(query.questions, reply.questions)
        assertEquals(listOf(address), reply.addresses)
        // Legacy responses have no cache-flush bit and carry a 10-second TTL.
        assertEquals(1, replyBytes[replyBytes.size - 11].toInt())
        assertEquals(10, replyBytes[replyBytes.size - 7].toInt())
    }

    @Test fun batchRollsBackInvalidRowsAndRecognizesAnIdenticalRetry() = runBlocking {
        val context = RuntimeEnvironment.getApplication()
        val db = Room.inMemoryDatabaseBuilder(context, LedgerDatabase::class.java).build()
        try {
            LedgerRepository(db).seed()
            val api = PcLedgerApi(context, db)
            val dao = db.ledger()
            val category = dao.observeCategories().first().first { it.kind == TradeKind.EXPENSE }
            fun row(amount: String) = JSONObject().put("id", ledgerId()).put("kind", "EXPENSE")
                .put("amount", amount).put("day", "2026-12-12").put("time", "13:00")
                .put("assetId", "default-CASH").put("categoryId", category.id).put("title", "가상 식비")
            val first = row("1200")
            val second = row("-200").put("assetId", "missing")
            val rows = JSONObject().put("rows", JSONArray().put(first).put(second))
            suspend fun send(route: String, input: JSONObject) = api.handle("POST", "/api/$route", input.toString())

            val invalid = runCatching { send("batch", rows) }.exceptionOrNull() as PcProblem
            assertEquals(400, invalid.status)
            assertTrue(invalid.message.orEmpty().startsWith("2행"))
            assertTrue(dao.observeTrades().first().isEmpty())

            second.put("assetId", "default-CASH")
            val transfer = row("500").put("kind", "TRANSFER").put("destinationId", "default-BANK")
            rows.getJSONArray("rows").put(transfer)
            assertEquals(3, send("batch", rows).getInt("count"))
            assertTrue(send("batch", rows).getBoolean("alreadySaved"))
            assertEquals(3, dao.observeTrades().first().size)

            val daily = send("state", JSONObject().put("view", "daily").put("month", "2026-12"))
            assertEquals("1000", daily.getJSONArray("days").getJSONObject(0).getString("expense"))
            val stats = send("state", JSONObject().put("view", "stats").put("month", "2026-12")
                .put("statsKind", "EXPENSE").put("statsGroup", statisticsCategoryKey(category.id)))
            assertEquals(2, stats.getInt("count"))
            assertEquals("1000", stats.getJSONObject("summary").getString("expense"))
            assertEquals("100.0", stats.getJSONObject("groupsByKind").getJSONObject("EXPENSE")
                .getJSONArray("items").getJSONObject(0).getString("percent"))
            assertEquals("가상 식비", send("suggestions", JSONObject().put("query", "가상")).getJSONArray("titles").getString(0))

            first.put("amount", "1300")
            val collision = runCatching { send("batch", rows) }.exceptionOrNull() as PcProblem
            assertEquals(409, collision.status)
            assertEquals(1200L, dao.trade(first.getString("id"))!!.amount)

            val filtered = send("state", JSONObject().put("view", "search").put("month", "2027-01")
                .put("start", "2026-12-12").put("end", "2026-12-12").put("low", "1000").put("query", "식비"))
            assertEquals(1, filtered.getInt("count"))
            assertEquals("1200", filtered.getJSONObject("summary").getString("expense"))

            val different = dao.observeCategories().first().first { it.kind == TradeKind.EXPENSE && it.id != category.id }
            val refund = row("-100").put("categoryId", different.id)
            send("batch", JSONObject().put("rows", JSONArray().put(refund)))
            val updated = send("state", JSONObject().put("view", "stats").put("month", "2026-12"))
            assertEquals("900", updated.getJSONObject("summary").getString("expense"))
            val expense = updated.getJSONObject("groupsByKind").getJSONObject("EXPENSE")
            assertFalse(expense.getBoolean("pie"))
            assertTrue(expense.getJSONArray("items").getJSONObject(0).isNull("percent"))
        } finally { db.close() }
    }

    @Test fun pcCreatesReadsAndRejectsStaleMobileTradeEdits() = runBlocking {
        val context = RuntimeEnvironment.getApplication()
        val db = Room.inMemoryDatabaseBuilder(context, LedgerDatabase::class.java).build()
        try {
            val repo = LedgerRepository(db)
            repo.seed()
            val api = PcLedgerApi(context, db)
            val id = ledgerId()
            val category = db.ledger().observeCategories().first()
                .first { it.kind == TradeKind.EXPENSE }
            suspend fun send(route: String, body: JSONObject) = api.handle("POST", "/api/$route", body.toString())
            val entry = JSONObject().put("id", id).put("action", "trade").put("kind", "EXPENSE").put("amount", "1200")
                .put("day", "2026-12-12").put("time", "13:00").put("assetId", "default-CASH").put("categoryId", category.id)
                .put("title", "가상 거래")
            send("write", entry)
            val duplicate = runCatching { send("write", entry) }.exceptionOrNull()
            assertEquals(409, (duplicate as PcProblem).status)

            val state = send("state", JSONObject().put("view", "daily").put("month", "2026-12"))
            assertEquals("1200", state.getJSONObject("summary").getString("expense"))
            val detail = send("draft", JSONObject().put("id", id))
            repo.save(repo.load(id).copy(amount = "1500"))
            val stale = runCatching { send("write", detail.put("action", "trade").put("amount", "2000")) }.exceptionOrNull()
            assertEquals(409, (stale as PcProblem).status)
            assertEquals("1500", repo.load(id).amount)
        } finally { db.close() }
    }
}
