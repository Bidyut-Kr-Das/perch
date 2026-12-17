package dev.local.vault.loans

import dev.local.vault.data.LoanKind
import java.time.LocalDate
import java.time.YearMonth
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LoanParserTest {
    private val today = LocalDate.of(2027, 1, 2)
    private fun p(s: String) = LoanParser.parse(s, today)

    @Test
    fun amounts() {
        for (s in listOf("25k", "25,000", "₹25000", "rs 25000", "Rs. 25,000", "25000", "0.25L")) {
            assertEquals(s, 2_500_000L, p("hdfc $s").emiPaise)
        }
        assertEquals(1_245_000L, p("axis 12.45k").emiPaise)
        // 1 lakh = 1,00,000 rupees.
        for (s in listOf("2.5L", "2.5 lakh", "2.5 lakhs", "2.5 lac")) assertEquals(s, 25_000_000L, p("sbi $s").emiPaise)
    }

    @Test
    fun fullLine() {
        val d = p("axis car 12450 on 5th till mar 2029")
        assertEquals("Axis Bank", d.lender)
        assertEquals(LoanKind.CAR, d.kind)
        assertEquals(1_245_000L, d.emiPaise)
        assertEquals(5, d.dueDay)
        assertEquals(YearMonth.of(2029, 3), d.endMonth)
        assertNull(LoanParser.nextSlot(d))
    }

    @Test
    fun anyOrder() {
        val d = p("till 03/29 5th 12,450 car axis")
        assertEquals("Axis Bank", d.lender)
        assertEquals(LoanKind.CAR, d.kind)
        assertEquals(1_245_000L, d.emiPaise)
        assertEquals(5, d.dueDay)
        assertEquals(YearMonth.of(2029, 3), d.endMonth)
    }

    @Test
    fun bareSmallNumberIsDueDay() {
        val d = p("sbi home 5 25000 march 2038")
        assertEquals(5, d.dueDay)
        assertEquals(2_500_000L, d.emiPaise)
        assertEquals(LoanKind.HOME, d.kind)
        assertEquals(YearMonth.of(2038, 3), d.endMonth)
    }

    @Test
    fun countEnd() {
        assertEquals(YearMonth.of(2028, 6), p("hdfc personal 8200 on 5 18 left").endMonth)
        assertEquals(YearMonth.of(2028, 6), p("hdfc personal 8200 on 5 18 emis left").endMonth)
    }

    @Test
    fun unknownLenderKeptAsTyped() {
        assertEquals("Sundaram Finance", p("sundaram finance 4000").lender)
    }

    @Test
    fun nextSlotOrder() {
        assertEquals(Slot.LENDER, LoanParser.nextSlot(p("")))
        assertEquals(Slot.KIND, LoanParser.nextSlot(p("axis")))
        assertEquals(Slot.DUE_DAY, LoanParser.nextSlot(p("axis car")))
        assertEquals(Slot.AMOUNT, LoanParser.nextSlot(p("axis car on 5th")))
        assertEquals(Slot.END, LoanParser.nextSlot(p("axis car on 5th 12k")))
    }

    @Test
    fun lenderPrefix() {
        assertTrue("HDFC Bank" in LoanParser.lenderSuggestions("hd"))
        assertTrue(LoanParser.lenderSuggestions("").isEmpty())
    }
}
