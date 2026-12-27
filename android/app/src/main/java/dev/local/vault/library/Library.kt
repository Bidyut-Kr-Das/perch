package dev.local.vault.library

import dev.local.vault.net.Refused
import java.io.IOException
import java.net.URLEncoder
import java.text.Normalizer
import java.time.LocalDate
import org.json.JSONArray
import org.json.JSONObject

/** Details of a book, the same for everyone. They come from the server and are never edited here. */
data class Book(
    val id: Long,
    val title: String,
    val subtitle: String = "",
    val authors: List<String> = emptyList(),
    val description: String = "",
    val published: String = "", // YYYY, YYYY-MM or YYYY-MM-DD
    val pages: Int = 0,
    val genres: List<String> = emptyList(),
    val rating: Double = 0.0,
    val coverUrl: String = "",
    val amazon: String = "", // only right after a search
) {
    /** For when the exact page is not known. */
    val amazonSearch get() = "https://www.amazon.in/s?i=stripbooks&k=" + URLEncoder.encode("$title ${authors.firstOrNull().orEmpty()}".trim(), "UTF-8")
}

enum class Status(val label: String) {
    WANT("Want to read"), READING("Reading"), READ("Read"), ON_HOLD("On hold"), DROPPED("Dropped");

    val wire get() = name.lowercase()
}

/** This person's copy of a book. [id] is the server's, null until it was sent. [dirty] means the server has not seen the latest. */
data class Item(
    val book: Book,
    val id: Long?,
    val status: Status,
    val page: Int? = null,
    val rating: Int? = null,
    val started: LocalDate? = null,
    val finished: LocalDate? = null,
    val series: String? = null,
    val seriesNumber: String? = null,
    val dirty: Boolean = false,
    /** The address of another cover, when the reader picked one. */
    val cover: String? = null,
    /** The page of this very edition. shortcut: only on this phone, another phone finds it again; needs a column on the server to follow the reader. */
    val amazon: String? = null,
    /** False: on the wishlist. */
    val owned: Boolean = false,
) {
    /** The book with the cover to show. */
    val art get() = if (cover == null) book else book.copy(coverUrl = cover)

    /** Fills in the dates nobody should have to type. The server follows the same rules. */
    fun withStatus(s: Status, today: LocalDate) = copy(
        status = s,
        // Reading it once more starts at the front.
        page = page.takeUnless { s == Status.READING && status == Status.READ && book.pages in 1..(page ?: 0) },
        started = if (s == Status.READING) started ?: today else started,
        finished = when { s != Status.READ -> null; status != Status.READ -> finished ?: today; else -> finished },
        dirty = true,
    )

    /** Takes over what only the server knew, for a book that turned out to be there already. */
    fun fill(there: Item) = copy(
        page = page ?: there.page, rating = rating ?: there.rating, started = started ?: there.started,
        finished = finished ?: there.finished.takeIf { status == Status.READ },
        series = series ?: there.series, seriesNumber = seriesNumber ?: there.seriesNumber, cover = cover ?: there.cover, owned = owned || there.owned,
    )

    /** Turning pages means reading, and the last page means read. */
    fun withPage(p: Int, today: LocalDate): Item {
        val page = (if (book.pages > 0) p.coerceAtMost(book.pages) else p).coerceAtLeast(0)
        val moved = when {
            book.pages in 1..page -> withStatus(Status.READ, today)
            page > 0 && status != Status.READING -> withStatus(Status.READING, today)
            else -> this
        }
        return moved.copy(page = page.takeIf { it > 0 }, dirty = true)
    }
}

/** One line of text on a cover; positions are fractions of the cover's height or width. */
data class Block(val text: String, val top: Float, val left: Float, val height: Float)

/**
 * What the server made of a scan. [stage] -1 means nothing found. [photo]: the text said too little, the server would
 * like to see the cover. [title] is what it read off that photo.
 */
data class Match(val stage: Int, val books: List<Book>, val series: String?, val seriesNumber: String?, val photo: Boolean = false, val title: String? = null)

/** Asks with the text first, and shows the photo only when the server wants it. The better of the two answers wins. */
fun lookUp(byText: () -> Match, photo: () -> ByteArray?, byPhoto: (ByteArray) -> Match): Match {
    val first = byText()
    val jpeg = (if (first.photo) photo() else null) ?: return first
    val second = try { byPhoto(jpeg) } catch (e: IOException) {
        if (first.books.isEmpty()) throw e // nothing to show yet, so it is worth asking again later
        return first
    } catch (e: Refused) {
        return first
    }
    return if (second.books.isEmpty()) first.copy(title = second.title) else second
}

