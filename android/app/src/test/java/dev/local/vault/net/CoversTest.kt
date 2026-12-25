package dev.local.vault.net

import java.io.IOException
import java.util.concurrent.atomic.AtomicInteger
import kotlin.concurrent.thread
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class CoversTest {
    @Test
    fun anAnswerIsKeptForHalfAnHour() {
        val calls = AtomicInteger()
        fun ask(at: Long) = Covers.recent("q", at) { listOf("${calls.incrementAndGet()}") }
        assertEquals(listOf("1"), ask(0))
        assertEquals(listOf("1"), ask(29 * 60_000L))
        assertEquals(listOf("2"), ask(30 * 60_000L))
        // Without a connection nothing is kept, so the next try asks again.
        assertThrows(IOException::class.java) { Covers.recent("down", 0) { throw IOException() } }
        assertEquals(listOf("up"), Covers.recent("down", 0) { listOf("up") })
    }

    @Test
    fun openingTwiceAtOnceAsksOnce() {
        val calls = AtomicInteger()
        val both = List(2) { thread { Covers.recent("twice", 0) { Thread.sleep(200); calls.incrementAndGet(); emptyList() } } }
        both.forEach(Thread::join)
        assertEquals(1, calls.get())
    }

    @Test
    fun onlyAmazonLinksAreFollowed() {
        assertEquals("https://amzn.in/d/0aBcDeF", amazonLink("Look at this book! Queste https://amzn.in/d/0aBcDeF"))
        assertEquals("https://www.amazon.in/dp/0006480098?ref=x", amazonLink("https://www.amazon.in/dp/0006480098?ref=x\nmore"))
        assertEquals("https://amazon.co.uk/dp/1", amazonLink("http://amazon.co.uk/dp/1"))
        for (bad in listOf("", "my password", "https://evil.example/dp/1", "https://amazon.com.evil.example/dp/1", "https://amazon.evil/dp/1", "https://amazon.in")) assertNull(bad, amazonLink(bad))
    }

    @Test
    fun theMainPictureOfThePage() {
        val other = """<img src="https://m.media-amazon.com/images/I/813jxUaYdGL._AC_SR97,150_.jpg" data-a-hires="x">"""
        val phone = """<img alt="A" src="https://m.media-amazon.com/images/I/61hyHms-ETL._AC_UF350,350_QL50_.jpg" data-fling-asin="0006480098" id="main-image">"""
        val desktop = """<img alt="A" src="https://m.media-amazon.com/images/I/51+yCvW1XzL._SY445_.jpg" id="landingImage" class="a">"""
        assertEquals("https://m.media-amazon.com/images/I/61hyHms-ETL._SL800_.jpg", pictureOn("$other\n$phone\n$other"))
        assertEquals("https://m.media-amazon.com/images/I/51+yCvW1XzL._SL800_.jpg", pictureOn(other + desktop))
        assertNull(pictureOn(other))
    }

    @Test
    fun searchResultsOfTheSameBook() {
        fun page(vararg names: String) = names.withIndex().joinToString("\n") { (n, s) -> """<img class="s-image" src="https://m.media-amazon.com/images/I/$n._AC_SX148_.jpg" srcset="x" alt="$s">""" }
        fun found(title: String, vararg names: String) = picturesOn(page(*names), title).map { it.substringAfter("/I/").substringBefore(".") }
        assertEquals(listOf("0", "1", "2"), found("The Alchemist", "Sponsored Ad - The Alchemist", "Alchemist, The", "THE ALCHEMIST: 25th Anniversary", "Eleven Minutes", "A Teacher's Guide to The Alchemist"))
        assertEquals(listOf("0", "1"), found("Assassin's Apprentice", "Assassin’s Apprentice (Farseer Trilogy 1)", "Assassin&#39;s Apprentice", "Assassin's Apprentice II #6", "The Complete Farseer Trilogy: Assassin's Apprentice"))
        assertEquals(listOf("0"), found("The Complete Sherlock Holmes", "The Complete Sherlock Holmes"))
        assertEquals(listOf("0"), found("It", "It: A Novel", "Italy"))
    }

    @Test
    fun theEditionOfALink() {
        assertEquals("https://m.media-amazon.com/images/P/055357339X.01._SCLZZZZZZZ_.jpg", editionCover("https://www.amazon.in/dp/055357339X"))
        assertNull(editionCover(null))
        assertNull(editionCover("https://www.amazon.in/s?k=x"))
    }

    @Test
    fun sameArtworkInAnotherSizeIsAlikeAnotherColourIsNot() {
        fun art(w: Int, h: Int, ink: Int) = look(IntArray(w * h) { if (it / w * 3 / h == 1) ink else 0xFF202020.toInt() }, w, h)
        val blue = art(300, 450, 0xFF2040C0.toInt())
        assertTrue(alike(blue, art(311, 500, 0xFF2442BC.toInt())))
        assertFalse(alike(blue, art(300, 450, 0xFFC04020.toInt())))
        assertEquals(8 * 12 * 3, look(intArrayOf(1), 1, 1).size) // tiny pictures do not crash it
    }
}
