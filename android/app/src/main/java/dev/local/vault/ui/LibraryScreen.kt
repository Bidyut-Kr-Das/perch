package dev.local.vault.ui

import android.content.ClipboardManager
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
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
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
import dev.local.vault.library.Scan
import dev.local.vault.library.Status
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

val coverLoads = Dispatchers.IO.limitedParallelism(4)

/** A book's cover, 2 by 3. Until it is there, or when there is none, [photo] or a plain cover with the title stands in. */
@Composable
fun Cover(b: Book, width: Dp, modifier: Modifier = Modifier, photo: ImageBitmap? = null) {
    val ctx = LocalContext.current
    val px = with(LocalDensity.current) { width.roundToPx() }
    var art by remember(b.coverUrl, px) { mutableStateOf(Covers.cached(b.coverUrl, px)?.asImageBitmap()) }
    val shown = remember(b.coverUrl, px) { Animatable(if (art == null) 0f else 1f) }
    val done by remember(b.coverUrl, px) { derivedStateOf { art != null && shown.value >= 1f } }
    LaunchedEffect(b.coverUrl, px) {
        if (art == null && b.coverUrl.isNotEmpty()) {
            art = withContext(coverLoads) { Covers.load(ctx, b.coverUrl, px) }?.asImageBitmap()
            shown.animateTo(1f, tween(260))
        }
    }
    Box(modifier.width(width).aspectRatio(2f / 3f).clip(RoundedCornerShape(6.dp))) {
        if (!done) {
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
    suspend fun load(url: String) = withContext(coverLoads) { Covers.load(ctx, url, px, soft = true)?.let { Choice(url, it.asImageBitmap(), it.look()) } }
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

fun clothOf(title: String) = Color(cloth[Math.floorMod(title.lowercase().hashCode(), cloth.size)])

@Composable
private fun PlainCover(title: String, width: Dp) {
    val c = clothOf(title)
    Row(Modifier.fillMaxSize().background(Brush.linearGradient(listOf(c, c.copy(red = c.red * 0.55f, green = c.green * 0.55f, blue = c.blue * 0.55f))))) {
        Box(Modifier.width(width * 0.05f).fillMaxHeight().background(Color.White.copy(alpha = 0.08f)))
        T(title, Modifier.padding(width * 0.08f), size = (width.value * 0.125f).coerceIn(9f, 20f).sp, color = Color.White.copy(alpha = 0.9f), weight = 600, lines = 5)
    }
}

fun authorsOf(b: Book) = b.authors.take(2).joinToString(", ")

/** "Farseer 3". */
fun seriesOf(series: String?, number: String?) = series?.let { if (number == null) it else "$it $number" }

@Composable
fun LibraryScreen(scan: () -> Unit, sheet: (SheetKind) -> Unit, full: (Boolean) -> Unit, say: Say) {
    val lib = LocalContext.current.library
    val d = lib.data

    // Fresh on every visit, and again while something still waits to be sent or looked up.
    LaunchedEffect(Unit) {
        lib.sync()
        while (true) {
            delay(20_000)
            if (lib.data.run { deleted.isNotEmpty() || items.any { it.dirty } || scans.any { it.match == null } }) lib.sync()
        }
    }
    CompositionLocalProvider(LocalWood provides UiPrefs.wood, LocalP provides UiPrefs.wood.palette) {
        if (d.items.isEmpty() && d.scans.isEmpty()) Column(
            Modifier.fillMaxSize().background(LocalP.current.bg).imePadding().padding(start = 22.dp, end = 22.dp, bottom = 80.dp),
            verticalArrangement = Arrangement.Center, horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            PerchMark()
            Gap(14)
            if (lib.needsCode) AccessCode(d.code.isNotEmpty(), lib::useCode) else {
                T("No books yet", size = 20.sp, weight = 600)
                Gap(20)
                Button("Scan a book", Modifier.width(200.dp), onClick = scan)
                Gap(10)
                Button("Pick photos", Modifier.width(200.dp), quiet = true, onClick = LocalGallery.current)
            }
        } else Bookcase(d, lib::edit, full, say) {
            if (lib.needsCode) item("code") { Box(Modifier.padding(horizontal = 14.dp, vertical = 8.dp)) { AccessCode(d.code.isNotEmpty(), lib::useCode) } }
            else if (!lib.online || lib.unknown) item("offline") { T(if (lib.unknown) "Not syncing" else "Offline", Modifier.padding(start = 24.dp, bottom = 8.dp), size = 14.sp, color = LocalP.current.muted) }
            if (d.scans.isNotEmpty()) item("scans") {
                Row(Modifier.horizontalScroll(rememberScrollState()).padding(start = 14.dp, end = 14.dp, bottom = 12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    d.scans.sortedByDescending { it.match != null }.forEach { s -> Waiting(s) { sheet(SheetKind.Confirm(s.id)) } }
                }
            }
        }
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

// Written on every wood, so they do not change with it.
val Status.color get() = when (this) {
    Status.WANT -> Color(0xFF7EAEFF)
    Status.READING -> Color(0xFFF7C76E)
    Status.READ -> Color(0xFF6BE6A3)
    Status.ON_HOLD -> Color(0xFFBBA6FF)
    Status.DROPPED -> Color(0xFFF08CA6)
}
val Status.glyph get() = when (this) {
    Status.WANT -> Glyph.BOOKMARK
    Status.READING -> Glyph.PAGES
    Status.READ -> Glyph.CHECK
    Status.ON_HOLD -> Glyph.PAUSE
    Status.DROPPED -> Glyph.CLOSE
}
private val OnStatus = Color(0xFF1A120B)

/** A book is on the wishlist until it is tagged as owned. */
val Ownership = listOf("Owned" to true, "Wishlist" to false)

/** A status, with its icon in front, in the middle of a slim pill. It can be touched over 48 dp. [on]: faint when it is false. */
@Composable
fun StatusBadge(s: Status, modifier: Modifier = Modifier, height: Dp = 38.dp, label: String = s.label, width: Dp? = null, on: Boolean? = null, onClick: () -> Unit) {
    val alpha by animateFloatAsState(if (on == false) 0.4f else 1f, calm(), label = "badge")
    Box(modifier.height(48.dp).press(onClick).semantics(mergeDescendants = true) { role = Role.Button; if (on != null) selected = on }, contentAlignment = Alignment.Center) {
        Row(
            (if (width != null) Modifier.width(width) else Modifier).height(height).graphicsLayer { this.alpha = alpha }.clip(CircleShape).background(s.color).padding(horizontal = 11.dp),
            horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically,
        ) {
            GlyphIcon(s.glyph, OnStatus, size = height * 0.44f, stroke = 2.4f)
            Spacer(Modifier.width(height * 0.18f))
            T(label, size = (height.value * 0.39f).sp, weight = 700, color = OnStatus, lines = 1)
        }
    }
}
