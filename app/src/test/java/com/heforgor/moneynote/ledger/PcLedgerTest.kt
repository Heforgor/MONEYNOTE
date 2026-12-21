package com.heforgor.moneynote.ledger

import androidx.room.Room
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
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
        assertTrue(readPcDns(pcDnsPacket(null))!!.matchingQuery)
        val response = readPcDns(pcDnsPacket(address))!!
        assertFalse(response.matchingQuery)
        assertEquals(listOf(address), response.addresses)
        assertNull(readPcDns(byteArrayOf(1, 2)))
        assertNull(pcOrigin("elsewhere.local:8080", "192.168.1.3", true))
        assertNull(pcOrigin("moneynote.local:8080", "192.168.1.3", false))
        assertEquals("http://moneynote.local:8080", pcOrigin("moneynote.local:8080", "192.168.1.3", true))
        assertEquals("http://192.168.1.3:8080", pcOrigin("192.168.1.3:8080", "192.168.1.3", false))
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
