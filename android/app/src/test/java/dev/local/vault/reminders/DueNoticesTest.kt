package dev.local.vault.reminders

import dev.local.vault.data.Loan
import dev.local.vault.data.LoanKind
import dev.local.vault.data.PassCard
import dev.local.vault.data.PayCard
import dev.local.vault.data.TrackData
import dev.local.vault.track.TrackMath
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId
import org.junit.Assert.assertEquals
import org.junit.Test

class DueNoticesTest {
    private val created = LocalDate.of(2027, 1, 1).atStartOfDay(ZoneId.systemDefault()).toInstant().toEpochMilli()
    private fun loan(id: String, day: Int, paid: Set<YearMonth> = emptySet()) =
        Loan(id, "Axis Bank", LoanKind.CAR, 100, day, YearMonth.of(2028, 1), paid, created)

    private fun loans(vararg l: Loan, today: LocalDate) = Reminders.dueNotices(TrackMath.migrate(l.toList()), today)
    private fun pay(due: LocalDate, done: Boolean = false, notify: Boolean = true) =
        PayCard("y", "Rahul", 1, 200000, due, repeats = true, done = done, notify = notify)

    @Test
    fun threeDaysBefore() {
        val out = loans(loan("a", 5), loan("b", 10), today = LocalDate.of(2027, 1, 2))
        assertEquals(listOf("a" to "EMI due in 3 days"), out.map { it.cardId to it.title })
    }

    @Test
    fun dueTodayUnpaid() {
        val out = loans(loan("a", 5), today = LocalDate.of(2027, 1, 5))
        assertEquals(listOf("a" to "EMI due today"), out.map { it.cardId to it.title })
    }

    @Test
    fun forgottenMonthDoesNotSilenceLaterOnes() {
        // January was never marked paid; February's reminder must still fire.
        val out = loans(loan("a", 5), today = LocalDate.of(2027, 2, 2))
        assertEquals(listOf(YearMonth.of(2027, 2)), out.map { it.month })
    }

    @Test
    fun paidNotNotified() {
        val l = loan("a", 5, paid = setOf(YearMonth.of(2027, 1)))
        assertEquals(emptyList<Any>(), loans(l, today = LocalDate.of(2027, 1, 2)))
        assertEquals(emptyList<Any>(), loans(l, today = LocalDate.of(2027, 1, 5)))
    }

    @Test
    fun payDueInThreeDays() {
        val today = LocalDate.of(2026, 12, 17)
        val out = Reminders.dueNotices(TrackData(listOf(pay(LocalDate.of(2026, 12, 20))), emptyList()), today)
        assertEquals(listOf(Reminders.ACTION_SETTLE), out.map { it.action })
        assertEquals(emptyList<Any>(), Reminders.dueNotices(TrackData(listOf(pay(LocalDate.of(2026, 12, 20), done = true)), emptyList()), today))
        assertEquals(emptyList<Any>(), Reminders.dueNotices(TrackData(listOf(pay(LocalDate.of(2026, 12, 20), notify = false)), emptyList()), today))
    }

    @Test
    fun passRemindsDaysBeforeOnlyWhenRepeating() {
        val today = LocalDate.of(2026, 12, 17)
        val pass = PassCard("p", "Train pass", 1, 45000, LocalDate.of(2026, 12, 19), repeats = true, remindDays = 2)
        assertEquals(1, Reminders.dueNotices(TrackData(listOf(pass), emptyList()), today).size)
        assertEquals(0, Reminders.dueNotices(TrackData(listOf(pass.copy(repeats = false)), emptyList()), today).size)
        assertEquals(1, Reminders.dueNotices(TrackData(listOf(pass), emptyList()), LocalDate.of(2026, 12, 19)).size)
    }
}
