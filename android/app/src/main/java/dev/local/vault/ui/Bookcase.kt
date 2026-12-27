package dev.local.vault.ui

import androidx.activity.compose.BackHandler
import androidx.activity.compose.LocalActivity
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.Crossfade
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandHorizontally
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.shrinkHorizontally
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.layout.LazyLayoutCacheWindow
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.view.WindowCompat
import dev.local.vault.library.Item
import dev.local.vault.library.LibraryData
import dev.local.vault.library.Stack
import dev.local.vault.library.Status
import dev.local.vault.library.inOrder
import dev.local.vault.library.numbers
import dev.local.vault.library.seriesKey
import dev.local.vault.library.sharedName
import dev.local.vault.library.shelved
import dev.local.vault.library.streak
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit
import java.util.Locale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Books on one shelf of the library. */
private const val PER = 4

/** One 390th of the screen's width: the design is drawn 390 wide. */
@Composable
fun unit(): Dp = (LocalConfiguration.current.screenWidthDp / 390f).dp

/** The Library: the bookcase, and over it an open series or a book. [notice] are the rows above the shelves. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun Bookcase(d: LibraryData, edit: ((LibraryData) -> LibraryData) -> Unit, full: (Boolean) -> Unit, say: Say, notice: LazyListScope.() -> Unit = {}) {
    val p = LocalP.current
    val wood = LocalWood.current
    val u = unit()
    val scope = rememberCoroutineScope()
    val flights = remember { Flights(scope) }
    val focus = LocalFocusManager.current
    val list = rememberLazyListState(LazyLayoutCacheWindow(aheadFraction = 0.6f, behindFraction = 0.3f))

    var typed by remember { mutableStateOf(TextFieldValue()) }
    var filter by remember { mutableStateOf<Status?>(null) }
    var kind by remember { mutableStateOf<Boolean?>(null) } // owned, or the wishlist
    var finding by remember { mutableStateOf(false) }
    var featured by rememberSaveable { mutableStateOf<Long?>(null) }
    val picked = remember { mutableStateListOf<Long>() }
    var naming by remember { mutableStateOf(false) }
    var changed by remember { mutableStateOf<String?>(null) } // the series whose editor is open; null for a new one
    var series by rememberSaveable { mutableStateOf<String?>(null) }
    var page by rememberSaveable { mutableStateOf<Long?>(null) }
    var days by remember { mutableStateOf(false) }

    val query = typed.text.trim()
    // Owned or Wishlist is offered only while there are books of both kinds.
    val mixed = remember(d.items) { d.items.any { it.owned } && d.items.any { !it.owned } }
    val owned = kind.takeIf { mixed }
    val searching = query.isNotEmpty() || filter != null || owned != null
    // Worked out away from the screen, and only when the books or the search change.
    var stacks by remember { mutableStateOf(d.items.shelved()) }
    LaunchedEffect(d.items, query, filter, owned) { stacks = withContext(Dispatchers.Default) { d.items.shelved(query, filter, owned) } }
    LaunchedEffect(query, filter, owned) { list.scrollToItem(0) }
    val reading = remember(d.items) { d.items.filter { it.status == Status.READING } }
    fun mates(key: String) = d.items.filter { it.seriesKey == key }.inOrder()
    fun arts(books: List<Item>) = books.map { it.art }

    // ---- ways from one screen to the next: first the books take off, then the screen changes
    fun openSeries(key: String, from: String = "home") { flights.fly(arts(mates(key)), from, "rail"); series = key }
    fun shutSeries() { series?.let { flights.fly(arts(mates(it)), "rail", "home") }; series = null }
    fun openPage(i: Item, from: String) { focus.clearFocus(); flights.fly(listOf(i.art), from, "page"); page = i.book.id }
    fun shutPage() { d.items.firstOrNull { it.book.id == page }?.let { flights.fly(listOf(it.art), "page", if (series != null) "rail" else "home") }; page = null }
    fun toggle(s: List<Item>) {
        val ids = s.map { it.book.id }
        if (picked.containsAll(ids)) { flights.fly(arts(s), "fan", "home"); picked.removeAll(ids) }
        else { val new = s.filter { it.book.id !in picked }; flights.fly(arts(new), "home", "fan"); picked.addAll(new.map { it.book.id }) }
    }
    fun chosen() = picked.mapNotNull { id -> d.items.firstOrNull { it.book.id == id } }
    fun putBack() { flights.fly(arts(chosen()), if (naming) "edit" else "fan", "home"); naming = false; picked.clear() }
    /** Out of the editor without saving: to where it was opened from. */
    fun unname() {
        flights.fly(arts(chosen()), "edit", if (changed != null) "rail" else "fan")
        if (changed != null) { series = changed; picked.clear() }
        naming = false; changed = null
    }
    fun stopFinding() { finding = false; typed = TextFieldValue(); filter = null; kind = null; focus.clearFocus() }

    LaunchedEffect(series, d.items) { if (series != null && mates(series!!).isEmpty()) series = null }
    LaunchedEffect(d.items) { picked.removeAll { id -> d.items.none { it.book.id == id } } }
    val alone = series == null && page == null && picked.isEmpty()
    DisposableEffect(alone) { full(!alone); onDispose { full(false) } }
    BackHandler(!alone || finding || days) {
        when { days -> days = false; naming -> unname(); picked.isNotEmpty() -> putBack(); page != null -> shutPage(); series != null -> shutSeries(); else -> stopFinding() }
    }
    val window = LocalActivity.current?.window
    DisposableEffect(wood, page != null) {
        val bars = window?.let { WindowCompat.getInsetsController(it, it.decorView) }
        val was = bars?.isAppearanceLightStatusBars
        bars?.isAppearanceLightStatusBars = wood.light && page == null
        onDispose { if (was != null) bars.isAppearanceLightStatusBars = was }
    }

    CompositionLocalProvider(LocalFlights provides flights) {
        Box(Modifier.fillMaxSize().background(p.bg).onPlaced { flights.root = it }) {
            Column(Modifier.fillMaxSize().then(if (series != null || page != null) Modifier.clearAndSetSemantics { } else Modifier)) {
                Top(d, typed, finding, filter, owned, d.items.size, { typed = it }, { filter = it }, if (mixed) { { kind = it } } else null, { finding = true }, ::stopFinding) { days = true }
                val bottom = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
                val high = LocalConfiguration.current.screenHeightDp / (155 * u.value)
                LazyColumn(Modifier.fillMaxSize(), list) {
                    if (!searching) notice()
                    item("crown") { Board(20.dp) }
                    if (!searching && reading.isNotEmpty()) item("lamp") {
                        val first = reading.firstOrNull { it.book.id == featured } ?: reading[0]
                        Lamp(first, reading - first, picked, { openPage(it, "home") }, { featured = it.book.id }) { toggle(listOf(it)) }
                    }
                    // Enough shelves to fill the screen, also without books on them.
                    val rows = maxOf((stacks.size + PER - 1) / PER, high.toInt() + 1)
                    items(rows, { "r$it" }, { "row" }) { r ->
                        Row4(stacks.subList(minOf(r * PER, stacks.size), minOf(r * PER + PER, stacks.size)), picked, { s ->
                            if (picked.isNotEmpty()) toggle(s.books) else if (s.name != null) { focus.clearFocus(); openSeries(s.books[0].seriesKey!!) } else openPage(s.books[0], "home")
                        }, { toggle(it.books) }) {
                            if (r == 0 && stacks.isEmpty() && searching) T(
                                if (query.isNotEmpty()) "No book matches \"$query\""
                                else listOfNotNull("No", Ownership.firstOrNull { it.second == owned }?.first?.lowercase(), "books", filter?.let { "are ${it.label.lowercase()}" }).joinToString(" "),
                                Modifier.align(Alignment.Center).padding(start = 30.dp, end = 30.dp, bottom = 20.dp), size = 17.sp, weight = 600, color = wood.wall,
                            )
                        }
                    }
                    item("base") { Board(92.dp + bottom) }
                }
            }
            Crossfade(series, animationSpec = tween(220), label = "series") { k -> if (k != null) {
                var last by remember { mutableStateOf(emptyList<Item>()) }
                val books = remember(d.items, k) { mates(k).also { if (it.isNotEmpty()) last = it }.ifEmpty { last } }
                if (books.isNotEmpty()) SeriesScreen(books, page?.takeIf { id -> books.any { it.book.id == id } }, ::shutSeries, { openPage(it, "rail") }, {
                    flights.fly(arts(books), "rail", "edit")
                    picked.clear(); picked.addAll(books.map { it.book.id }); naming = true; changed = k; series = null
                }) {
                    val name = books[0].series!!.trim()
                    shutSeries()
                    edit { it.makeSeries("", books.associate { b -> b.book.id to "" }) }
                    say("$name is ungrouped", "Undo" to { edit { it.makeSeries(name, books.associate { b -> b.book.id to b.seriesNumber.orEmpty() }) } })
                }
            } }
            Crossfade(page, animationSpec = tween(220), label = "page") { id -> if (id != null) {
                var last by remember { mutableStateOf<Item?>(null) }
                val i = d.items.firstOrNull { it.book.id == id }?.also { last = it } ?: last
                if (i != null) BookPage(
                    i, i.seriesKey?.let { k -> mates(k).filter { it.book.id != id } }.orEmpty(), ::shutPage,
                    { if (series == i.seriesKey) shutPage() else { flights.fly(listOf(i.art), "page", "rail"); series = i.seriesKey; page = null } },
                    { m -> flights.fly(listOf(m.art), "mates", "page"); flights.fly(listOf(i.art), "page", "mates"); page = m.book.id }, edit,
                ) { text, undo -> say(text, undo) }
            } }
            // The bookcase rests while a series is made; a touch beside the editor leaves it.
            AnimatedVisibility(naming, enter = fadeIn(), exit = fadeOut()) { Box(Modifier.fillMaxSize().background(Color.Black.copy(0.55f)).pointerInput(Unit) { detectTapGestures { unname() } }) }
            AnimatedVisibility(picked.isNotEmpty(), Modifier.align(Alignment.BottomCenter), slideInVertically(calm()) { it }, slideOutVertically(calm()) { it }) {
                Box(
                    Modifier.imePadding().navigationBarsPadding().padding(start = 10.dp, end = 10.dp, bottom = 10.dp).fillMaxWidth().clip(RoundedCornerShape(28.dp)).background(p.tile)
                        .pointerInput(Unit) { detectTapGestures { } }.animateContentSize(calm()),
                ) {
                    if (naming) {
                        val books = remember { chosen().sortedBy { it.seriesNumber?.toFloatOrNull() ?: Float.MAX_VALUE } }
                        SeriesEditor(books, remember { books.mapNotNull { it.series?.trim()?.ifEmpty { null } }.groupingBy { it }.eachCount().maxByOrNull { it.value }?.key ?: sharedName(books.map { it.book.title }) }, ::unname) { name, order ->
                            flights.fly(arts(order), "edit", "home")
                            edit { it.makeSeries(name, order.numbers()) }
                            naming = false; changed = null; picked.clear(); stopFinding()
                            say("$name is a series", null)
                        }
                    } else Fan(chosen(), ::putBack) { focus.clearFocus(); flights.fly(arts(chosen()), "fan", "edit"); naming = true }
                }
            }
            FlightDeck(flights)
            AnimatedVisibility(days, enter = fadeIn(), exit = fadeOut()) { Box(Modifier.fillMaxSize().background(Color.Black.copy(0.6f)).pointerInput(Unit) { detectTapGestures { days = false } }) }
            // It grows out of the streak in the corner, and goes back there.
            AnimatedVisibility(
                days, Modifier.statusBarsPadding().padding(horizontal = 10.dp, vertical = 8.dp),
                scaleIn(spring(0.86f, 400f), 0.22f, TransformOrigin(0.9f, 0.05f)) + fadeIn(tween(140)), scaleOut(calm(), 0.22f, TransformOrigin(0.9f, 0.05f)) + fadeOut(tween(140)),
            ) { Days(d.days) { days = false } }
        }
    }
}

