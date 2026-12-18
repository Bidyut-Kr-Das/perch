package dev.local.vault.ui

import org.junit.Assert.assertEquals
import org.junit.Test

class FormatTest {
    @Test
    fun indianGrouping() {
        assertEquals("₹12,450", formatRupees(1_245_000))
        assertEquals("₹2,50,000", formatRupees(25_000_000))
        assertEquals("₹1,23,45,678.50", formatRupees(1_234_567_850))
        assertEquals("₹999", formatRupees(99_900))
    }

    @Test
    fun negativeAmounts() {
        assertEquals("-₹40.50", formatRupees(-4050))
        assertEquals("-1,500", groupIndian(-1500))
        assertEquals("-₹1,50,000", formatRupees(-15_000_000))
    }

    @Test
    fun compact() {
        assertEquals("45.7K", compactRupees(4_565_000))
        assertEquals("2.5L", compactRupees(25_000_000))
        assertEquals("1.2Cr", compactRupees(1_200_000_000))
        assertEquals("800", compactRupees(80_000))
    }
}
