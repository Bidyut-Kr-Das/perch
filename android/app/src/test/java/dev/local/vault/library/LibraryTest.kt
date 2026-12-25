package dev.local.vault.library

import dev.local.vault.net.Refused
import java.io.IOException
import java.time.LocalDate
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class LibraryTest {
    private val today = LocalDate.of(2026, 12, 21)
    private fun book(id: Long, pages: Int = 300) = Book(id, "Book $id", authors = listOf("Someone"), pages = pages)
    private fun item(id: Long, server: Long? = id * 10, status: Status = Status.WANT, dirty: Boolean = false) = Item(book(id), server, status, dirty = dirty)
    private fun lib(vararg i: Item, deleted: Set<Long> = emptySet()) = LibraryData(i.toList(), deleted)
    private fun LibraryData.of(id: Long) = items.first { it.book.id == id }

    @Test
    fun statusFillsTheDates() {
        val reading = item(1).withStatus(Status.READING, today)
        assertEquals(today, reading.started)
        val read = reading.withStatus(Status.READ, today.plusDays(3))
        assertEquals(today to today.plusDays(3), read.started to read.finished)
        // Tapped Read by mistake: back to Reading keeps the start and drops the finish.
        val back = read.withStatus(Status.READING, today.plusDays(4))
        assertEquals(today, back.started)
        assertNull(back.finished)
        assertTrue(back.dirty)
    }

    @Test
    fun pageMovesTheStatusAlong() {
        assertEquals(Status.READING, item(1).withPage(12, today).status)
        val done = item(1, status = Status.READING).withPage(999, today)
        assertEquals(300, done.page)
        assertEquals(Status.READ to today, done.status to done.finished)
        assertNull(item(1, status = Status.READING).withPage(0, today).page)
        // Without a known length the page is only a page.
        assertEquals(Status.READING, Item(book(1, pages = 0), 1, Status.READING).withPage(999, today).status)
    }

    @Test
    fun serverNeverOverwritesUnsentChanges() {
        val local = lib(item(1, status = Status.READING, dirty = true), item(2), item(3, server = null, dirty = true), item(4, dirty = true))
        val merged = local.merge(listOf(item(1), item(2, status = Status.READ), item(5)))
        assertEquals(Status.READING, merged.of(1).status)
        assertEquals(Status.READ, merged.of(2).status)
        // 3 was never sent, 5 is new from the server; 4 is gone from the server but edited here, so it is sent again.
        assertEquals(setOf(1L, 2L, 3L, 4L, 5L), merged.items.map { it.book.id }.toSet())
        assertNull(merged.of(4).id)
        // Deleted here, not yet there: it does not come back.
        assertTrue(lib(deleted = setOf(10L)).merge(listOf(item(1))).items.isEmpty())
        // Clean here and gone there.
        assertTrue(lib(item(1)).merge(emptyList()).items.isEmpty())
    }

    @Test
    fun editWhileSendingStaysUnsent() {
        val sent = item(1, server = null, dirty = true)
        assertFalse(lib(sent).sent(sent, 77).items.single().dirty)
        val edited = lib(sent.copy(rating = 4)).sent(sent, 77).items.single()
        assertEquals(77L to true, edited.id to edited.dirty)
        // Deleted while its first send was on the way: the server copy has to go too.
        assertEquals(setOf(77L), lib().sent(sent, 77).deleted)
    }

    @Test
    fun deleteAndUndo() {
        val one = item(1)
        val gone = lib(one).remove(1)
        assertTrue(gone.items.isEmpty())
        assertEquals(setOf(10L), gone.deleted)
        val undone = gone.restore(one)
        assertEquals(listOf<Long?>(10L), undone.items.map { it.id })
        assertTrue(undone.deleted.isEmpty())
        // The delete may already be on its way, so it has to be sent again; if it is gone there, it is kept here.
        assertTrue(undone.items.single().dirty)
        assertEquals(1, undone.merge(emptyList()).items.size)
        // The server already deleted it: add it as new.
        val again = lib().restore(one).items.single()
        assertNull(again.id)
        assertTrue(again.dirty)
        // Never sent: nothing to delete on the server.
        assertTrue(lib(item(1, server = null)).remove(1).deleted.isEmpty())
    }

    @Test
    fun addingTwiceKeepsOne() {
        val d = lib(item(1, status = Status.READ)).add(book(1), Status.READING, "Farseer", "3", today)
        assertEquals(Status.READING, d.items.single().status)
        val new = lib().add(book(2), Status.READ, null, null, today).items.single()
        assertNull(new.finished) // finished on some earlier day
        assertTrue(new.dirty && new.id == null)
    }

    @Test
    fun aBookTheServerAlreadyHadKeepsItsData() {
        val there = Item(book(1), 10, Status.READ, 120, 5, today, today, "Farseer", "3")
        val new = lib().add(book(1), Status.READING, null, null, today.plusDays(1)).items.single().fill(there)
        assertEquals(listOf(120, 5, "Farseer", "3"), listOf(new.page, new.rating, new.series, new.seriesNumber))
        assertEquals(today.plusDays(1), new.started) // chosen here just now
        assertNull(new.finished)
    }

    @Test
    fun ownCover() {
        val i = item(1).copy(book = book(1).copy(coverUrl = "theirs"))
        assertEquals("theirs", i.art.coverUrl)
        val mine = i.copy(cover = "mine", dirty = true)
        assertEquals("mine", mine.art.coverUrl)
        assertEquals("mine", LibraryJson.personal(mine).getString("cover"))
        assertEquals("", LibraryJson.personal(i).getString("cover")) // back to the book's own
        assertEquals("mine", LibraryJson.decode(LibraryJson.encode(lib(mine))).items.single().cover)
        // It survives a sync that is not finished, and a restore on another phone.
        assertEquals("mine", lib(mine).merge(listOf(i)).items.single().art.coverUrl)
        assertEquals("mine", i.fill(mine).cover)
    }

    @Test
    fun ownedOrWishlist() {
        val i = item(1)
        assertFalse(i.owned) // on the wishlist until tagged
        val mine = i.copy(owned = true, dirty = true)
        assertTrue(LibraryJson.personal(mine).getBoolean("owned"))
        assertFalse(LibraryJson.personal(i).getBoolean("owned")) // sent too, so the tag can be taken off
        assertTrue(LibraryJson.decode(LibraryJson.encode(lib(mine))).items.single().owned)
        assertTrue(LibraryJson.shelf("""[{"id":7,"status":"want","owned":true,"book":{"bookId":3,"title":"Circe"}}]""").single().owned)
        // It survives a sync that is not finished, and a restore on another phone.
        assertTrue(lib(mine).merge(listOf(i)).items.single().owned)
        assertTrue(i.fill(mine).owned)
    }

    @Test
    fun severalBooksBecomeASeries() {
        fun part(id: Long, year: String, number: String? = null, series: String? = null) =
            item(id).copy(book = book(id).copy(published = year), series = series, seriesNumber = number)
        val d = lib(part(3, "2007"), part(9, "1999"), part(1, "2005-03-01"), part(2, "2006"))
        val books = d.items.filter { it.book.id != 9L }
        // Numbered as they stand. Numbers that already agree with that order stay: these are volumes 2 and 5.
        assertEquals(mapOf(3L to "1", 1L to "2", 2L to "3"), books.numbers())
        assertEquals(mapOf(8L to "2", 7L to "5"), listOf(part(8, "2001", "2"), part(7, "2000", "5")).numbers())
        assertEquals(mapOf(7L to "1", 8L to "2"), listOf(part(7, "2000", "5"), part(8, "2001", "2")).numbers())
        assertEquals(mapOf(7L to "1", 8L to "2"), listOf(part(7, "2000", "2"), part(8, "2001")).numbers())

        val made = d.makeSeries(" Septimus Heap ", mapOf(1L to "1", 2L to "2", 3L to " "))
        assertEquals(listOf("Septimus Heap", null, true), made.of(3).let { listOf(it.series, it.seriesNumber, it.dirty) })
        assertNull(made.of(9).series)
        // One stack where the first of them was, in reading order; unnumbered books last.
        assertEquals(listOf(listOf(1L, 2L, 3L), listOf(9L)), made.items.stacks().map { s -> s.map { it.book.id } })
        assertEquals(4, made.makeSeries("", mapOf(1L to "", 2L to "", 3L to "")).items.stacks().size)
    }

    @Test
    fun theAmazonLinkStaysOnThePhone() {
        val found = book(1).copy(amazon = "https://www.amazon.in/dp/0747594147")
        val added = lib().add(found, Status.WANT, null, null, today)
        assertEquals(found.amazon, added.items.single().amazon)
        // The server's list does not carry it.
        val synced = added.sent(added.items.single(), 10).merge(listOf(item(1)))
        assertEquals(found.amazon, synced.items.single().amazon)
        assertEquals(found.amazon, LibraryJson.decode(LibraryJson.encode(synced)).items.single().amazon)
        assertEquals("https://www.amazon.in/s?i=stripbooks&k=Book+1+Someone", book(1).amazonSearch)
    }

    @Test
    fun accessCode() {
        val d = lib(item(1)).withCode(" code-of-\u200bann\n")
        assertEquals("code-of-ann", d.code)
        assertEquals(LibraryData(owner = "other", code = "code-of-ann"), d.emptyFor("other"))
        // Saved before there were codes.
        assertEquals("", LibraryJson.decode("""{"items":[],"deleted":[],"scans":[]}""".toByteArray()).code)
    }

    @Test
    fun photoOnlyWhenTheTextIsNotEnough() {
        val none = Match(-1, emptyList(), null, null, photo = true)
        val unsure = Match(2, listOf(book(1)), null, null, photo = true)
        val byPhoto = Match(4, listOf(book(2)), null, null)
        val jpeg = byteArrayOf(1)
        val sure = unsure.copy(photo = false)
        assertEquals(sure, lookUp({ sure }, { error("not wanted") }, { error("not wanted") }))
        assertEquals(byPhoto, lookUp({ unsure }, { jpeg }, { byPhoto }))
        assertEquals(none, lookUp({ none }, { null }, { byPhoto })) // an old scan without a photo
        // The photo said nothing: keep what the text gave, and the title for searching.
        assertEquals(none.copy(title = "Carl"), lookUp({ none }, { jpeg }, { Match(-1, emptyList(), null, null, title = "Carl") }))
        assertEquals(unsure, lookUp({ unsure }, { jpeg }, { throw IOException() }))
        assertEquals(none, lookUp({ none }, { jpeg }, { throw Refused(500) }))
        assertThrows(IOException::class.java) { lookUp({ none }, { jpeg }, { throw IOException() }) } // asked again later
        assertEquals(true to "Carl", LibraryJson.match(JSONObject("""{"stage":-1,"candidates":[],"photo":true,"title":"Carl"}""")).let { it.photo to it.title })
    }

    @Test
    fun survivesTheDisk() {
        val scan = Scan("s1", "9780553565690", listOf(Block("ROBIN HOBB", .1f, .2f, .07f)), 5, Match(2, listOf(book(9)), "Farseer", "3", title = "Quest"))
        val full = Book(1, "T", "s", listOf("A", "B"), "d", "1997", 300, listOf("Fantasy"), 4.5, "https://x/y.jpg")
        val d = LibraryData(
            listOf(Item(full, null, Status.READING, 12, 4, today, null, "Farseer", "3", true), item(2)),
            setOf(4L), listOf(scan, Scan("s2", null, emptyList(), 6)), "owner", "code-of-ann",
        )
        assertEquals(d, LibraryJson.decode(LibraryJson.encode(d)))
    }

    @Test
    fun readsTheServer() {
        val s = """[{"id":7,"bookId":3,"status":"on_hold","currentPage":0,"rating":null,"startedOn":"2026-01-02","finishedOn":null,"series":null,"seriesNumber":"2",
            "book":{"bookId":3,"title":"Circe","authors":["Madeline Miller"],"genres":[],"pages":393}}]"""
        val i = LibraryJson.shelf(s).single()
        assertEquals(Item(Book(3, "Circe", authors = listOf("Madeline Miller"), pages = 393), 7, Status.ON_HOLD, started = LocalDate.of(2026, 1, 2), seriesNumber = "2"), i)
        // Everything personal is sent, and an empty text clears a value.
        val body = LibraryJson.personal(i)
        assertEquals("on_hold", body.getString("status"))
        assertEquals("" to "", body.getString("finishedOn") to body.getString("series"))
        assertEquals(0 to 0, body.getInt("rating") to body.getInt("currentPage"))
    }
}
