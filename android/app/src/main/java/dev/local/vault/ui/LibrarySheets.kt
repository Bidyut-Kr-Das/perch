package dev.local.vault.ui

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.widget.Toast
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.gestures.horizontalDrag
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.SnapshotStateList
import androidx.compose.runtime.toMutableStateList
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import dev.local.vault.library
import dev.local.vault.library.Block
import dev.local.vault.library.Book
import dev.local.vault.library.Item
import dev.local.vault.library.Match
import dev.local.vault.library.Status
import dev.local.vault.library.inOrder
import dev.local.vault.library.numbers
import java.io.IOException
import java.time.LocalDate
import kotlin.math.roundToInt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** A book in the Library: status, page and rating are one tap each; the rest is under Advanced. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun BookSheet(bookId: Long, close: () -> Unit, say: Say) {
    val lib = LocalContext.current.library
    val p = LocalP.current
    val haptic = LocalHapticFeedback.current
    val i = lib.data.items.firstOrNull { it.book.id == bookId }
    if (i == null) { LaunchedEffect(Unit) { close() }; return }
    val b = i.book
    var about by remember { mutableStateOf(false) }
    var advanced by remember { mutableStateOf(false) }
    var picking by remember { mutableStateOf(false) }
    fun edit(f: (Item) -> Item) = lib.edit { d -> d.update(bookId, f) }
    val today = LocalDate.now()

    Column(Modifier.heightIn(max = 640.dp).verticalScroll(rememberScrollState()).animateContentSize(calm())) {
        Row {
            Box(Modifier.press({ picking = !picking }).semantics(mergeDescendants = true) { contentDescription = "Change cover"; role = Role.Button }) {
                Cover(i.art, 96.dp)
                Box(Modifier.align(Alignment.BottomEnd).padding(5.dp).size(26.dp).clip(CircleShape).background(Color.Black.copy(alpha = 0.6f)), contentAlignment = Alignment.Center) {
                    GlyphIcon(Glyph.PHOTO, Color.White, size = 15.dp)
                }
            }
            Spacer(Modifier.width(16.dp))
            Column(Modifier.weight(1f)) {
                T(b.title, size = 21.sp, weight = 700, lines = 3)
                Gap(4)
                T(authorsOf(b), size = 14.sp, color = p.muted, lines = 2)
                seriesOf(i.series, i.seriesNumber)?.let { T(it, size = 14.sp, color = p.muted, lines = 1) }
                Gap(10)
                Row(verticalAlignment = Alignment.CenterVertically) {
                    T(listOfNotNull(b.published.take(4).ifEmpty { null }, b.pages.takeIf { it > 0 }?.let { "$it pages" }).joinToString(" · "), size = 13.sp, color = p.muted)
                    if (b.description.isNotEmpty()) { Spacer(Modifier.width(10.dp)); InfoDot(about, "About this book") { about = !about } }
                }
            }
        }
        if (picking) {
            Gap(14)
            CoverChoices(bookId, i.art.coverUrl) { url ->
                haptic.performHapticFeedback(HapticFeedbackType.SegmentTick)
                edit { it.copy(cover = url.takeIf { u -> u != b.coverUrl }, dirty = true) }
            }
        }
        if (about) { Gap(14); T(b.description, size = 14.sp, color = p.muted) }
        Gap(20)
        // All five on one line on a normal screen; a small screen or large text wraps them.
        FlowRow(horizontalArrangement = Arrangement.spacedBy(5.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Status.entries.forEach { s -> Pick(if (s == Status.WANT) "Want" else s.label, i.status == s, pad = 10.dp) { if (i.status != s) edit { it.withStatus(s, today) } } }
        }
        Gap(6)
        Row2(gap = 5.dp) {
            Ownership.forEach { (label, o) -> Pick(label, i.owned == o, pad = 10.dp) { if (i.owned != o) edit { it.copy(owned = o, dirty = true) } } }
        }
        if (i.status == Status.READING || i.page != null) {
            Gap(20)
            Progress(i.page ?: 0, b.pages) { n ->
                val done = b.pages in 1..n && i.status != Status.READ
                edit { it.withPage(n, today) }
                if (done) {
                    haptic.performHapticFeedback(HapticFeedbackType.Confirm)
                    say("Finished", "Undo" to { edit { i.copy(id = it.id, dirty = true) } })
                }
            }
        }
        Gap(18)
        Row {
            (1..5).forEach { n ->
                val on = n <= (i.rating ?: 0)
                Box(Modifier.press({
                    haptic.performHapticFeedback(HapticFeedbackType.SegmentTick)
                    edit { it.copy(rating = if (it.rating == n) null else n, dirty = true) }
                }).padding(end = 10.dp, top = 4.dp, bottom = 4.dp).semantics { contentDescription = "$n stars" }) {
                    GlyphIcon(Glyph.STAR, if (on) Amber else p.muted.copy(alpha = 0.5f), size = 30.dp, fill = on)
                }
            }
        }
        val ctx = LocalContext.current
        // A book that came without its Amazon page: found while you look at it.
        LaunchedEffect(bookId) {
            if (i.amazon == null) try {
                val url = withContext(Dispatchers.IO) { lib.ask { it.amazon(bookId) } }
                if (url.isNotEmpty()) lib.edit { d -> d.update(bookId) { it.copy(amazon = url) } }
            } catch (e: IOException) { }
        }
        Gap(18)
        Button("Buy on Amazon", Modifier.fillMaxWidth(), quiet = true) { ctx.visit(i.amazon ?: b.amazonSearch) }
        Gap(8)
        T(if (advanced) "Less" else "Advanced", Modifier.press({ advanced = !advanced }).padding(vertical = 8.dp), size = 14.sp, color = p.muted, weight = 500)
        if (advanced) Advanced(i, ::edit) {
            close()
            lib.edit { it.remove(bookId) }
            say("Removed ${b.title}", "Undo" to { lib.edit { it.restore(i) } })
        }
    }
}

@Composable
private fun Advanced(i: Item, edit: ((Item) -> Item) -> Unit, remove: () -> Unit) {
    val ctx = LocalContext.current
    val p = LocalP.current
    @Composable
    fun Day(label: String, d: LocalDate?, set: (LocalDate?) -> Unit) = Row(Modifier.fillMaxWidth().padding(vertical = 5.dp), verticalAlignment = Alignment.CenterVertically) {
        T(label, Modifier.weight(1f), color = p.muted)
        if (d != null) Chip("×", filled = false) { set(null) }
        Spacer(Modifier.width(6.dp))
        Chip(d?.let { "${shortDate(it)}, ${it.year}" } ?: "Set", filled = d != null) { pickDate(ctx, d ?: LocalDate.now()) { set(it) } }
    }
    Day("Started", i.started) { d -> edit { it.copy(started = d, dirty = true) } }
    Day("Finished", i.finished) { d -> edit { it.copy(finished = d, dirty = true) } }
    Gap(8)
    var series by remember { mutableStateOf(TextFieldValue(i.series.orEmpty())) }
    var number by remember { mutableStateOf(TextFieldValue(i.seriesNumber.orEmpty())) }
    // Saved as you type; the server trims nothing, so blanks count as empty here.
    fun save() = edit { it.copy(series = series.text.trim().ifEmpty { null }, seriesNumber = number.text.trim().ifEmpty { null }, dirty = true) }
    Row2 {
        Field(series, { if (it.text.length <= 100) { val changed = it.text != series.text; series = it; if (changed) save() } }, "Series", Modifier.weight(1f))
        Field(number, { if (it.text.length <= 10) { val changed = it.text != number.text; number = it; if (changed) save() } }, "No.", Modifier.width(84.dp))
    }
    Gap(14)
    Button("Remove from Library", Modifier.fillMaxWidth(), quiet = true, onClick = remove)
}

/** Drag the bar, or tap the number to type the exact page. */
@Composable
private fun Progress(page: Int, pages: Int, set: (Int) -> Unit) {
    val p = LocalP.current
    val haptic = LocalHapticFeedback.current
    val save by rememberUpdatedState(set) // the gesture below outlives many edits of the book
    var drag by remember { mutableStateOf<Int?>(null) }
    var typing by remember { mutableStateOf(false) }
    val now = drag ?: page
    if (typing) {
        var v by remember { mutableStateOf(TextFieldValue(if (page > 0) "$page" else "", TextRange(0, "$page".length))) }
        val focus = remember { FocusRequester() }
        LaunchedEffect(Unit) { runCatching { focus.requestFocus() } }
        val done = { v.text.toIntOrNull()?.let(set); typing = false }
        Row2 {
            Field(v, { if (it.text.length <= 5 && it.text.all(Char::isDigit)) v = it }, "Page", Modifier.weight(1f), numeric = true, focus = focus, onDone = done)
            Button("Save", Modifier.width(96.dp), onClick = done)
        }
        return
    }
    Row(Modifier.press({ typing = true }), verticalAlignment = Alignment.Bottom) {
        Num("$now", 40.sp)
        Spacer(Modifier.width(8.dp))
        T(if (pages > 0) "of $pages" else "page", Modifier.padding(bottom = 6.dp), color = p.muted)
    }
    if (pages > 0) {
        Gap(4)
        val part by animateFloatAsState(now.toFloat() / pages, if (drag == null) calm() else androidx.compose.animation.core.snap(), label = "page")
        Box(
            // Taller than it looks, so a thumb finds it.
            Modifier.fillMaxWidth().height(36.dp).semantics { contentDescription = "Page $now of $pages" }.pointerInput(pages) {
                awaitEachGesture {
                    val down = awaitFirstDown()
                    down.consume()
                    fun at(x: Float) { drag = ((x / size.width).coerceIn(0f, 1f) * pages).roundToInt() }
                    at(down.position.x)
                    haptic.performHapticFeedback(HapticFeedbackType.SegmentTick)
                    // Not finished means the sheet took over to scroll, and then the page stays as it was.
                    if (horizontalDrag(down.id) { it.consume(); at(it.position.x) }) drag?.let(save)
                    drag = null
                }
            },
            contentAlignment = Alignment.CenterStart,
        ) {
            Box(Modifier.fillMaxWidth().height(10.dp).clip(RoundedCornerShape(5.dp)).background(p.raised)) {
                Box(Modifier.fillMaxWidth(part.coerceIn(0f, 1f)).fillMaxHeight().clip(RoundedCornerShape(5.dp)).background(Amber))
            }
        }
    }
}

/**
 * Opens an Amazon page in the Amazon app, else in the browser. The app takes its https links too,
 * but sends those of a book on to the browser; the ones with its own scheme it keeps.
 */
private fun Context.visit(url: String) {
    for (link in listOf(url.replaceFirst("https", "com.amazon.mobile.shopping.web"), url)) try {
        return startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(link)))
    } catch (e: ActivityNotFoundException) { }
    Toast.makeText(this, "No browser", Toast.LENGTH_LONG).show()
}