/** A cover scanned without internet. [match] arrives later; the reader then confirms it. */
data class Scan(val id: String, val barcode: String?, val blocks: List<Block>, val at: Long, val match: Match? = null)

/**
 * Everything the Library keeps on the phone. [deleted] are server ids still to be deleted there.
 * [owner] ties it to one Library key, so another person's restored backup never shows this one's books.
 * [code] is the access code the server's owner gave this person.
 */
data class LibraryData(
    val items: List<Item> = emptyList(),
    val deleted: Set<Long> = emptySet(),
    val scans: List<Scan> = emptyList(),
    val owner: String = "",
    val code: String = "",
    /** Pages read per day. shortcut: only on this phone; needs a table on the server to follow the reader. */
    val days: Map<LocalDate, Int> = emptyMap(),
) {
    /** Sets the page, and counts the pages turned today. Going back takes them off again, but never below nothing. */
    fun turn(bookId: Long, page: Int, today: LocalDate): LibraryData {
        val was = items.firstOrNull { it.book.id == bookId } ?: return this
        val now = was.withPage(page, today)
        val read = ((days[today] ?: 0) + (now.page ?: 0) - (was.page ?: 0)).coerceAtLeast(0)
        return update(bookId) { now }.copy(days = if (read > 0) days + (today to read) else days - today)
    }

    /** Only what can go into a request header is kept; a pasted code can bring spaces and line breaks. */
    fun withCode(typed: String) = copy(code = typed.filter { it in '!'..'~' })

    /** For another Library on this phone. The access code belongs to the person, so it stays. */
    fun emptyFor(owner: String) = LibraryData(owner = owner, code = code)

    fun update(bookId: Long, f: (Item) -> Item) = copy(items = items.map { if (it.book.id == bookId) f(it) else it })

    /** New at the front. A book that is already here only changes its status. Added as Read gets no finish date: that was some earlier day. */
    fun add(b: Book, s: Status, series: String?, number: String?, today: LocalDate) =
        if (items.any { it.book.id == b.id }) update(b.id) { if (it.status == s) it else it.withStatus(s, today) }
        else copy(items = listOf(Item(b, null, s, started = today.takeIf { s == Status.READING }, series = series, seriesNumber = number, dirty = true, amazon = b.amazon.ifEmpty { null })) + items)

    fun remove(bookId: Long) = copy(
        items = items.filterNot { it.book.id == bookId },
        deleted = deleted + items.filter { it.book.id == bookId }.mapNotNull { it.id },
    )

    /** Undo of [remove]. Always sent again, because the delete may be on its way to the server at this very moment. */
    fun restore(i: Item) =
        if (items.any { it.book.id == i.book.id }) this
        else copy(items = listOf(i.copy(id = i.id?.takeIf { it in deleted }, dirty = true)) + items, deleted = deleted - setOfNotNull(i.id))

    /** [i] as it was sent has reached the server as [serverId]. Edits made meanwhile stay unsent. */
    fun sent(i: Item, serverId: Long) =
        if (items.none { it.book.id == i.book.id }) copy(deleted = deleted + serverId)
        else update(i.book.id) { now -> now.copy(id = serverId, dirty = now.copy(id = i.id) != i) }.copy(deleted = deleted - serverId)

    /** Books by id, with their numbers. An empty name takes them out of their series. */
    fun makeSeries(name: String, numbers: Map<Long, String>) = copy(items = items.map { i ->
        numbers[i.book.id]?.let { n -> i.copy(series = name.trim().ifEmpty { null }, seriesNumber = n.trim().ifEmpty { null }, dirty = true) } ?: i
    })

    /** The server's list wins, except over changes it has not seen yet. */
    fun merge(server: List<Item>): LibraryData {
        val mine = items.associateBy { it.book.id }
        val theirs = server.filterNot { it.id in deleted }.map { s -> mine[s.book.id].let { m -> if (m?.dirty == true) m.copy(id = s.id, book = s.book) else s.copy(amazon = m?.amazon) } }
        val known = theirs.map { it.book.id }.toSet()
        return copy(items = items.filter { it.dirty && it.book.id !in known }.map { it.copy(id = null) } + theirs)
    }
}