/** Search, and beside it the days in a row. The statuses slide out under it while searching; before them Owned and Wishlist, when [own] is given. */
@Composable
private fun Top(
    d: LibraryData, typed: TextFieldValue, finding: Boolean, filter: Status?, owned: Boolean?, books: Int,
    type: (TextFieldValue) -> Unit, pick: (Status?) -> Unit, own: ((Boolean?) -> Unit)?, find: () -> Unit, stop: () -> Unit, streak: () -> Unit,
) {
    val p = LocalP.current
    val wood = LocalWood.current
    Column(Modifier.statusBarsPadding().padding(top = 8.dp, bottom = 10.dp)) {
        Row(Modifier.padding(horizontal = 14.dp).height(48.dp)) {
            BasicTextField(
                typed, type, Modifier.weight(1f).onFocusChanged { if (it.isFocused) find() }.semantics { contentDescription = "Search your books" }, singleLine = true,
                textStyle = TextStyle(fontFamily = Grotesk, fontSize = 16.sp, color = p.fg), cursorBrush = SolidColor(p.fg), keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
            ) { inner ->
                Row(Modifier.fillMaxSize().clip(CircleShape).background(wood.field).padding(start = 15.dp), verticalAlignment = Alignment.CenterVertically) {
                    GlyphIcon(Glyph.FIND, p.fg, size = 21.dp)
                    Box(Modifier.weight(1f).padding(start = 10.dp), contentAlignment = Alignment.CenterStart) {
                        if (typed.text.isEmpty()) T(if (books == 1) "Search 1 book" else "Search $books books", color = p.muted, lines = 1)
                        inner()
                    }
                    if (finding) Round(Glyph.CLOSE, "Close search", 48.dp, Color.Transparent, onClick = stop)
                }
            }
            AnimatedVisibility(!finding, enter = expandHorizontally(calm()) + fadeIn(), exit = shrinkHorizontally(calm()) + fadeOut()) {
                val today = LocalDate.now()
                val now = remember(d.days, today) { d.days.streak(today).first }
                Row(
                    Modifier.padding(start = 10.dp).fillMaxHeight().widthIn(min = 80.dp).press(streak).clip(CircleShape).background(wood.field).padding(horizontal = 14.dp)
                        .semantics(mergeDescendants = true) { contentDescription = "$now days in a row, ${if (today in d.days) "read today" else "not read today"}"; role = Role.Button },
                    Arrangement.spacedBy(5.dp, Alignment.CenterHorizontally), Alignment.CenterVertically,
                ) {
                    Fire(today in d.days, 22.dp)
                    T("$now", size = 18.sp, weight = 700)
                }
            }
        }
        AnimatedVisibility(finding, enter = expandVertically(calm()) + fadeIn(), exit = shrinkVertically(calm()) + fadeOut()) {
            Row(Modifier.fillMaxWidth().padding(top = 6.dp).horizontalScroll(rememberScrollState()).padding(horizontal = 14.dp), Arrangement.spacedBy(6.dp), Alignment.CenterVertically) {
                if (own != null) {
                    // As high to the finger as the statuses beside them.
                    @Composable
                    fun Kind(label: String, on: Boolean, tap: () -> Unit) =
                        Box(Modifier.height(48.dp).press(tap).semantics(mergeDescendants = true) { role = Role.Button; selected = on }, contentAlignment = Alignment.Center) { Chip(label, filled = on) }
                    Kind("All", filter == null && owned == null) { pick(null); own(null) }
                    Ownership.forEach { (label, v) -> Kind(label, owned == v) { own(if (owned == v) null else v) } }
                    Box(Modifier.width(6.dp))
                }
                Status.entries.forEach { s -> StatusBadge(s, height = 34.dp, label = if (s == Status.WANT) "Want" else s.label, on = if (filter == null) null else filter == s) { pick(if (filter == s) null else s) } }
            }
        }
    }
}

