package dev.local.vault.ui

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.widget.Toast
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.local.vault.library
import dev.local.vault.library.Block
import dev.local.vault.library.Book
import dev.local.vault.library.Item
import dev.local.vault.library.Match
import dev.local.vault.library.Status
import java.io.IOException
import java.time.LocalDate
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** What is seldom changed: owned or on the wishlist, dates, series, and the way out. */
@Composable
fun Advanced(i: Item, edit: ((Item) -> Item) -> Unit, remove: () -> Unit) {
    val ctx = LocalContext.current
    val p = LocalP.current
    @Composable
    fun Day(label: String, d: LocalDate?, set: (LocalDate?) -> Unit) = Row(Modifier.fillMaxWidth().padding(vertical = 5.dp), verticalAlignment = Alignment.CenterVertically) {
        T(label, Modifier.weight(1f), color = p.muted)
        if (d != null) Chip("×", filled = false) { set(null) }
        Spacer(Modifier.width(6.dp))
        Chip(d?.let { "${shortDate(it)}, ${it.year}" } ?: "Set", filled = d != null) { pickDate(ctx, d ?: LocalDate.now()) { set(it) } }
    }
    Row2 {
        Ownership.forEach { (label, v) ->
            Button(label, Modifier.weight(1f).semantics { selected = i.owned == v; role = Role.RadioButton }, quiet = i.owned != v) { edit { it.copy(owned = v, dirty = true) } }
        }
    }
    Gap(10)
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

/**
 * Opens an Amazon page in the Amazon app, else in the browser. The app takes its https links too,
 * but sends those of a book on to the browser; the ones with its own scheme it keeps.
 */
fun Context.visit(url: String) {
    for (link in listOf(url.replaceFirst("https", "com.amazon.mobile.shopping.web"), url)) try {
        return startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(link)))
    } catch (e: ActivityNotFoundException) { }
    Toast.makeText(this, "No browser", Toast.LENGTH_LONG).show()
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
        m == null -> { T(if (lib.online) "Looking it up" else "Waiting for internet", size = 21.sp, weight = 700) }
        m.books.isEmpty() -> NotFound(m.title ?: s.guess()) { found = it }
        else -> return MatchCard(m, photo, ::done) { b, st, cover ->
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
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun MatchCard(m: Match, photo: ImageBitmap?, remove: () -> Unit, add: (Book, Status, String?) -> Unit) {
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
    if (picking) return CoverPicker(b, cover ?: b.coverUrl, b.amazon, { picking = false }) { url -> cover = url.takeIf { it != b.coverUrl } }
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
    Gap(16)
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (m.books.size > 1) Chip("Not this one?") { scope.launch { pager.animateScrollToPage((pager.currentPage + 1) % m.books.size, animationSpec = calm()) } }
        Chip("Other cover") { picking = true }
        Chip("Amazon") { ctx.visit(b.amazon.ifEmpty { b.amazonSearch }) }
    }
    Gap(24)
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        listOf(Status.WANT, Status.READING, Status.READ).forEach { s -> StatusBadge(s, on = status == s) { status = s } }
    }
    Gap(20)
    Button(when { mine == null -> "Add"; mine.status == status && mine.cover == cover -> "In your Library"; else -> "Update" }, Modifier.fillMaxWidth()) { add(b, status, cover) }
    Gap(10)
    Button("Remove", Modifier.fillMaxWidth(), quiet = true, onClick = remove)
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
