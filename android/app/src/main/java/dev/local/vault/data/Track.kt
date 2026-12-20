package dev.local.vault.data

import java.time.DayOfWeek
import java.time.LocalDate
import java.time.LocalTime
import java.time.YearMonth

/** SPEND: money leaves the owner's pocket and counts toward the month. RIDE: money used from a Balance card's own wallet. */
enum class EntryKind { SPEND, RIDE }

/** One money movement. [cardName] is a snapshot so a deleted card still labels its past spending. */
data class Entry(
    val id: String,
    val amountPaise: Long,
    val date: LocalDate,
    val kind: EntryKind,
    val cardId: String?,
    val cardName: String,
    val settles: YearMonth?,
    val note: String,
)

sealed interface Card {
    val id: String
    val name: String
    val created: Long
    val notify: Boolean
}

/** An EMI loan. Paid months live in the log, so [loan].paid is always empty here. */
data class LoanCard(val loan: Loan, override val notify: Boolean = true) : Card {
    override val id get() = loan.id
    override val name get() = loan.lender
    override val created get() = loan.created
}

/** A prepaid card like the Metro card. Balance = opening + recharges - rides. */
data class BalanceCard(
    override val id: String,
    override val name: String,
    override val created: Long,
    val openingPaise: Long,
    val faresPaise: List<Long>,
    val askAt: LocalTime,
    val askDays: Set<DayOfWeek>,
    val lowRides: Int = 2,
    override val notify: Boolean = true,
) : Card

/** Something that expires and is renewed, like a monthly train pass. */
data class PassCard(
    override val id: String,
    override val name: String,
    override val created: Long,
    val amountPaise: Long,
    val validTill: LocalDate,
    val repeats: Boolean,
    val remindDays: Int = 3,
    override val notify: Boolean = true,
) : Card

/** Pay a person or a bill by a date. */
data class PayCard(
    override val id: String,
    override val name: String,
    override val created: Long,
    val amountPaise: Long,
    val due: LocalDate,
    val repeats: Boolean,
    val done: Boolean = false,
    override val notify: Boolean = true,
) : Card

data class TrackData(val cards: List<Card>, val entries: List<Entry>) {
    companion object {
        val EMPTY = TrackData(emptyList(), emptyList())
    }
}
