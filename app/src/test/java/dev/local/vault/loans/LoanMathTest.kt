package dev.local.vault.loans

import dev.local.vault.data.Loan
import dev.local.vault.data.LoanKind
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LoanMathTest {
    private fun millis(d: LocalDate) = d.atStartOfDay(ZoneId.systemDefault()).toInstant().toEpochMilli()

    private fun loan(day: Int, end: YearMonth, created: LocalDate, paid: Set<YearMonth> = emptySet()) =
        Loan("x", "Axis Bank", LoanKind.CAR, 100, day, end, paid, millis(created))

    @Test
    fun dueDayClampsToMonthEnd() {
        val l = loan(31, YearMonth.of(2030, 1), LocalDate.of(2026, 1, 1))
        assertEquals(LocalDate.of(2027, 2, 28), LoanMath.dueDate(l, YearMonth.of(2027, 2)))
        assertEquals(LocalDate.of(2028, 2, 29), LoanMath.dueDate(l, YearMonth.of(2028, 2)))
        assertEquals(LocalDate.of(2027, 4, 30), LoanMath.dueDate(l, YearMonth.of(2027, 4)))
        assertEquals(LocalDate.of(2027, 5, 31), LoanMath.dueDate(l, YearMonth.of(2027, 5)))
    }

    @Test
    fun firstDueIsThisMonthIfNotYetPassedAtCreation() {
        val l = loan(5, YearMonth.of(2027, 12), LocalDate.of(2027, 1, 2))
        assertEquals(LocalDate.of(2027, 1, 5), LoanMath.nextDue(l, LocalDate.of(2027, 1, 2)))
        val late = loan(5, YearMonth.of(2027, 12), LocalDate.of(2027, 1, 20))
        assertEquals(LocalDate.of(2027, 2, 5), LoanMath.nextDue(late, LocalDate.of(2027, 1, 20)))
    }

    @Test
    fun nextDueSkipsPaid() {
        val l = loan(5, YearMonth.of(2027, 12), LocalDate.of(2027, 1, 1), paid = setOf(YearMonth.of(2027, 1)))
        assertEquals(LocalDate.of(2027, 2, 5), LoanMath.nextDue(l, LocalDate.of(2027, 1, 3)))
    }

    @Test
    fun nextDueNullAfterEnd() {
        val l = loan(5, YearMonth.of(2027, 2), LocalDate.of(2027, 1, 1), paid = setOf(YearMonth.of(2027, 1), YearMonth.of(2027, 2)))
        assertNull(LoanMath.nextDue(l, LocalDate.of(2027, 3, 1)))
        assertEquals(0, LoanMath.emisLeft(l))
    }

    @Test
    fun emisLeftCountsUnpaidThroughEnd() {
        val l = loan(5, YearMonth.of(2027, 12), LocalDate.of(2027, 1, 1), paid = setOf(YearMonth.of(2027, 1)))
        assertEquals(11, LoanMath.emisLeft(l))
    }

    @Test
    fun overdueWhenPastAndUnpaid() {
        val l = loan(5, YearMonth.of(2027, 12), LocalDate.of(2027, 1, 1))
        assertFalse(LoanMath.isOverdue(l, LocalDate.of(2027, 1, 5)))
        assertTrue(LoanMath.isOverdue(l, LocalDate.of(2027, 1, 6)))
        assertEquals(LocalDate.of(2027, 1, 5), LoanMath.nextDue(l, LocalDate.of(2027, 1, 9)))
    }

    @Test
    fun endFromCount() {
        // On 2 Jan with due day 5, the first EMI is 5 Jan, so 18 EMIs end in June of next year.
        assertEquals(YearMonth.of(2028, 6), LoanMath.endFromCount(18, 5, LocalDate.of(2027, 1, 2)))
        assertEquals(YearMonth.of(2028, 7), LoanMath.endFromCount(18, 5, LocalDate.of(2027, 1, 9)))
    }
}