/** The books of one series, in order. */
@Composable
fun SeriesSheet(name: String, sheet: (SheetKind) -> Unit, close: () -> Unit, say: Say) {
    val lib = LocalContext.current.library
    val p = LocalP.current
    val books = lib.data.items.filter { it.series?.trim().equals(name, ignoreCase = true) }.inOrder()
    if (books.isEmpty()) { LaunchedEffect(Unit) { close() }; return }
    Column(Modifier.heightIn(max = 640.dp).verticalScroll(rememberScrollState())) {
        T(name, size = 24.sp, weight = 700, lines = 2)
        Gap(16)
        books.chunked(3).forEach { row ->
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                repeat(3) { n ->
                    Column(Modifier.weight(1f)) {
                        row.getOrNull(n)?.let { i ->
                            Column(Modifier.press({ sheet(SheetKind.BookPage(i.book.id)) })) {
                                BoxWithConstraints { Cover(i.art, maxWidth) }
                                Gap(6)
                                T(i.book.title, size = 13.sp, weight = 600, lines = 1)
                                T(i.status.label, size = 12.sp, color = p.muted, lines = 1)
                            }
                        }
                    }
                }
            }
            Gap(16)
        }
        Row2 {
            Button("Edit", Modifier.weight(1f), quiet = true) { sheet(SheetKind.MakeSeries(books.map { it.book.id }.toSet())) }
            Button("Ungroup", Modifier.weight(1f), quiet = true) {
                close()
                lib.edit { d -> d.makeSeries("", books.associate { it.book.id to "" }) }
                say("Ungrouped $name", "Undo" to { lib.edit { d -> d.makeSeries(name, books.associate { it.book.id to it.seriesNumber.orEmpty() }) } })
            }
        }
    }
}