/** Days in a row with pages, up to [today], or up to yesterday as long as today has none yet; and the longest there ever was. */
fun Map<LocalDate, Int>.streak(today: LocalDate): Pair<Int, Int> {
    fun back(from: LocalDate) = generateSequence(from) { it.minusDays(1) }.takeWhile { it in this }.count()
    return back(if (today in this) today else today.minusDays(1)) to (keys.filter { it.plusDays(1) !in this }.maxOfOrNull(::back) ?: 0)
}

/** What stands in one place on a shelf: a book, or the books of the series [name] in reading order. */
data class Stack(val name: String?, val books: List<Item>)

val Item.seriesKey get() = series?.trim()?.lowercase()?.ifEmpty { null }

private val marks = Regex("[\\p{M}'\u2019.]+")
private val gaps = Regex("[^\\p{L}\\p{N}]+")

/** Lower case, without accents, one space before every word. */
private fun plain(s: String) = " " + Normalizer.normalize(s.lowercase(), Normalizer.Form.NFD).replace(marks, "").replace(gaps, " ").trim()

/**
 * The shelves. Without a search every book that is not being read (those stand in the light, on top), a series as one.
 * Every word of [query] must begin a word of the title, author, series or status. A search that finds only some books of a
 * series shows just those. Titles that begin with the search come first. [status] and [owned] narrow it down like a search does.
 */
fun List<Item>.shelved(query: String = "", status: Status? = null, owned: Boolean? = null): List<Stack> {
    val words = plain(query).trim().split(' ').filter { it.isNotEmpty() }
    val searching = words.isNotEmpty() || status != null || owned != null
    val found = if (!searching) filter { it.status != Status.READING } else filter { i ->
        (status == null || i.status == status) && (owned == null || i.owned == owned) && (words.isEmpty() || plain("${i.book.title} ${i.book.authors.joinToString(" ")} ${i.series.orEmpty()} ${i.status.label}").let { h -> words.all { " $it" in h } })
    }
    val size = groupingBy { it.seriesKey }.eachCount()
    val out = found.groupBy { i -> i.seriesKey?.takeIf { size[it]!! > 1 } ?: i.book.id }.values.flatMap { s ->
        val whole = s[0].seriesKey?.takeIf { size[it]!! > 1 }
        if (whole == null || searching && s.size < size[whole]!!) s.map { Stack(null, listOf(it)) } else s.inOrder().let { listOf(Stack(it[0].series!!.trim(), it)) }
    }
    val start = words.joinToString(" ", " ")
    return if (words.isEmpty()) out else out.sortedByDescending { plain(it.name ?: it.books[0].book.title).startsWith(start) }
}

/** The words all [titles] begin with: "Harry Potter and the ..." gives "Harry Potter". */
fun sharedName(titles: List<String>): String {
    val w = titles.map { it.split(' ') }
    val n = w.minOf { it.size }.let { m -> (0 until m).firstOrNull { i -> w.any { it[i] != w[0][i] } } ?: m }
    return w[0].take(n).dropLastWhile { it.lowercase() in setOf("and", "the", "of", "a", "an", "in", "to", "&") }.joinToString(" ").trimEnd(':', ',')
}

fun List<Item>.inOrder() = sortedWith(compareBy({ it.seriesNumber?.toFloatOrNull() ?: Float.MAX_VALUE }, { it.book.published.ifEmpty { "9999" } }))

/** The number of each book when they are read in this order: their own as long as those agree with it, else 1, 2, 3. */
fun List<Item>.numbers(): Map<Long, String> {
    val own = mapNotNull { it.seriesNumber?.toFloatOrNull() }
    val agree = own.size == size && own.zipWithNext().all { (a, b) -> a < b }
    return withIndex().associate { (n, i) -> i.book.id to if (agree) i.seriesNumber!! else "${n + 1}" }
}

object LibraryJson {
    fun encode(d: LibraryData): ByteArray = JSONObject()
        .put("items", JSONArray(d.items.map(::item))).put("deleted", JSONArray(d.deleted.toList()))
        .put("scans", JSONArray(d.scans.map(::scan))).put("owner", d.owner).put("code", d.code)
        .put("days", JSONObject().also { o -> d.days.forEach { (day, n) -> o.put(day.toString(), n) } })
        .toString().toByteArray()

