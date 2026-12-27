package dev.local.vault.ui

import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateIntOffsetAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.toMutableStateList
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import dev.local.vault.library.Item
import dev.local.vault.library.Status
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.math.sign
import kotlinx.coroutines.launch

/** An open series: one long shelf that you swipe, the middle book in the light. [start] is the book to begin with. */
@Composable
fun SeriesScreen(books: List<Item>, start: Long?, close: () -> Unit, open: (Item) -> Unit, change: () -> Unit, ungroup: () -> Unit) {
    val p = LocalP.current
    val u = unit()
    val scope = rememberCoroutineScope()
    val haptic = LocalHapticFeedback.current
    val pos = remember { Animatable(books.indexOfFirst { it.book.id == start }.coerceAtLeast(0).toFloat()) }
    val mid by remember(books.size) { derivedStateOf { pos.value.roundToInt().coerceIn(books.indices) } }
    LaunchedEffect(mid) { if (pos.isRunning || pos.value != mid.toFloat()) haptic.performHapticFeedback(HapticFeedbackType.SegmentTick) }
    val step = with(LocalDensity.current) { (u * 172).toPx() }
    fun near(d: Float) = minOf(1f, abs(d))
    val drag = rememberDraggableState { by ->
        val past = pos.value < 0 || pos.value > books.lastIndex
        scope.launch { pos.snapTo(pos.value - by / step * if (past) 0.35f else 1f) }
    }
    Column(
        Modifier.fillMaxSize().background(p.bg).pointerInput(Unit) { }.statusBarsPadding()
            .draggable(drag, Orientation.Horizontal, onDragStopped = { v -> pos.animateTo((pos.value - v / step * 0.18f).roundToInt().coerceIn(books.indices).toFloat(), calm(), -v / step) }),
    ) {
        Row(Modifier.padding(start = 14.dp, end = 16.dp, top = 8.dp, bottom = 10.dp), verticalAlignment = Alignment.CenterVertically) {
            Round(Glyph.DOWN, "Close", 48.dp, LocalWood.current.field, onClick = close)
            Column(Modifier.padding(start = 12.dp)) {
                T(books[0].series.orEmpty().trim(), size = 25.sp, weight = 700, lines = 1)
                T("${books.count { it.status == Status.READ }} of ${books.size} read", size = 14.sp, color = p.muted)
            }
        }
        Shelf(373.dp * u.value, lamp = 195 * u.value) {
            // Only the books in sight exist, however long the series is.
            for (n in maxOf(0, mid - 3)..minOf(books.lastIndex, mid + 3)) key(books[n].book.id) {
                val i = books[n]
                BookView(
                    i.art, u * 186, "rail",
                    Modifier.align(Alignment.BottomCenter).zIndex(-abs(n - mid).toFloat()).graphicsLayer {
                        val d = n - pos.value; val a = near(d)
                        translationX = (sign(d) * (a * 172 + maxOf(0f, abs(d) - 1) * 128)) * u.toPx()
                        translationY = -BOARD.toPx()
                        scaleX = 1 - a * (1 - 112f / 186); scaleY = scaleX
                        transformOrigin = TransformOrigin(0.5f, 1f)
                    }.press({ if (n == mid) open(i) else scope.launch { pos.animateTo(n.toFloat(), calm()) } }, shrink = false),
                    turn = { -0.38f + near(n - pos.value) * 0.08f }, dark = { near(n - pos.value) * 0.42f },
                )
            }
        }
        Crossfade(mid, Modifier.weight(1f), calm(), label = "book") { n -> books.getOrNull(n)?.let { i ->
            Column(Modifier.fillMaxWidth().padding(start = 30.dp, end = 30.dp, top = 22.dp), Arrangement.Top, Alignment.CenterHorizontally) {
                T(i.book.title, size = 24.sp, weight = 700, lines = 2, center = true)
                T("Book ${i.seriesNumber ?: (n + 1)}" + if (i.status == Status.READING && i.page != null) ", page ${i.page}" else "", Modifier.padding(top = 4.dp, bottom = 12.dp), size = 15.sp, color = p.muted)
                StatusBadge(i.status, height = 34.dp) { open(i) }
            }
        } }
        Row(Modifier.fillMaxWidth().navigationBarsPadding().padding(bottom = 24.dp), Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally)) {
            Chip("Edit", onClick = change)
            Chip("Ungroup", onClick = ungroup)
        }
    }
}

/** Books on a shelf of the series editor, and of the rest of a series on the book page. More start a new shelf. */
const val PER_SHELF = 5

/**
 * Name a series and drag its books into order. At most [PER_SHELF] stand on one shelf, so they never get small; more than four
 * shelves scroll. The held book is in the hand of [Flights], over everything.
 */