/** One name for the chosen books, in the order you drag them to. */
@Composable
fun MakeSeriesSheet(ids: Set<Long>, close: () -> Unit, say: Say) {
    val lib = LocalContext.current.library
    val books = remember {
        ids.mapNotNull { id -> lib.data.items.firstOrNull { it.book.id == id } }.sortedBy { it.seriesNumber?.toFloatOrNull() ?: Float.MAX_VALUE }.toMutableStateList()
    }
    var name by remember {
        val known = books.mapNotNull { it.series }.groupingBy { it }.eachCount().maxByOrNull { it.value }?.key.orEmpty()
        mutableStateOf(TextFieldValue(known, TextRange(known.length)))
    }
    Column(Modifier.heightIn(max = 640.dp)) {
        T("Series", size = 24.sp, weight = 700)
        Gap(14)
        Field(name, { if (it.text.length <= 100) name = it }, "Name")
        Gap(14)
        Box(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState())) { Reorder(books) }
        Gap(14)
        Button("Save", Modifier.fillMaxWidth(), enabled = name.text.isNotBlank()) {
            lib.edit { d -> d.makeSeries(name.text, books.numbers()) }
            close()
            say("Saved", null)
        }
    }
}

/**
 * Books you put in order by dragging: at once by the handle, or anywhere after a long press.
 * shortcut: the list does not scroll by itself at its edge, so a book moves about seven places in one drag.
 */
