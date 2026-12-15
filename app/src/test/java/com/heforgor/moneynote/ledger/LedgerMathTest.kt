package com.heforgor.moneynote.ledger

import java.time.YearMonth
import org.junit.Assert.*
import org.junit.Test

class LedgerMathTest {
    @Test fun evaluatesIntegerWonWithoutFloatingPoint() {
        assertEquals(14L, calculate("2+3×4"))
        assertEquals(1L, calculate("1÷2+1÷2"))
        assertEquals(3L, calculate("10÷3"))
        assertEquals(10L, calculate("20÷2÷1"))
        assertNull(calculate("9÷0"))
        assertNull(calculate("1−2"))
        assertNull(calculate("1++2"))
        assertNull(calculate("1÷"))
        assertNull(calculate("${MAX_AMOUNT}+1"))
    }

    @Test fun handlesLeadingZeroBoundAndWonFormatting() {
        assertEquals("0", appendDigit("", "0"))
        assertEquals("7", appendDigit("0", "7"))
        assertEquals(MAX_AMOUNT.toString(), appendDigit(MAX_AMOUNT.toString(), "9"))
        assertEquals("12,340", formatMoney(12_340L))
        assertNull(parseAmount("0"))
        assertNull(parseAmount("-1"))
        assertNull(parseAmount("9223372036854775808"))
    }

    @Test fun usesGregorianMonthBoundaries() {
        assertEquals(29, YearMonth.of(2024, 2).lengthOfMonth())
        assertEquals(28, YearMonth.of(2100, 2).lengthOfMonth())
        assertEquals(YearMonth.of(2027, 1), YearMonth.of(2026, 12).plusMonths(1))
    }
}