@Composable
fun SeriesEditor(books: List<Item>, known: String, back: () -> Unit, save: (String, List<Item>) -> Unit) {
    val p = LocalP.current
    val u = unit()
    val haptic = LocalHapticFeedback.current
    val flights = LocalFlights.current
    val order = remember { books.toMutableStateList() }
    var name by remember { mutableStateOf(TextFieldValue(known, TextRange(known.length))) }
    val density = LocalDensity.current
    val row = 122.dp * u.value
    val rows = (order.size + PER_SHELF - 1) / PER_SHELF
    // With the keyboard open there is room for less. When shelves are left over, the last one is cut, to show that it goes on.
    val window = LocalWindowInfo.current; val keys = WindowInsets.ime
    val most by remember(rows) { derivedStateOf { minOf(4, rows, maxOf(1, (((window.containerSize.height - keys.getBottom(density)) / density.density - 300) / row.value).toInt())) } }
    val sight = if (rows > most) maxOf(1f, most - 0.4f) else most.toFloat()
    val scroll = rememberScrollState()
    val rolls = rows > sight

    var held by remember { mutableStateOf<Item?>(null) }
    DisposableEffect(Unit) { onDispose { if (held != null) flights.release("home") } }
    /** Where the finger has the held book: its middle and foot, in the part of the shelves you see. */
    var at by remember { mutableStateOf(Offset.Zero) }
    val stepX = with(density) { (u * 70).toPx() }; val rowPx = with(density) { row.toPx() }; val wide = with(density) { (u * 370).toPx() }; val board = with(density) { BOARD.toPx() }
    fun place(n: Int) = Offset(wide / 2 + (n % PER_SHELF - (minOf(order.size, PER_SHELF) - 1) / 2f) * stepX, (n / PER_SHELF + 1) * rowPx - board)
    fun move(i: Item, to: Int): Boolean {
        val from = order.indexOf(i)
        if (to !in order.indices || from == to) return false
        order.add(to, order.removeAt(from))
        return true
    }
    fun reorder() {
        val i = held ?: return
        val x = ((at.x - place(0).x) / stepX).roundToInt().coerceIn(0, minOf(order.size, PER_SHELF) - 1)
        val y = ((at.y + scroll.value - rowPx * 0.35f) / rowPx).toInt().coerceAtLeast(0)
        if (move(i, minOf(order.lastIndex, y * PER_SHELF + x))) haptic.performHapticFeedback(HapticFeedbackType.SegmentTick)
    }
    // Near the upper or lower edge the shelves come along.
    LaunchedEffect(held != null) {
        while (held != null && rolls) {
            var t = 0L
            withFrameNanos { t = it }
            withFrameNanos { t = it - t }
            val up = at.y < rowPx * 0.75f; val down = at.y > sight * rowPx - rowPx * 0.12f
            if (up || down) { scroll.scrollBy((if (up) -1 else 1) * 330 * density.density * t / 1e9f); reorder() }
        }
    }
    Column {
        Row(Modifier.padding(start = 8.dp, end = 22.dp, top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Round(Glyph.DOWN, "Back", 48.dp, androidx.compose.ui.graphics.Color.Transparent, onClick = back)
            Field(name, { if (it.text.length <= 100) name = it }, "Series name", Modifier.weight(1f))
        }
        Gap(12)
        Box(Modifier.fillMaxWidth().height(row * sight)) {
            Box(Modifier.fillMaxWidth().verticalScroll(scroll, enabled = rolls && held == null)) {
                Column { repeat(rows) { r -> Shelf(row, posts = false) {
                    for (c in 0 until minOf(PER_SHELF, order.size - r * PER_SHELF)) Plate("${r * PER_SHELF + c + 1}", with(density) { place(c).x.toDp() }, 40.dp)
                } } }
                books.forEach { i -> key(i.book.id) {
                    val to = place(order.indexOf(i))
                    val now by animateIntOffsetAsState(IntOffset(to.x.roundToInt(), to.y.roundToInt()), calm(), label = "place")
                    val start = { _: Offset -> at = Offset(now.x.toFloat(), now.y.toFloat() - scroll.value); flights.grab(i.art, "edit"); held = i; haptic.performHapticFeedback(HapticFeedbackType.LongPress) }
                    val pull by rememberUpdatedState { by: Offset -> at += by; flights.hand?.let { it.by += by }; reorder() }
                    val end = { if (held === i) { flights.release("edit"); held = null } }
                    BookView(
                        i.art, u * 56, "edit",
                        Modifier.offset { IntOffset(now.x - (u * 28).roundToPx(), now.y - (u * 56 * TALLEST).roundToPx()) }
                            .pointerInput(i, rolls) {
                                if (rolls) detectDragGesturesAfterLongPress(start, end, end) { c, by -> c.consume(); pull(by) }
                                else detectDragGestures(start, end, end) { c, by -> c.consume(); pull(by) }
                            }
                            .semantics { customActions = listOf(CustomAccessibilityAction("Move earlier") { move(i, order.indexOf(i) - 1) }, CustomAccessibilityAction("Move later") { move(i, order.indexOf(i) + 1) }) },
                        turn = { -0.2f },
                    )
                } }
            }
        }
        Gap(18)
        Button("Save", Modifier.fillMaxWidth().padding(horizontal = 22.dp), enabled = name.text.isNotBlank()) { save(name.text.trim(), order.toList()) }
        Spacer(Modifier.height(22.dp))
    }
}