@Composable
private fun Reorder(books: SnapshotStateList<Item>) {
    val p = LocalP.current
    val haptic = LocalHapticFeedback.current
    val step = with(LocalDensity.current) { 68.dp.toPx() }
    var held by remember { mutableStateOf<Long?>(null) }
    var pull by remember { mutableFloatStateOf(0f) }
    fun move(id: Long, by: Int): Boolean {
        val at = books.indexOfFirst { it.book.id == id }
        if (at + by !in books.indices) return false
        books.add(at + by, books.removeAt(at))
        return true
    }
    fun drag(id: Long, by: Float) {
        pull += by
        while (pull > step / 2 && move(id, 1)) { pull -= step; haptic.performHapticFeedback(HapticFeedbackType.SegmentTick) }
        while (pull < -step / 2 && move(id, -1)) { pull += step; haptic.performHapticFeedback(HapticFeedbackType.SegmentTick) }
        // Past the first and the last place it only gives a little.
        pull = pull.coerceIn(-step * 0.6f, step * 0.6f)
    }
    Box(Modifier.fillMaxWidth().height(68.dp * books.size)) {
        books.sortedBy { it.book.id }.forEach { i ->
            val id = i.book.id
            key(id) {
                val mine = held == id
                val y by animateFloatAsState(books.indexOf(i) * step + if (mine) pull else 0f, if (mine) snap() else calm(), label = "place")
                val start = { _: Offset -> held = id; pull = 0f; haptic.performHapticFeedback(HapticFeedbackType.LongPress) }
                val end = { held = null }
                Row(
                    Modifier.zIndex(if (mine) 1f else 0f).graphicsLayer { translationY = y }.fillMaxWidth().height(64.dp)
                        .clip(RoundedCornerShape(10.dp)).background(if (mine) p.raised else p.tile)
                        .pointerInput(id) { detectDragGesturesAfterLongPress(start, end, end) { c, d -> c.consume(); drag(id, d.y) } }
                        .semantics {
                            customActions = listOf(CustomAccessibilityAction("Move up") { move(id, -1) }, CustomAccessibilityAction("Move down") { move(id, 1) })
                        },
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Spacer(Modifier.width(6.dp))
                    Cover(i.art, 36.dp)
                    T(i.book.title, Modifier.weight(1f).padding(horizontal = 12.dp), weight = 500, lines = 2)
                    Box(
                        Modifier.size(52.dp).pointerInput(id) { detectVerticalDragGestures(start, end, end) { c, d -> c.consume(); drag(id, d) } }
                            .semantics { contentDescription = "Drag ${i.book.title}" },
                        contentAlignment = Alignment.Center,
                    ) { GlyphIcon(Glyph.GRIP, p.muted, size = 22.dp) }
                }
            }
        }
    }
}

/** A queued scan: add it, look for it by title, or drop it. Then the [next] one that is ready, as several photos can be picked at once. */
@Composable
fun ConfirmSheet(scanId: String, next: (String) -> Unit, close: () -> Unit, say: Say) {
    val lib = LocalContext.current.library
    val p = LocalP.current
    val s = lib.data.scans.firstOrNull { it.id == scanId }
    if (s == null) { LaunchedEffect(Unit) { close() }; return }
    var found by remember { mutableStateOf<Match?>(null) }
    val m = found ?: s.match
    val photo = scanPhoto(scanId, 2)
    fun done() {
        val ready = lib.data.scans.firstOrNull { it.id != scanId && it.match != null }
        lib.edit { d -> d.copy(scans = d.scans.filterNot { it.id == scanId }) }
        if (ready != null) next(ready.id) else close()
    }
    if (photo != null && m?.books.isNullOrEmpty()) {
        Image(photo, "Your photo", Modifier.height(170.dp).clip(RoundedCornerShape(8.dp)))
        Gap(14)
    }
    when {
        m == null -> { T(s.guess(), size = 21.sp, weight = 700, lines = 2); Gap(6); T(if (lib.online) "Looking it up" else "Waiting for internet", color = p.muted) }
        m.books.isEmpty() -> NotFound(m.title ?: s.guess()) { found = it }
        else -> MatchCard(m, photo) { b, st, cover ->
            lib.edit { d -> d.add(b, st, m.series, m.seriesNumber, LocalDate.now()).update(b.id) { if (it.cover == cover) it else it.copy(cover = cover, dirty = true) } }
            say("Added", null)
            done()
        }
    }
    Gap(10)
    Button("Remove", Modifier.fillMaxWidth(), quiet = true, onClick = ::done)
}

