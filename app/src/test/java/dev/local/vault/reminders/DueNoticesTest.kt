package dev.local.vault.reminders

import dev.local.vault.data.Loan
import dev.local.vault.data.LoanKind
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId
import org.junit.Assert.assertEquals
import org.junit.Test

class DueNoticesTest {
    private val created = LocalDate.of(2027, 1, 1).atStartOfDay(ZoneId.systemDefault()).toInstant().toEpochMilli()
    private fun loan(id: String, day: Int, paid: Set<YearMonth> = emptySet()) =
        Loan(id, "Axis Bank", LoanKind.CAR, 100, day, YearMonth.of(2028, 1), paid, created)

    @Test
    fun threeDaysBefore() {
        val out = Reminders.dueNotices(listOf(loan("a", 5), loan("b", 10)), LocalDate.of(2027, 1, 2))
        assertEquals(listOf("a" to 3), out.map { it.first.id to it.third })
    }

    @Test
    fun dueTodayUnpaid() {
        val out = Reminders.dueNotices(listOf(loan("a", 5)), LocalDate.of(2027, 1, 5))
        assertEquals(listOf("a" to 0), out.map { it.first.id to it.third })
    }

    @Test
    fun forgottenMonthDoesNotSilenceLaterOnes() {
        // January was never marked paid; February's reminder must still fire.
        val out = Reminders.dueNotices(listOf(loan("a", 5)), LocalDate.of(2027, 2, 2))
        assertEquals(listOf(YearMonth.of(2027, 2) to 3), out.map { it.second to it.third })
    }

    @Test
    fun paidNotNotified() {
        val l = loan("a", 5, paid = setOf(YearMonth.of(2027, 1)))
        assertEquals(emptyList<Any>(), Reminders.dueNotices(listOf(l), LocalDate.of(2027, 1, 2)))
        assertEquals(emptyList<Any>(), Reminders.dueNotices(listOf(l), LocalDate.of(2027, 1, 5)))
    }
}