    fun decode(b: ByteArray): LibraryData {
        val o = JSONObject(String(b))
        return LibraryData(
            o.getJSONArray("items").objects(::item), o.getJSONArray("deleted").let { a -> (0 until a.length()).map(a::getLong).toSet() },
            o.getJSONArray("scans").objects(::scan), o.optString("owner"), o.optString("code"),
            // Not in files from before 0.5.
            o.optJSONObject("days")?.let { a -> a.keys().asSequence().associate { LocalDate.parse(it) to a.getInt(it) } }.orEmpty(),
        )
    }

    /** The server's answer to GET /v1/library. */
    fun shelf(json: String): List<Item> = JSONArray(json).objects(::item)

    fun shelfItem(json: String): Item = item(JSONObject(json))

    /** What POST /v1/library/{id} takes: everything personal, where an empty text or 0 clears the value. */
    fun personal(i: Item): JSONObject = JSONObject()
        .put("status", i.status.wire).put("currentPage", i.page ?: 0).put("rating", i.rating ?: 0)
        .put("startedOn", i.started?.toString().orEmpty()).put("finishedOn", i.finished?.toString().orEmpty())
        .put("series", i.series.orEmpty()).put("seriesNumber", i.seriesNumber.orEmpty()).put("cover", i.cover.orEmpty()).put("owned", i.owned)

    fun blocks(b: List<Block>) = JSONArray(b.map {
        JSONObject().put("text", it.text).put("top", it.top.toDouble()).put("left", it.left.toDouble()).put("height", it.height.toDouble())
    })

    fun match(o: JSONObject) = Match(o.getInt("stage"), o.getJSONArray("candidates").objects(::book), o.text("series"), o.text("seriesNumber"), o.optBoolean("photo"), o.text("title"))

    private fun item(i: Item) = personal(i).put("id", i.id ?: JSONObject.NULL).put("dirty", i.dirty).put("amazon", i.amazon.orEmpty()).put("book", book(i.book))

    private fun item(o: JSONObject) = Item(
        book(o.getJSONObject("book")), if (o.isNull("id")) null else o.getLong("id"),
        Status.entries.firstOrNull { it.wire == o.getString("status") } ?: Status.WANT,
        o.optInt("currentPage").takeIf { it > 0 }, o.optInt("rating").takeIf { it > 0 },
        o.text("startedOn")?.let(LocalDate::parse), o.text("finishedOn")?.let(LocalDate::parse),
        o.text("series"), o.text("seriesNumber"), o.optBoolean("dirty"), o.text("cover"), o.text("amazon"), o.optBoolean("owned"),
    )

    private fun book(b: Book) = JSONObject().put("bookId", b.id).put("title", b.title).put("subtitle", b.subtitle)
        .put("authors", JSONArray(b.authors)).put("description", b.description).put("published", b.published)
        .put("pages", b.pages).put("genres", JSONArray(b.genres)).put("rating", b.rating).put("coverUrl", b.coverUrl).put("amazon", b.amazon)

    private fun book(o: JSONObject) = Book(
        o.getLong("bookId"), o.getString("title"), o.optString("subtitle"), o.strings("authors"), o.optString("description"),
        o.optString("published"), o.optInt("pages"), o.strings("genres"), o.optDouble("rating", 0.0), o.optString("coverUrl"), o.optString("amazon"),
    )

    private fun scan(s: Scan) = JSONObject().put("id", s.id).put("barcode", s.barcode ?: JSONObject.NULL).put("blocks", blocks(s.blocks)).put("at", s.at)
        .put("match", s.match?.let {
            JSONObject().put("stage", it.stage).put("candidates", JSONArray(it.books.map(::book))).put("series", it.series.orEmpty()).put("seriesNumber", it.seriesNumber.orEmpty()).put("title", it.title.orEmpty())
        } ?: JSONObject.NULL)

    private fun scan(o: JSONObject) = Scan(
        o.getString("id"), o.text("barcode"),
        o.getJSONArray("blocks").objects { Block(it.getString("text"), it.getDouble("top").toFloat(), it.getDouble("left").toFloat(), it.getDouble("height").toFloat()) },
        o.getLong("at"), o.optJSONObject("match")?.let(::match),
    )

    /** Null for a missing, null or empty text. */
    private fun JSONObject.text(k: String) = if (isNull(k)) null else optString(k).ifEmpty { null }
    private fun JSONObject.strings(k: String) = optJSONArray(k)?.let { a -> (0 until a.length()).map(a::getString) }.orEmpty()
    private fun <T> JSONArray.objects(f: (JSONObject) -> T) = (0 until length()).map { f(getJSONObject(it)) }
}