/**
 * The books a scan might be. Swipe for the others; pick a status and add.
 * [photo] is the cover as it was photographed, shown until the real one arrives.
 */
@Composable
fun MatchCard(m: Match, photo: ImageBitmap? = null, add: (Book, Status, String?) -> Unit) {
    val ctx = LocalContext.current
    val lib = ctx.library
    val p = LocalP.current
    val scope = rememberCoroutineScope()
    val pager = rememberPagerState { m.books.size }
    val b = m.books[pager.currentPage]
    val mine = lib.data.items.firstOrNull { it.book.id == b.id }
    var status by remember(b.id) { mutableStateOf(mine?.status ?: Status.WANT) }
    var cover by remember(b.id) { mutableStateOf(mine?.cover) }
    var picking by remember(b.id) { mutableStateOf(false) }
    HorizontalPager(pager, pageSpacing = 20.dp) { n ->
        val c = m.books[n]
        Row {
            Cover(cover?.takeIf { c.id == b.id }?.let { c.copy(coverUrl = it) } ?: c, 92.dp, photo = photo.takeIf { n == 0 })
            Spacer(Modifier.width(16.dp))
            Column(Modifier.weight(1f)) {
                T(c.title, size = 21.sp, weight = 700, lines = 3)
                Gap(3)
                T(authorsOf(c), size = 14.sp, color = p.muted, lines = 1)
                seriesOf(m.series, m.seriesNumber)?.let { T(it, size = 14.sp, color = p.muted, lines = 1) }
                Gap(8)
                T(listOfNotNull(c.published.take(4).ifEmpty { null }, c.pages.takeIf { it > 0 }?.let { "$it pages" }).joinToString(" · "), size = 13.sp, color = p.muted)
            }
        }
    }
    Gap(8)
    Row(horizontalArrangement = Arrangement.spacedBy(22.dp)) {
        if (m.books.size > 1) T("Not this one?", Modifier.press({ scope.launch { pager.animateScrollToPage((pager.currentPage + 1) % m.books.size, animationSpec = calm()) } }).padding(vertical = 6.dp),
            size = 14.sp, color = p.muted, weight = 500)
        T("Amazon", Modifier.press({ ctx.visit(b.amazon.ifEmpty { b.amazonSearch }) }).padding(vertical = 6.dp), size = 14.sp, color = p.muted, weight = 500)
        T("Other cover", Modifier.press({ picking = !picking }).padding(vertical = 6.dp), size = 14.sp, color = p.muted, weight = 500)
    }
    if (picking) { Gap(6); CoverChoices(b.id, cover ?: b.coverUrl) { url -> cover = url.takeIf { it != b.coverUrl } } }
    Gap(12)
    Row2(gap = 6.dp) {
        listOf(Status.WANT, Status.READING, Status.READ).forEach { s -> Pick(s.label, status == s, Modifier.weight(1f)) { status = s } }
    }
    Gap(10)
    Button(when { mine == null -> "Add"; mine.status == status && mine.cover == cover -> "In your Library"; else -> "Update" }, Modifier.fillMaxWidth()) { add(b, status, cover) }
}

/** Nothing matched: the title, already filled in as read, can be corrected and searched. */
@Composable
fun NotFound(guess: String, found: (Match) -> Unit) {
    val lib = LocalContext.current.library
    val p = LocalP.current
    val scope = rememberCoroutineScope()
    var title by remember { mutableStateOf(TextFieldValue(guess, TextRange(guess.length))) }
    var note by remember { mutableStateOf("Not found") }
    var busy by remember { mutableStateOf(false) }
    fun search() {
        if (busy || title.text.isBlank()) return
        busy = true
        scope.launch {
            // Sent as a cover with only this title on it.
            val m = try {
                withContext(Dispatchers.IO) { lib.identify(null, listOf(Block(title.text.trim(), 0.4f, 0.1f, 0.2f))) }
            } catch (e: IOException) { null }
            busy = false
            if (m == null) note = "No connection" else if (m.books.isEmpty()) note = "Still not found" else found(m)
        }
    }
    T(note, size = 21.sp, weight = 700)
    Gap(14)
    Field(title, { title = it }, "Title", onDone = ::search)
    Gap(10)
    Button(if (busy) "Searching..." else "Search", Modifier.fillMaxWidth(), enabled = !busy && title.text.isNotBlank(), onClick = ::search)
}
