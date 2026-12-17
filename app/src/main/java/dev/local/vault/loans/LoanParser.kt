package dev.local.vault.loans

import dev.local.vault.data.LoanKind
import java.time.LocalDate
import java.time.YearMonth

data class Draft(
    val lender: String? = null,
    val kind: LoanKind? = null,
    val emiPaise: Long? = null,
    val dueDay: Int? = null,
    val endMonth: YearMonth? = null,
) {
    val complete get() = lender != null && emiPaise != null && dueDay != null && endMonth != null
}

enum class Slot { LENDER, KIND, DUE_DAY, AMOUNT, END }

/**
 * Reads one typed line like "axis car 12450 on 5th till mar 2029" in any order.
 * Plain rules on the phone: no network, no ML. Each rule removes the text it consumed.
 */
object LoanParser {
    private val MONTHS = listOf("jan", "feb", "mar", "apr", "may", "jun", "jul", "aug", "sep", "oct", "nov", "dec")
    private val KINDS = mapOf(
        "car" to LoanKind.CAR, "auto" to LoanKind.CAR, "vehicle" to LoanKind.CAR, "bike" to LoanKind.CAR,
        "home" to LoanKind.HOME, "house" to LoanKind.HOME, "housing" to LoanKind.HOME, "mortgage" to LoanKind.HOME,
        "personal" to LoanKind.PERSONAL, "pl" to LoanKind.PERSONAL,
        "education" to LoanKind.EDUCATION, "edu" to LoanKind.EDUCATION, "student" to LoanKind.EDUCATION,
        "gold" to LoanKind.GOLD, "other" to LoanKind.OTHER, "consumer" to LoanKind.OTHER,
    )
    private val FILLER = setOf("loan", "emi", "emis", "every", "month", "monthly", "due", "on", "the", "of", "till", "until", "to", "ends", "end", "ending", "for", "at", "is", "and", "a", "rs", "inr", "per")

    private val countEnd = Regex("""\b(\d{1,3})\s*(?:emis?\s*)?(?:left|remaining|more)\b""")
    private val namedEnd = Regex("""\b(jan|feb|mar|apr|may|jun|jul|aug|sep|oct|nov|dec)[a-z]*\.?\s*'?(\d{4}|\d{2})\b""")
    private val slashEnd = Regex("""\b(\d{1,2})/(\d{4}|\d{2})\b""")
    private val ordinalDay = Regex("""\b(?:on\s+(?:the\s+)?)?(\d{1,2})(?:st|nd|rd|th)\b""")
    private val onDay = Regex("""\bon\s+(?:the\s+)?(\d{1,2})\b(?!\s*(?:k|l|lakh|lakhs|lac)\b)""")
    private val number = Regex("""(₹|\brs\.?|\binr)?\s*(\d[\d,]*(?:\.\d+)?)\s*(k|l|lakhs?|lacs?)?\b""")

    fun parse(line: String, today: LocalDate): Draft {
        var s = " " + line.lowercase().replace(' ', ' ') + " "
        var d = Draft()

        fun take(r: Regex, f: (MatchResult) -> Unit) {
            r.find(s)?.let { f(it); s = s.replaceRange(it.range, " ") }
        }

        take(namedEnd) { d = d.copy(endMonth = YearMonth.of(year(it.groupValues[2]), MONTHS.indexOf(it.groupValues[1]) + 1)) }
        if (d.endMonth == null) take(slashEnd) {
            val m = it.groupValues[1].toInt()
            if (m in 1..12) d = d.copy(endMonth = YearMonth.of(year(it.groupValues[2]), m))
        }
        take(ordinalDay) { it.groupValues[1].toInt().takeIf { n -> n in 1..31 }?.let { n -> d = d.copy(dueDay = n) } }
        if (d.dueDay == null) take(onDay) { it.groupValues[1].toInt().takeIf { n -> n in 1..31 }?.let { n -> d = d.copy(dueDay = n) } }
        var pendingCount: Int? = null
        take(countEnd) { pendingCount = it.groupValues[1].toInt().takeIf { n -> n > 0 } }

        // Remaining numbers: with a unit, currency or separator it is the amount; a bare 1-31 is the due day if still missing.
        while (true) {
            val m = number.find(s) ?: break
            val (cur, digits, unit) = m.destructured
            val value = digits.replace(",", "").toBigDecimalOrNull()
            s = s.replaceRange(m.range, " ")
            if (value == null) continue
            val bare = cur.isEmpty() && unit.isEmpty() && !digits.contains(',') && !digits.contains('.')
            if (bare && d.dueDay == null && value.toInt() in 1..31 && value.scale() <= 0) {
                d = d.copy(dueDay = value.toInt()); continue
            }
            if (d.emiPaise == null) {
                val mult = when {
                    unit == "k" -> 1_000
                    unit.startsWith("l") -> 100_000
                    else -> 1
                }
                d = d.copy(emiPaise = value.multiply(mult.toBigDecimal()).multiply(100.toBigDecimal()).toLong())
            }
        }
        pendingCount?.let { n -> d = d.copy(endMonth = LoanMath.endFromCount(n, d.dueDay ?: today.dayOfMonth, today)) }

        val words = s.split(Regex("[^a-z&]+")).filter { it.isNotBlank() }.toMutableList()
        words.firstOrNull { it in KINDS }?.let { k -> d = d.copy(kind = KINDS[k]); words.remove(k) }
        val rest = words.filter { it !in FILLER }
        if (rest.isNotEmpty()) {
            val text = rest.joinToString(" ")
            val known = Lenders.ALL.firstOrNull { l -> l.aliases.any { a -> text == a || text.startsWith("$a ") || rest.first() == a } }
            d = d.copy(lender = known?.name ?: rest.joinToString(" ") { w -> w.replaceFirstChar(Char::uppercase) })
        }
        return d
    }

    fun nextSlot(d: Draft): Slot? = when {
        d.lender == null -> Slot.LENDER
        d.kind == null -> Slot.KIND
        d.dueDay == null -> Slot.DUE_DAY
        d.emiPaise == null -> Slot.AMOUNT
        d.endMonth == null -> Slot.END
        else -> null
    }

    fun lenderSuggestions(prefix: String): List<String> {
        val p = prefix.trim().lowercase()
        if (p.isEmpty()) return emptyList()
        return Lenders.ALL.filter { l -> l.name.lowercase().startsWith(p) || l.aliases.any { it.startsWith(p) } }.map { it.name }.take(4)
    }

    private fun year(s: String) = if (s.length == 2) 2000 + s.toInt() else s.toInt()
}
