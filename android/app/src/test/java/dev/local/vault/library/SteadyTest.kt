package dev.local.vault.library

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SteadyTest {
    private val quest = listOf(Block("Assassin's Quest", .3f, .1f, .1f), Block("ROBIN HOBB", .1f, .1f, .07f))
    private val circe = listOf(Block("Circe", .3f, .1f, .1f), Block("Madeline Miller", .8f, .1f, .05f))
    private fun box(dx: Float = 0f) = Frame(100f + dx, 100f, 500f + dx, 700f)

    @Test
    fun holdingStillCaptures() {
        val s = Steady()
        assertEquals(0f, s.see(box(), quest, 0), 0f)
        assertTrue(s.see(box(5f), quest.take(1), 300) in 0.3f..0.7f)
        assertEquals(1f, s.see(box(), quest.take(1), 700), 0f)
        // The clearest frame of the hold counts, not the last one.
        assertEquals(quest, s.best)
    }

    @Test
    fun theBackOfABookWaitsForItsBarcode() {
        val s = Steady()
        val back = listOf(Block("word ".repeat(70), .1f, .1f, .02f))
        s.see(box(), back, 0)
        assertTrue(s.see(box(), back, 1500) < 1f)
        assertEquals(1f, s.see(box(), back, 2600), 0f)
    }

    @Test
    fun movingStartsOver() {
        val s = Steady()
        s.see(box(), quest, 0)
        assertTrue(s.see(box(120f), quest, 400) < 0.1f)
        assertTrue(s.see(box(120f), quest, 700) < 1f)
        assertEquals(1f, s.see(box(120f), quest, 1100), 0f)
    }

    @Test
    fun aSlowSlideIsStillMoving() {
        val s = Steady()
        for (i in 0..20) assertTrue(s.see(box(i * 15f), quest, i * 100L) < 1f)
    }

    @Test
    fun oneMissedFrameIsForgiven() {
        val s = Steady()
        s.see(box(), quest, 0)
        s.see(null, emptyList(), 150)
        assertEquals(1f, s.see(box(), quest, 700), 0f)
        s.reset()
        s.see(box(), quest, 1000)
        s.see(null, emptyList(), 1500)
        assertTrue(s.see(box(), quest, 1700) < 0.1f)
    }

    @Test
    fun aBlankThingIsNotABook() {
        val s = Steady()
        s.see(box(), emptyList(), 1000)
        assertEquals(0f, s.see(box(), listOf(Block("a1", .1f, .1f, .1f)), 1900), 0f)
        assertNull(s.best)
    }

    @Test
    fun theBookJustAddedIsNotAddedAgain() {
        val s = Steady()
        s.see(box(), quest, 0)
        s.see(box(), quest, 700)
        s.reset(skip = quest)
        assertEquals(0f, s.see(box(), quest, 800), 0f)
        assertEquals(0f, s.see(box(), quest.take(1), 2000), 0f)
        s.see(box(), circe, 2100)
        assertEquals(1f, s.see(box(), circe, 2900), 0f)
        // Taken away and shown again on purpose.
        s.reset(skip = quest)
        s.see(null, emptyList(), 4000)
        s.see(null, emptyList(), 5100)
        s.see(box(), quest, 5200)
        assertEquals(1f, s.see(box(), quest, 5900), 0f)
    }
}
