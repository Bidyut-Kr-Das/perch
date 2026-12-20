package dev.local.vault.loans

import dev.local.vault.data.Loan
import java.time.Instant
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId

object LoanMath {
    fun dueDate(loan: Loan, month: YearMonth): LocalDate = month.atDay(minOf(loan.dueDay, month.lengthOfMonth()))

    /** The first EMI the app tracks: the creation month if its due date had not passed yet, otherwise the next month. */
    fun firstMonth(loan: Loan): YearMonth {
        val created = Instant.ofEpochMilli(loan.created).atZone(ZoneId.systemDefault()).toLocalDate()
        val m = YearMonth.from(created)
        return if (dueDate(loan, m) >= created) m else m.plusMonths(1)
    }

    private fun months(loan: Loan): Sequence<YearMonth> =
        generateSequence(firstMonth(loan)) { it.plusMonths(1) }.takeWhile { it <= loan.endMonth }

    /** Earliest unpaid EMI date, which may be in the past (overdue). Null once every EMI is paid. */
    fun nextDue(loan: Loan, @Suppress("UNUSED_PARAMETER") today: LocalDate): LocalDate? =
        months(loan).firstOrNull { it !in loan.paid }?.let { dueDate(loan, it) }

    fun nextDueMonth(loan: Loan): YearMonth? = months(loan).firstOrNull { it !in loan.paid }

    fun unpaidMonths(loan: Loan): Sequence<YearMonth> = months(loan).filter { it !in loan.paid }

    fun emisLeft(loan: Loan): Int = months(loan).count { it !in loan.paid }

    fun emisTotal(loan: Loan): Int = months(loan).count() + loan.paid.count { it < firstMonth(loan) }

    fun isOverdue(loan: Loan, today: LocalDate): Boolean = nextDue(loan, today)?.isBefore(today) == true

    /** End month for "N EMIs left", counting from the next due date on or after today. */
    fun endFromCount(count: Int, dueDay: Int, today: LocalDate): YearMonth {
        val m = YearMonth.from(today)
        val first = if (m.atDay(minOf(dueDay, m.lengthOfMonth())) >= today) m else m.plusMonths(1)
        return first.plusMonths((count - 1).coerceAtLeast(0).toLong())
    }
}