/** A round icon button. */
@Composable
fun Round(g: Glyph, label: String, size: Dp, color: Color, modifier: Modifier = Modifier, icon: Dp = 22.dp, onClick: () -> Unit) =
    Box(modifier.press(onClick).size(size).clip(CircleShape).background(color).semantics { contentDescription = label; role = Role.Button }, contentAlignment = Alignment.Center) {
        GlyphIcon(g, LocalP.current.fg, size = icon, stroke = if (g == Glyph.DOTS) 3.4f else 1.8f)
    }

/** Four places on one shelf. A series is up to three books behind each other, with its name on the board. */
@Composable
private fun Row4(stacks: List<Stack>, picked: List<Long>, tap: (Stack) -> Unit, hold: (Stack) -> Unit, also: @Composable BoxScope.() -> Unit) {
    val u = unit()
    Shelf(155.dp * u.value) {
        stacks.forEachIndexed { n, s -> key(s.books[0].book.id) {
            val mid = u * (61 + 88 * n)
            val w = u * 68
            Box(Modifier.align(Alignment.BottomStart).offset(mid - u * 42, -BOARD).press({ tap(s) }, { hold(s) }).size(u * 84, u * 122), contentAlignment = Alignment.BottomCenter) {
                val many = s.books.size > 1
                for (j in minOf(2, s.books.size - 1) downTo 0) s.books[j].let { i -> key(i.book.id) {
                    BookView(i.art, if (many) w * (0.86f * (1 - 0.05f * j)) else w, "home", if (many) Modifier.offset(w * (0.14f * j - 0.1f), -u * 2.5f * j) else Modifier, i.book.id in picked)
                } }
            }
            if (s.name != null) Plate(s.name, mid, u * 86)
        } }
        also()
    }
}

