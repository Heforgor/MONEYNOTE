package com.heforgor.moneynote.ledger

import org.junit.Assert.*
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneId

class LedgerToolbarTest {
    private val day = LocalDate.of(2026, 1, 3)
    private val received = day.atTime(15, 0).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()

    @Test fun identifiesKbUnitlessWithdrawalWithoutUsingAccountOrBalance() {
        val body = "[Web발신]\n[KB]12/19 19:29\n123456**789\n우아한형제들\n출금\n33,900\n잔액-4,885,645"
        val date = LocalDate.of(2026, 12, 19).atTime(19, 29)
        val result = requireNotNull(analyzeMessage(body, date.atZone(ZoneId.systemDefault()).toInstant().toEpochMilli(), DEFAULT_REMOVALS))
        assertEquals("KB국민은행", result.institution)
        assertEquals(date, result.occurredAt)
        assertEquals("우아한형제들", result.title)
        assertEquals(33900L, result.amount)
        assertEquals(TradeKind.EXPENSE, result.kind)
    }

    @Test fun parsesFinanceEventsAndKeepsRecognizedMessagesWithMissingDetails() {
        fun parse(body: String, pkg: String? = null) = analyzeMessage(body, received, DEFAULT_REMOVALS, pkg)
        val cases = listOf(
            Triple("[우리] 01/03 13:10\n입금액 12,000", TradeKind.INCOME, 12000L),
            Triple("토스뱅크 01/03 13:10\n송금금액 2,500", TradeKind.TRANSFER, 2500L),
            Triple("네이버페이 결제금액 8,000원\n01/03 13:10", TradeKind.EXPENSE, 8000L),
            Triple("카카오페이 환불금액 7,000\n01/03 13:10", TradeKind.EXPENSE, -7000L),
            Triple("삼성 월렛 부분 취소\n취소금액 500\n01/03 13:10", TradeKind.EXPENSE, -500L),
            Triple("[IBK] 01/03 13:10\n출금액 3,000", TradeKind.EXPENSE, 3000L),
        )
        for ((body, kind, amount) in cases) {
            val parsed = requireNotNull(parse(body))
            assertEquals(body, kind, parsed.kind)
            assertEquals(body, amount, parsed.amount)
        }
        assertEquals("PAYCO", parse("01/03 13:10\n결제금액 900원", "com.nhnent.payapp")?.institution)
        assertNotNull(parse("[KB]12/19 19:29\n123456**789\n출금"))
        assertNull(parse("[KB]12/19 19:29\n123456**789\n출금")?.amount)
        assertNull(parse("(광고) 네이버페이 결제금액 8,000원\n01/03 13:10"))
        assertNull(parse("친구한테 500원 입금 부탁"))
    }

    @Test fun identifiesSignedCancellationWithoutUsingBalanceOrOriginalDate() {
        val message = analyzeMessage(
            "신한카드 부분 취소\n원거래 01/01 09:00\n취소 01/03 13:10\n취소금액 1,200원\n잔액 90,000원\n동네서점 감사합니다.",
            received, DEFAULT_REMOVALS
        )!!
        assertEquals(TradeKind.EXPENSE, message.kind)
        assertEquals(-1200L, message.amount)
        assertEquals(day.atTime(13, 10), message.occurredAt)
        assertEquals("동네서점", message.title)
    }

    @Test fun ignoresVerificationAndLeavesAmbiguousAmountsUnconfirmed() {
        assertNull(analyzeMessage("카드 결제 인증번호 101010 10,000원", received, DEFAULT_REMOVALS))
        assertNull(analyzeMessage("KB국민카드 승인\n1,200원\n990원", received, DEFAULT_REMOVALS)?.amount)
        assertEquals(1100L, analyzeMessage("입금액 1,100원\n잔액 5,000원", received, DEFAULT_REMOVALS)?.amount)
    }

    @Test fun blockRulesUseNormalizedNumbersAndRequireAllPhrases() {
        assertTrue(blocksMessage("테스트", "+82 10-1234-5678", listOf("01012345678"), emptyList()))
        assertFalse(blocksMessage("상품몰", "", emptyList(), listOf("상품몰;캐시백")))
        assertFalse(blocksMessage("캐시백", "", emptyList(), listOf("상품몰;캐시백")))
        assertTrue(blocksMessage("상품몰 캐시백", "", emptyList(), listOf("상품몰;캐시백")))
    }

