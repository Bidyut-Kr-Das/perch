package dev.local.vault.ui

import android.content.ClipboardManager
import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.local.vault.library
import dev.local.vault.library.Book
import dev.local.vault.library.Item
import dev.local.vault.library.Scan
import dev.local.vault.library.Status
import dev.local.vault.library.stacks
import dev.local.vault.net.Covers
import dev.local.vault.net.alike
import dev.local.vault.net.amazonLink
import dev.local.vault.net.editionCover
import dev.local.vault.net.look
import java.io.IOException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Perch's one colour: the owl's eyes. */
val Amber = Color(0xFFF5B544)

private val coverLoads = Dispatchers.IO.limitedParallelism(4)

/** A book's cover, 2 by 3. Until it is there, or when there is none, [photo] or a plain cover with the title stands in. */
@Composable
fun Cover(b: Book, width: Dp, modifier: Modifier = Modifier, photo: ImageBitmap? = null) {
    val ctx = LocalContext.current
    val px = with(LocalDensity.current) { width.roundToPx() }
    var art by remember(b.coverUrl, px) { mutableStateOf(Covers.cached(b.coverUrl, px)?.asImageBitmap()) }
    val shown = remember(b.coverUrl, px) { Animatable(if (art == null) 0f else 1f) }
    LaunchedEffect(b.coverUrl, px) {
        if (art == null && b.coverUrl.isNotEmpty()) {
            art = withContext(coverLoads) { Covers.load(ctx, b.coverUrl, px) }?.asImageBitmap()
            shown.animateTo(1f, tween(260))
        }
    }
    Box(modifier.width(width).aspectRatio(2f / 3f).clip(RoundedCornerShape(6.dp))) {
        if (shown.value < 1f || art == null) {
            if (photo != null) Image(photo, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
            else PlainCover(b.title, width)
        }
        art?.let { Image(it, b.title, Modifier.fillMaxSize().graphicsLayer { alpha = shown.value }, contentScale = ContentScale.Crop) }
    }
}

private class Choice(val url: String, val art: ImageBitmap, val look: IntArray)

/**
 * Every cover there is for a book. They appear as they arrive, so none ever moves; one that looks like another already there is left out.
 * [amazon] is the page of the reader's own edition.
 */
@Composable
fun CoverPicker(b: Book, chosen: String, amazon: String?, done: () -> Unit, pick: (String) -> Unit) {
    val ctx = LocalContext.current
    val lib = ctx.library
    val p = LocalP.current
    val scope = rememberCoroutineScope()
    val px = with(LocalDensity.current) { 120.dp.roundToPx() }
    val choices = remember(b.id) { mutableStateListOf<Choice>() }
    var loading by remember(b.id) { mutableStateOf(true) }
    var pasting by remember(b.id) { mutableStateOf(false) }
    var note by remember(b.id) { mutableStateOf<String?>(null) }
    suspend fun load(url: String) = withContext(coverLoads) { Covers.load(ctx, url, px)?.let { Choice(url, it.asImageBitmap(), it.look()) } }
    LaunchedEffect(b.id) {
        load(chosen)?.let(choices::add) // first, so that it is never the one left out
        val asked = mutableSetOf(chosen)
        var offline = false
        coroutineScope {
            fun show(urls: List<String>) = urls.filter(asked::add).forEach { url ->
                // Audiobooks, box sets and "No image" pictures are square or wide.
                launch { load(url)?.let { c -> if (c.art.width < c.art.height && choices.none { alike(it.look, c.look) }) choices += c } }
            }
            show(listOfNotNull(editionCover(amazon)))
            // Two places at once; when one fails, the other still counts.
            launch { try { show(withContext(Dispatchers.IO) { Covers.recent(b.amazonSearch) { Covers.searchAmazon(b.amazonSearch, b.title) } }) } catch (e: IOException) { } }
            launch { try { show(withContext(Dispatchers.IO) { Covers.recent("covers ${b.id}") { lib.ask { it.covers(b.id) } } }) } catch (e: IOException) { offline = true } }
        }
        if (choices.size < 2) note = if (offline) "No connection" else "No other covers"
        loading = false
    }
    fun paste() {
        val text = ctx.getSystemService(ClipboardManager::class.java).primaryClip?.getItemAt(0)?.coerceToText(ctx)?.toString().orEmpty()
        if (amazonLink(text) == null) { note = "In Amazon, open the book you want and copy its link. Then tap here again."; return }
        pasting = true
        note = null
        scope.launch {
            try {
                val c = withContext(Dispatchers.IO) { Covers.onAmazon(text) }?.let { load(it) }
                if (c == null) note = "No cover found at that link" else {
                    choices.removeAll { alike(it.look, c.look) }
                    choices.add(0, c)
                    pick(c.url)
                }
            } catch (e: IOException) { note = "No connection" }
            pasting = false
        }
    }
    Row2 {
        T("Choose a cover", Modifier.weight(1f), size = 21.sp, weight = 700)
        Chip("Done", onClick = done)
    }
    Gap(16)
    Column(Modifier.heightIn(max = tall() - 150.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        // null is a place still being filled.
        (choices + List(if (loading) 3 - choices.size % 3 else 0) { null }).chunked(3).forEach { row ->
            Row2(gap = 12.dp) {
                row.forEach { c ->
                    val on = c != null && c.url == chosen
                    Box(
                        Modifier.weight(1f).aspectRatio(2f / 3f).press(c?.let { { pick(it.url) } }).clip(RoundedCornerShape(10.dp)).background(p.raised)
                            .then(if (on) Modifier.border(3.dp, Amber, RoundedCornerShape(10.dp)) else Modifier)
                            .semantics { if (c != null) { contentDescription = "Cover ${choices.indexOf(c) + 1}"; selected = on; role = Role.RadioButton } },
                    ) { if (c != null) Image(c.art, null, Modifier.fillMaxSize().padding(if (on) 3.dp else 0.dp).clip(RoundedCornerShape(if (on) 7.dp else 10.dp)), contentScale = ContentScale.Crop) }
                }
                repeat(3 - row.size) { Spacer(Modifier.weight(1f)) }
            }
        }
    }
    note?.let { Gap(14); T(it, size = 14.sp, color = p.muted) }
    // The last resort, so only once everything else is there.
    if (!loading) T(if (pasting) "Getting the cover..." else "Not here? Paste its Amazon link", Modifier.press(if (pasting) null else ::paste).padding(top = 14.dp, bottom = 4.dp), size = 14.sp, color = p.muted, weight = 500)
}

/** How high a drawer may grow. */
@Composable
fun tall() = (LocalConfiguration.current.screenHeightDp * 0.8f).dp

private val cloth = listOf(0xFF1E3B5A, 0xFF3A4A3C, 0xFF6B3B1F, 0xFF7A1F2B, 0xFF4A3B66, 0xFF2F5A57, 0xFF5A4A1E, 0xFF3F4450)

@Composable
private fun PlainCover(title: String, width: Dp) {
    val c = Color(cloth[Math.floorMod(title.lowercase().hashCode(), cloth.size)])
    Row(Modifier.fillMaxSize().background(Brush.linearGradient(listOf(c, c.copy(red = c.red * 0.55f, green = c.green * 0.55f, blue = c.blue * 0.55f))))) {
        Box(Modifier.width(width * 0.05f).fillMaxHeight().background(Color.White.copy(alpha = 0.08f)))
        T(title, Modifier.padding(width * 0.08f), size = (width.value * 0.125f).coerceIn(9f, 20f).sp, color = Color.White.copy(alpha = 0.9f), weight = 600, lines = 5)
    }
}

fun authorsOf(b: Book) = b.authors.take(2).joinToString(", ")

/** The two tags a book can carry, with [Item.owned] for each. */
val Ownership = listOf("Owned" to true, "Wishlist" to false)

/** "Farseer 3". */
fun seriesOf(series: String?, number: String?) = series?.let { if (number == null) it else "$it $number" }

@Composable
fun LibraryScreen(scan: () -> Unit, sheet: (SheetKind) -> Unit, choosing: (Boolean) -> Unit) {
    val lib = LocalContext.current.library
    val p = LocalP.current
    val d = lib.data
    var filter by rememberSaveable { mutableStateOf<Status?>(null) }
    var owned by rememberSaveable { mutableStateOf<Boolean?>(null) }
    // Owned and Wishlist are only offered while there are books of both kinds.
    val both = d.items.any { it.owned } && d.items.any { !it.owned }
    if (!both) owned = null
    val items = d.items.filter { owned == null || it.owned == owned }
    if (items.none { it.status == filter }) filter = null

    // Fresh on every visit, and again while something still waits to be sent or looked up.
    LaunchedEffect(Unit) {
        lib.sync()
        while (true) {
            delay(20_000)
            if (lib.data.run { deleted.isNotEmpty() || items.any { it.dirty } || scans.any { it.match == null } }) lib.sync()
        }
    }

    if (d.items.isEmpty() && d.scans.isEmpty()) {
        Column(Modifier.fillMaxSize().imePadding().padding(start = 22.dp, end = 22.dp, bottom = 80.dp), verticalArrangement = Arrangement.Center, horizontalAlignment = Alignment.CenterHorizontally) {
            PerchMark()
            Gap(14)
            if (lib.needsCode) {
                AccessCode(d.code.isNotEmpty(), lib::useCode)
                return@Column
            }
            T("No books yet", size = 20.sp, weight = 600)
            Gap(20)
            Button("Scan a book", Modifier.width(200.dp), onClick = scan)
            Gap(10)
            Button("Pick photos", Modifier.width(200.dp), quiet = true, onClick = LocalGallery.current)
        }
        return
    }

    val reading = items.filter { it.status == Status.READING }
    // Without a filter the books being read are at the top; in the grid they only show as part of a series.
    val grid = when (filter) { null -> items.stacks().filter { s -> s.any { it.status != Status.READING } }; else -> items.filter { it.status == filter }.stacks() }
    // Null: not choosing books for a series.
    var chosen by remember { mutableStateOf<Set<Long>?>(null) }
    BackHandler(chosen != null) { chosen = null }
    DisposableEffect(chosen != null) { choosing(chosen != null); onDispose { choosing(false) } }
    fun toggle(books: List<Item>) {
        val ids = books.map { it.book.id }.toSet()
        val now = chosen.orEmpty()
        chosen = (if (now.containsAll(ids)) now - ids else now + ids).ifEmpty { null }
    }
    Box(Modifier.fillMaxSize()) {
    LazyVerticalGrid(
        GridCells.Fixed(3),
        Modifier.fillMaxSize().statusBarsPadding(),
        contentPadding = PaddingValues(start = 14.dp, end = 14.dp, top = 10.dp, bottom = 110.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        item("head", span = { GridItemSpan(3) }) {
            Row(Modifier.fillMaxWidth().padding(start = 8.dp, top = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                T("Library", size = 30.sp, weight = 700)
                Spacer(Modifier.width(10.dp))
                Num("${d.items.size}", 22.sp, color = p.muted)
                Spacer(Modifier.weight(1f))
                if (!lib.online || lib.unknown || lib.needsCode) T(if (lib.unknown || lib.needsCode) "Not syncing" else "Offline", Modifier.padding(end = 12.dp), size = 13.sp, color = p.muted)
                Row(Modifier.press(scan).clip(RoundedCornerShape(10.dp)).background(p.raised).padding(horizontal = 14.dp).height(36.dp), verticalAlignment = Alignment.CenterVertically) {
                    GlyphIcon(Glyph.SCAN, p.fg, size = 18.dp)
                    Spacer(Modifier.width(8.dp))
                    T("Scan", size = 15.sp, weight = 600)
                }
            }
        }
        if (lib.needsCode) item("code", span = { GridItemSpan(3) }) { AccessCode(d.code.isNotEmpty(), lib::useCode) }
        val used = Status.entries.filter { s -> items.any { it.status == s } }
        if (used.size > 1 || both) item("filters", span = { GridItemSpan(3) }) {
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Pick("All", filter == null && owned == null) { filter = null; owned = null }
                if (both) {
                    Ownership.forEach { (label, o) -> Pick(label, owned == o) { owned = if (owned == o) null else o } }
                    Spacer(Modifier.width(6.dp)) // the statuses are a second, separate choice
                }
                if (used.size > 1) used.forEach { s -> Pick(s.label, filter == s, kind = s.kind) { filter = if (filter == s) null else s } }
            }
        }
        if (filter == null && d.scans.isNotEmpty()) item("scans", span = { GridItemSpan(3) }) {
            Row(Modifier.horizontalScroll(rememberScrollState()).animateItem(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                d.scans.sortedByDescending { it.match != null }.forEach { s -> Waiting(s) { sheet(SheetKind.Confirm(s.id)) } }
            }
        }
        if (filter == null && reading.isNotEmpty()) item("reading", span = { GridItemSpan(3) }) {
            Reading(reading, chosen, Modifier.animateItem(), hold = { toggle(listOf(it)) }) { if (chosen != null) toggle(listOf(it)) else sheet(SheetKind.BookPage(it.book.id)) }
        }
        items(grid, key = { it.first().book.id }) { s ->
            val i = s.first()
            val open = { sheet(if (s.size > 1) SheetKind.Series(i.series!!.trim()) else SheetKind.BookPage(i.book.id)) }
            Column(Modifier.animateItem().press({ if (chosen != null) toggle(s) else open() }, { toggle(s) })) {
                androidx.compose.foundation.layout.BoxWithConstraints {
                    val w = maxWidth
                    if (s.size == 1) Cover(i.art, w)
                    // The first book in front, the next ones looking out behind it.
                    else Box(Modifier.width(w).aspectRatio(2f / 3f)) {
                        for (n in minOf(2, s.size - 1) downTo 0) Cover(
                            s[n].art, w * 0.86f,
                            Modifier.align(Alignment.BottomStart).offset(w * 0.07f * n, w * -0.105f * n).graphicsLayer { alpha = 1f - 0.3f * n },
                        )
                    }
                    Mark(chosen, s, Modifier.align(Alignment.TopEnd))
                }
                Gap(6)
                T(if (s.size > 1) i.series!!.trim() else i.book.title, size = 13.sp, weight = 600, lines = 1)
                T(if (s.size > 1) "${s.size} books" else authorsOf(i.book), size = 12.sp, color = p.muted, lines = 1)
            }
        }
    }
    chosen?.let { ids ->
        // In the dock's place, and shaped like it.
        Row(
            Modifier.align(Alignment.BottomCenter).navigationBarsPadding().padding(bottom = 18.dp).clip(RoundedCornerShape(99.dp)).background(p.raised).padding(5.dp).height(44.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(Modifier.press({ chosen = null }).size(44.dp).semantics { contentDescription = "Close"; role = Role.Button }, contentAlignment = Alignment.Center) { T("×", size = 24.sp, color = p.muted) }
            T("${ids.size} selected", Modifier.padding(start = 4.dp, end = 18.dp), weight = 600, lines = 1)
            if (ids.size > 1) Box(
                Modifier.press({ chosen = null; sheet(SheetKind.MakeSeries(ids)) }).fillMaxHeight().clip(RoundedCornerShape(99.dp)).background(p.fg).padding(horizontal = 20.dp).semantics { role = Role.Button },
                contentAlignment = Alignment.Center,
            ) { T("Make series", weight = 600, color = p.onFg, lines = 1) }
        }
    }
    }
}

/** A ring on every book while choosing, filled on the chosen ones. */
@Composable
private fun Mark(chosen: Set<Long>?, books: List<Item>, modifier: Modifier) {
    if (chosen == null) return
    val on = books.all { it.book.id in chosen }
    Box(modifier.padding(6.dp).size(24.dp).clip(CircleShape).background(if (on) Amber else Color.Black.copy(alpha = 0.5f)).border(2.dp, if (on) Amber else Color.White, CircleShape)
        .semantics { contentDescription = if (on) "Selected" else "Not selected" }, contentAlignment = Alignment.Center) {
        if (on) T("✓", size = 14.sp, weight = 700, color = Color.Black)
    }
}

/** Asks for the code that opens the server. [refused]: there is one already, and it did not work. */
@Composable
private fun AccessCode(refused: Boolean, use: (String) -> Unit) {
    val p = LocalP.current
    var typed by remember { mutableStateOf(TextFieldValue()) }
    var info by remember { mutableStateOf(false) }
    val done = { if (typed.text.isNotBlank()) use(typed.text) }
    Tile(Modifier.fillMaxWidth()) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            T(if (refused) "This code does not work" else "Access code", size = 17.sp, weight = 600)
            Spacer(Modifier.width(10.dp))
            InfoDot(info, "About the access code") { info = !info }
        }
        if (info) {
            Gap(8)
            T("Books are looked up and synced only for people with a code. Ask the person who gave you Perch. A cover that is hard to read is sent as a photo and read by Google's AI.", size = 14.sp, color = p.muted)
        }
        Gap(12)
        Field(typed, { typed = it }, "Code", onDone = done)
        Gap(10)
        Button("Save", Modifier.fillMaxWidth(), enabled = typed.text.isNotBlank(), onClick = done)
    }
}

/** What you are reading now, one card each; swipe between them. */
@Composable
private fun Reading(items: List<Item>, chosen: Set<Long>?, modifier: Modifier, hold: (Item) -> Unit, open: (Item) -> Unit) {
    val p = LocalP.current
    val pager = rememberPagerState { items.size }
    Column(modifier) {
        HorizontalPager(pager, pageSpacing = 8.dp, key = { items[it].book.id }) { n ->
            val i = items[n]
            Tile(Modifier.fillMaxWidth(), onClick = { open(i) }, onLongClick = { hold(i) }, padding = 14.dp) {
                Row(Modifier.height(102.dp)) {
                    Box { Cover(i.art, 68.dp); Mark(chosen, listOf(i), Modifier.align(Alignment.TopEnd)) }
                    Spacer(Modifier.width(14.dp))
                    Column(Modifier.weight(1f).fillMaxHeight()) {
                        T(i.book.title, size = 17.sp, weight = 600, lines = 2)
                        T(authorsOf(i.book), size = 13.sp, color = p.muted, lines = 1)
                        Spacer(Modifier.weight(1f))
                        if (i.book.pages > 0) {
                            val part by animateFloatAsState((i.page ?: 0).toFloat() / i.book.pages, calm(), label = "progress")
                            Row(verticalAlignment = Alignment.Bottom) {
                                Num("${(part * 100).toInt()}%", 20.sp)
                                Spacer(Modifier.weight(1f))
                                T("${i.page ?: 0} of ${i.book.pages}", size = 13.sp, color = p.muted)
                            }
                            Gap(6)
                            Box(Modifier.fillMaxWidth().height(5.dp).clip(RoundedCornerShape(3.dp)).background(p.raised)) {
                                Box(Modifier.fillMaxWidth(part.coerceIn(0f, 1f)).fillMaxHeight().clip(RoundedCornerShape(3.dp)).background(Amber))
                            }
                        } else i.page?.let { T("Page $it", size = 13.sp, color = p.muted) }
                    }
                }
            }
        }
        if (items.size > 1) Row(Modifier.align(Alignment.CenterHorizontally).padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(5.dp)) {
            items.indices.forEach { n -> Box(Modifier.size(5.dp).clip(RoundedCornerShape(3.dp)).background(if (n == pager.currentPage) p.fg else p.raised)) }
        }
    }
}

/** A scan from the queue: waiting for internet, ready to confirm, or not found. */
@Composable
fun Waiting(s: Scan, open: () -> Unit) {
    val lib = LocalContext.current.library
    val p = LocalP.current
    val m = s.match
    Row(Modifier.press(open).clip(RoundedCornerShape(12.dp)).background(p.tile).padding(end = 14.dp).height(64.dp), verticalAlignment = Alignment.CenterVertically) {
        val b = m?.books?.firstOrNull()
        if (b != null) Cover(b, 43.dp)
        else Box(Modifier.width(43.dp).fillMaxHeight().background(p.raised), contentAlignment = Alignment.Center) {
            val photo = scanPhoto(s.id, 8)
            if (photo != null) Image(photo, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
            else GlyphIcon(if (m == null) Glyph.CLOCK else Glyph.SCAN, p.muted, size = 18.dp)
        }
        Spacer(Modifier.width(10.dp))
        Column {
            T(b?.title ?: m?.title ?: "New book", Modifier.width(120.dp), size = 14.sp, weight = 600, lines = 1)
            T(when { m == null -> if (lib.online) "Looking it up" else "Waiting"; b == null -> "Not found"; else -> "Add?" }, size = 13.sp, color = if (b != null) Amber else p.muted)
        }
    }
}

/** The largest line on the cover is often the title: good enough to start a search from, not to show as one. */
fun Scan.guess() = blocks.maxByOrNull { it.height }?.text ?: "Book"

/** The colours of the Track cards, one per status. */
val Status.kind get() = when (this) {
    Status.WANT -> Kind.METRO
    Status.READING -> Kind.PAY
    Status.READ -> Kind.SPENT
    Status.ON_HOLD -> Kind.PASS
    Status.DROPPED -> Kind.LOAN
}

/** One of several choices, a pill; the chosen one is solid. */
@Composable
fun Pick(text: String, on: Boolean, modifier: Modifier = Modifier, kind: Kind? = null, onClick: () -> Unit) {
    val p = LocalP.current
    val solid = kind?.ink() ?: p.fg
    val bg by androidx.compose.animation.animateColorAsState(if (on) solid else if (kind != null) solid.copy(alpha = 0.35f) else p.raised, calm(), label = "pickBg")
    // On a solid colour, whichever of black and white reads better.
    val ink by androidx.compose.animation.animateColorAsState(if (on) (if (solid.luminance() > 0.18f) Color.Black else Color.White) else if (kind != null) p.fg else p.muted, calm(), label = "pickInk")
    Box(modifier.press(onClick).clip(CircleShape).background(bg).semantics { selected = on; role = Role.RadioButton }.padding(horizontal = 16.dp, vertical = 11.dp), contentAlignment = Alignment.Center) {
        T(text, size = 14.sp, weight = 600, color = ink, lines = 1)
    }
}