/** The shelf in the light: the book you are reading, and the others you have begun. A tap on one of those puts it in front. */
@Composable
private fun Lamp(i: Item, others: List<Item>, picked: List<Long>, open: (Item) -> Unit, front: (Item) -> Unit, hold: (Item) -> Unit) {
    val u = unit()
    val wall = LocalWood.current.wall
    Shelf(217.dp * u.value, lamp = 90 * u.value) {
        @Composable
        fun One(i: Item, mid: Float, w: Float, tap: () -> Unit) = key(i.book.id) {
            BookView(i.art, u * w, "home", Modifier.align(Alignment.BottomStart).offset(u * (mid - w / 2), -BOARD).press(if (picked.isEmpty()) tap else ({ hold(i) }), { hold(i) }), i.book.id in picked)
        }
        for (n in minOf(2, others.size - 1) downTo 0) One(others[n], 346f - n * 13, 46f) { front(others[n]) }
        One(i, 82f, 104f) { open(i) }
        Column(Modifier.align(Alignment.BottomStart).offset(u * 150, -BOARD - 8.dp).width(u * if (others.isEmpty()) 216 else 154).press({ open(i) })) {
            T(i.book.title, size = 18.sp, weight = 700, lines = 3, color = wall)
            i.started?.let { T("Day ${(ChronoUnit.DAYS.between(it, LocalDate.now()) + 1).coerceAtLeast(1)}", Modifier.padding(top = 5.dp), size = 14.sp, color = wall) }
            Gap(16)
            val at = i.page ?: 0
            if (i.book.pages > 0 || at > 0) Row(verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Num("$at", 38.sp, color = wall)
                T(if (i.book.pages > 0) "of ${i.book.pages}" else "pages", Modifier.padding(bottom = 3.dp), size = 14.sp, color = wall)
            }
            if (i.book.pages > 0) {
                val part by animateFloatAsState(at.toFloat() / i.book.pages, calm(), label = "progress")
                Canvas(Modifier.padding(top = 9.dp).fillMaxWidth().height(8.dp)) {
                    val r = CornerRadius(size.height / 2)
                    drawRoundRect(Color.Black.copy(0.38f), cornerRadius = r)
                    drawRoundRect(Amber, size = Size(size.width * part.coerceIn(0f, 1f), size.height), cornerRadius = r)
                }
            }
        }
    }
}

