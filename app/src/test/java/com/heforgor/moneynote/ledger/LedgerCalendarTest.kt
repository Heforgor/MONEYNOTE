package com.heforgor.moneynote.ledger

import java.time.DayOfWeek
import java.time.LocalDate
import java.time.YearMonth
import org.junit.Assert.*
import org.junit.Test

class LedgerCalendarTest {
    @Test fun sixWeeksBeginOnSundayAndCoverMonthAndYearBoundaries() {
        val december = calendarDates(YearMonth.of(2026, 12))
        assertEquals(42, december.size)
        assertEquals(LocalDate.of(2026, 11, 29), december.first())
        assertEquals(LocalDate.of(2027, 1, 9), december.last())
        assertEquals(DayOfWeek.SUNDAY, december.first().dayOfWeek)
        assertEquals(DayOfWeek.SATURDAY, december.last().dayOfWeek)
        assertEquals(LocalDate.of(2027, 1, 1), LocalDate.of(2026, 12, 31).plusDays(1))
    }

    @Test fun leapDayAndSundayStartAreBothRetained() {
        val leap = calendarDates(YearMonth.of(2024, 2))
        assertTrue(LocalDate.of(2024, 2, 29) in leap)
        assertEquals(LocalDate.of(2026, 2, 1), calendarDates(YearMonth.of(2026, 2)).first())
        assertEquals(28, calendarDates(YearMonth.of(2100, 2)).count { it.monthValue == 2 })
    }

    @Test fun cellsExcludeTransfersAndOnlyShowNetWhenIncomeAndExpenseExist() {
        val income = entry(TradeKind.INCOME, 8_000)
        val expense = entry(TradeKind.EXPENSE, 9_250)
        val transfer = entry(TradeKind.TRANSFER, MAX_AMOUNT)
        assertTrue(calendarAmounts(null).isEmpty())
        assertTrue(calendarAmounts(totals(listOf(transfer))).isEmpty())
        assertEquals(listOf(CalendarAmountKind.EXPENSE to 9250.toBigInteger()),
            calendarAmounts(totals(listOf(expense, transfer))))
        assertEquals(listOf(CalendarAmountKind.INCOME to 8000.toBigInteger()),
            calendarAmounts(totals(listOf(income))))
        assertEquals(
            listOf(CalendarAmountKind.INCOME to 8000.toBigInteger(),
                CalendarAmountKind.EXPENSE to 9250.toBigInteger(), CalendarAmountKind.NET to (-1250).toBigInteger()),
            calendarAmounts(totals(listOf(income, expense, transfer)))
        )
        assertEquals(0.toBigInteger(), calendarAmounts(totals(listOf(income, expense.copy(amount = 8000)))).last().second)
    }

    private fun entry(kind: TradeKind, amount: Long) =
        Trade(kind.name, kind, 1, 30, amount, "cash", "bank", null, "", "", 1)
}