    @Test fun assetLinksPreferSpecificRuleAndDoNotSelectAmbiguousAssets() {
        val a = Asset("a", AssetKind.CARD, "가상 카드 A", 0, 0)
        val b = Asset("b", AssetKind.CARD, "가상 카드 B", 0, 1)
        val message = LedgerMessage("example", "sms", "1234-5678", received, "가족 카드 1234 승인 3,000원")
        val broad = AssetProfile(a.id, phone = "12345678")
        val specific = AssetProfile(b.id, phone = "1111;12345678", smsKeyword = "가족 카드 1234;5678")
        assertEquals(
            b,
            linkedMessageAsset(message, listOf(a, b), AssetSettings(profiles = mapOf(a.id to broad, b.id to specific))),
        )
        assertNull(linkedMessageAsset(message, listOf(a, b),
            AssetSettings(profiles = mapOf(a.id to broad.copy(smsKeyword = "가족 카드 1234"), b.id to specific))))
        val suffixOnly = AssetSettings(profiles = mapOf(a.id to broad.copy(smsKeyword = "3000")))
        assertNull(linkedMessageAsset(message.copy(body = "승인 3000원"), listOf(a), suffixOnly))
        assertEquals(a, linkedMessageAsset(message.copy(body = "1234**3000 승인 500원"), listOf(a), suffixOnly))
    }

    @Test fun crossChannelMatchingRequiresAnExplicitSharedReference() {
        val sms = "KB국민카드 승인 3,000원\n01/03 13:10\n승인번호 ABCD1234"
        val app = "국민카드 승인 3,000원\n01/03 13:10\n거래번호 abcd1234"
        fun key(body: String) = crossSourceMessageId(body, requireNotNull(analyzeMessage(body, received, DEFAULT_REMOVALS)))
        assertNotNull(key(sms))
        assertEquals(key(sms), key(app))
        assertNotEquals(key(sms), key(app.replace("abcd1234", "abcd5678")))
        assertNull(key(app.substringBefore("\n거래번호")))
        assertNull(key(app.replace("승인 3,000원", "부분 취소 3,000원")))
    }

    @Test fun searchIgnoresCaseAndSpaceAndMatchesMemo() {
        val first = trade("a", TradeKind.EXPENSE, "카드").copy(title = " Test Cafe ")
        val second = trade("b", TradeKind.EXPENSE, "카드").copy(title = "testcafe")
        val third = trade("c", TradeKind.EXPENSE, "카드").copy(memo = "Test CAF E")
        val index = LedgerSearchIndex(listOf(first, second, third))
        assertEquals(listOf(first.title), index.suggestions("test caFe"))
        assertEquals(listOf(first, second, third), index.results("test caFe"))
        assertEquals(LocalDate.of(2025, 12, 28).toEpochDay()..day.toEpochDay(), searchDays(SearchPeriod.WEEK, day, null, null))
    }

    @Test fun filterIntersectsAssetsWithUnionOfSeparatelyTypedCategories() {
        val expense = trade("expense", TradeKind.EXPENSE, "cash", "meal-child")
        val income = trade("income", TradeKind.INCOME, "cash", "salary")
        val other = trade("other", TradeKind.EXPENSE, "bank", "meal-child")
        val transfer = trade("transfer", TradeKind.TRANSFER, "bank").copy(destinationId = "cash")
        val data = listOf(expense, income, other, transfer)
        assertEquals(listOf(expense, income), filterLedger(data, setOf("cash"), setOf("salary"),
            setOf("meal"), mapOf("meal-child" to "meal")))
        assertEquals(listOf(expense, income, transfer), filterLedger(data, setOf("cash"), emptySet(), emptySet(), emptyMap()))
        assertEquals(0f, filterRatio(100.toBigInteger(), 0.toBigInteger()))
        assertEquals(1f, filterRatio(100.toBigInteger(), 50.toBigInteger()))
    }

    private fun trade(id: String, kind: TradeKind, asset: String, category: String? = null) =
        Trade(id, kind, day.toEpochDay(), 0, 100, asset, null, category, "", "", 1)
}