/** The picked books in the hand. */
@Composable
private fun Fan(books: List<Item>, putBack: () -> Unit, name: () -> Unit) = Box(Modifier.fillMaxWidth().height(88.dp)) {
    Round(Glyph.CLOSE, "Put the books back", 48.dp, Color.Transparent, Modifier.align(Alignment.CenterStart).padding(start = 6.dp), onClick = putBack)
    val step = minOf(24f, 108f / maxOf(1, books.size - 1))
    books.forEachIndexed { n, i -> key(i.book.id) {
        BookView(i.art, 42.dp, "fan", Modifier.align(Alignment.BottomStart).offset((61 + n * step).dp, (-12).dp).graphicsLayer { rotationZ = (n - (books.size - 1) / 2f) * 3; transformOrigin = TransformOrigin(0.5f, 1f) })
    } }
    val p = LocalP.current
    val on = books.size > 1
    Box(Modifier.align(Alignment.CenterEnd).padding(end = 14.dp).press(if (on) name else null).height(50.dp).clip(RoundedCornerShape(14.dp)).background(p.fg.copy(if (on) 1f else 0.35f)).padding(horizontal = 18.dp).semantics { role = Role.Button }, contentAlignment = Alignment.Center) {
        T("Make series", weight = 600, color = p.onFg, lines = 1)
    }
}

private val Flame = Color(0xFFF29A1F)
private const val WEEKS = 18

/** Pages per day: a square for each of the last [WEEKS] weeks' days, Monday on top. Tap one for its pages. */
@Composable
private fun Days(days: Map<LocalDate, Int>, close: () -> Unit) {
    val p = LocalP.current
    val today = LocalDate.now()
    val first = today.minusDays((today.dayOfWeek.value - 1) + (WEEKS - 1) * 7L)
    val (now, best) = remember(days, today) { days.streak(today) }
    var at by remember { mutableIntStateOf(ChronoUnit.DAYS.between(first, today).toInt()) }
    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(26.dp)).background(p.tile).pointerInput(Unit) { detectTapGestures { } }.padding(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 20.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Fire(today in days, 46.dp)
            Num("$now", 54.sp, Modifier.padding(horizontal = 12.dp))
            T(if (now == 1) "day in a row" else "days in a row", Modifier.weight(1f), size = 17.sp, weight = 600)
            Round(Glyph.CLOSE, "Close", 48.dp, Color.Transparent, onClick = close)
        }
        Gap(18)
        Box(Modifier.fillMaxWidth().height(20.dp)) {
            for (w in 0 until WEEKS - 1) first.plusWeeks(w.toLong()).plusDays(6).let { d ->
                if (d.dayOfMonth <= 7) T(d.format(DateTimeFormatter.ofPattern("MMM", Locale.ENGLISH)), Modifier.align(androidx.compose.ui.BiasAlignment(w * 2f / (WEEKS - 1) - 1, 0f)), size = 13.sp, color = p.muted)
            }
        }
        val empty = p.fg.copy(0.13f)
        val ring = p.fg
        Canvas(Modifier.fillMaxWidth().height(unit() * 134).semantics { contentDescription = "Pages read in the last $WEEKS weeks" }.pointerInput(first) {
            detectTapGestures { o -> (((o.x / size.width * WEEKS).toInt().coerceIn(0, WEEKS - 1)) * 7 + (o.y / size.height * 7).toInt().coerceIn(0, 6)).let { if (!first.plusDays(it.toLong()).isAfter(today)) at = it } }
        }) {
            val cell = Size(size.width / WEEKS, size.height / 7)
            val side = minOf(cell.width, cell.height) * 0.79f
            for (n in 0 until WEEKS * 7) {
                val day = first.plusDays(n.toLong())
                if (day.isAfter(today)) break
                val n0 = days[day] ?: 0
                val o = Offset(n / 7 * cell.width, n % 7 * cell.height)
                drawRoundRect(if (n0 == 0) empty else lerp(p.tile, Color(0xFFF5A623), when { n0 < 15 -> 0.38f; n0 < 30 -> 0.6f; n0 < 45 -> 0.8f; else -> 1f }), o, Size(side, side), CornerRadius(side * 0.23f))
                if (n == at) drawRoundRect(ring, o - Offset(4f, 4f), Size(side + 8f, side + 8f), CornerRadius(side * 0.3f), style = Stroke(1.5.dp.toPx()))
            }
        }
        val day = first.plusDays(at.toLong())
        Row(Modifier.padding(top = 14.dp), Arrangement.spacedBy(10.dp)) {
            T(if (day == today) "Today" else day.format(DateTimeFormatter.ofPattern("EEEE d MMMM", Locale.ENGLISH)), size = 15.sp, weight = 700)
            T(when (val n = days[day] ?: 0) { 0 -> "No pages"; 1 -> "1 page"; else -> "$n pages" }, size = 15.sp, color = p.muted)
        }
        Gap(20)
        Row {
            for ((v, l) in listOf(best to "Longest streak", days.size to "Days read", days.values.sum() to "Pages read")) Column(Modifier.weight(1f)) {
                Num("%,d".format(Locale.ENGLISH, v), 27.sp)
                T(l, Modifier.padding(top = 5.dp), size = 13.sp, color = p.muted)
            }
        }
    }
}

/** Burns once pages of today are saved; until then only its outline. */
@Composable
private fun Fire(lit: Boolean, size: Dp) = GlyphIcon(Glyph.FLAME, if (lit) Flame else LocalP.current.muted, size = size, fill = lit)
