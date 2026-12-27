package dev.local.vault.ui

import android.graphics.BlurMaskFilter
import android.graphics.Matrix
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.TileMode
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.local.vault.library.Book
import dev.local.vault.net.Covers
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** How far a book on a shelf is turned, in radians: enough to see its pages. */
const val TURN = -0.3f

/** The tallest a book gets, as a part of its width. */
const val TALLEST = 1.7f

/** Covers are kept in only two widths, so the same picture serves every shelf. */
private val SMALL = 76.dp
private val LARGE = 190.dp

// ---------- drawing: everything is measured on a book 156 wide, seen from 1100 away ----------

private const val WIDE = 156f
private const val FAR = 1100f
private val matrix = Matrix()
private val flat = FloatArray(8)
private val turned = FloatArray(8)

/** A soft dark blot, stretched into every shadow there is. Blurred once, here, and never while drawing. */
private val shadow by lazy {
    val b = android.graphics.Bitmap.createBitmap(80, 80, android.graphics.Bitmap.Config.ARGB_8888)
    android.graphics.Canvas(b).drawRect(12f, 12f, 68f, 68f, android.graphics.Paint().apply { color = 0x8C000000.toInt(); maskFilter = BlurMaskFilter(9f, BlurMaskFilter.Blur.NORMAL) })
    b.asImageBitmap()
}
private val crease = Brush.horizontalGradient(
    0f to Color.Black.copy(0.28f), 0.022f to Color.White.copy(0.24f), 0.04f to Color.Black.copy(0.05f), 0.06f to Color.Black.copy(0.32f),
    0.08f to Color.White.copy(0.12f), 0.13f to Color.White.copy(0f), startX = 0f, endX = WIDE,
)
private val leaves = Brush.horizontalGradient(0f to Color(0xFFF4EEDF), 0.58f to Color(0xFFF4EEDF), 0.58f to Color(0xFFCDC3AB), 1f to Color(0xFFCDC3AB), startX = 0f, endX = 2.4f, tileMode = TileMode.Repeated)

/** One upright edge of a plane: [fx] along it, and where that is once the book is turned. */
private fun corner(at: Int, fx: Float, x: Float, z: Float, h: Float, turn: Float) {
    val f = FAR / (FAR + x * sin(turn) - z * cos(turn)); val px = (x * cos(turn) + z * sin(turn)) * f
    flat[at] = fx; flat[at + 1] = 0f; flat[at + 2] = fx; flat[at + 3] = h
    turned[at] = px; turned[at + 1] = -h * f; turned[at + 2] = px; turned[at + 3] = 0f
}

/** Draws [body] on an upright plane from ([x0], [z0]) to ([x1], [z1]), seen after the whole book turned. In [body] the foot is at [h]. */
private inline fun DrawScope.plane(x0: Float, z0: Float, x1: Float, z1: Float, h: Float, turn: Float, body: DrawScope.() -> Unit) {
    corner(0, 0f, x0, z0, h, turn); corner(4, hypot(x1 - x0, z1 - z0), x1, z1, h, turn)
    matrix.setPolyToPoly(flat, 0, turned, 0, 4)
    val c = drawContext.canvas.nativeCanvas
    c.save(); c.concat(matrix)
    body()
    c.restore()
}

/** The one way a book looks: cover with its crease, the pages, its shadow. It stands on the origin, [w] wide. */
fun DrawScope.drawBook(b: Book, art: ImageBitmap?, w: Float, turn: Float, fade: Float = 1f, dark: Float = 0f, title: TextLayoutResult? = null) {
    val h = WIDE * if (art == null) 1.5f else (art.height.toFloat() / art.width).coerceIn(1f, TALLEST)
    val thick = (8 + (if (b.pages > 0) b.pages else 300) / 26f).coerceIn(10f, 36f)
    scale(w / WIDE, Offset.Zero) {
        drawImage(shadow, dstOffset = IntOffset(-92, -h.toInt() - 10), dstSize = IntSize(212, h.toInt() + 28))
        drawImage(shadow, dstOffset = IntOffset(-104, -20), dstSize = IntSize(224, 40))
        if (turn < 0) plane(WIDE / 2, 0f, WIDE / 2, -thick, h, turn) {
            val s = Size(thick, h - 3)
            drawRect(leaves, Offset(0f, 2f), s)
            drawRect(Brush.verticalGradient(listOf(Color.Black.copy(0.05f), Color.Black.copy(0.28f)), 0f, h), Offset(0f, 2f), s)
        }
        plane(-WIDE / 2, 0f, WIDE / 2, 0f, h, turn) {
            val s = Size(WIDE, h)
            if (art == null || fade < 1f) {
                drawRect(clothOf(b.title), size = s)
                title?.let { drawText(it, Color.White.copy(0.9f), Offset(16f, 16f)) }
            }
            // What is taller than a book may be is cut off evenly.
            art?.let {
                val high = minOf(it.height, (it.width * TALLEST).toInt())
                drawImage(it, IntOffset(0, (it.height - high) / 2), IntSize(it.width, high), IntOffset.Zero, IntSize(WIDE.toInt(), h.roundToInt()), alpha = fade)
            }
            drawRect(crease, size = s)
            if (dark > 0f) drawRect(Color.Black.copy(dark), size = s)
        }
    }
}

// ---------- one book on a screen ----------

/**
 * A book standing on the bottom of its box, [width] wide. [spot] is its name on this screen, so that it can fly from there
 * and to there. [turn] and [dark] are only read while drawing. [ghost]: it was taken away, only its outline is left.
 */
@Composable
fun BookView(b: Book, width: Dp, spot: String, modifier: Modifier = Modifier, ghost: Boolean = false, turn: () -> Float = { TURN }, dark: () -> Float = { 0f }) {
    val ctx = LocalContext.current
    val density = LocalDensity.current
    val flights = LocalFlights.current
    val url = b.coverUrl
    val px = with(density) { (if (width <= SMALL) SMALL else LARGE).roundToPx() }
    // A smaller one that is already there stands in while the larger one loads.
    var art by remember(url, px) { mutableStateOf((Covers.cached(url, px) ?: Covers.cached(url, with(density) { SMALL.roundToPx() }))?.asImageBitmap()) }
    val shown = remember(url, px) { Animatable(if (art == null) 0f else 1f) }
    var bare by remember(url) { mutableStateOf(url.isEmpty()) }
    LaunchedEffect(url, px) {
        if (bare || Covers.cached(url, px) != null) return@LaunchedEffect
        val got = withContext(coverLoads) { Covers.load(ctx, url, px) }?.asImageBitmap()
        if (got != null) { art = got; shown.animateTo(1f, tween(200)) } else if (art == null) bare = true
    }
    val measurer = if (bare) rememberTextMeasurer(1) else null
    val title = remember(b.title, measurer) {
        measurer?.measure(b.title, TextStyle(fontFamily = Grotesk, fontWeight = FontWeight(600), fontSize = 20.sp), TextOverflow.Ellipsis, maxLines = 6, constraints = Constraints(maxWidth = 126), density = Density(1f))
    }
    val name = "$spot ${b.id}"
    DisposableEffect(name) { onDispose { flights.drop(name) } }
    val outline = LocalWood.current.wall
    Canvas(modifier.size(width, width * TALLEST).onPlaced { flights.put(name, it, turn) }.semantics { contentDescription = b.title }) {
        translate(size.width / 2, size.height) {
            when {
                ghost -> {
                    val h = size.width * (art?.let { (it.height.toFloat() / it.width).coerceIn(1f, TALLEST) } ?: 1.5f)
                    drawRect(outline, Offset(-size.width / 2, -h), Size(size.width, h), 0.55f, Stroke(1.5.dp.toPx(), pathEffect = PathEffect.dashPathEffect(floatArrayOf(5.dp.toPx(), 4.dp.toPx()))))
                }
                b.id !in flights.going && flights.hand?.book?.id != b.id -> drawBook(b, art, size.width, turn(), shown.value, dark(), title)
            }
        }
    }
}

// ---------- books that move from one screen to another ----------

class Pose(val x: Float, val foot: Float, val w: Float, val turn: Float)

/**
 * Lets books fly between screens. A screen names its books ([BookView]'s spot); [fly] remembers where they stand now, and then
 * [FlightDeck] draws them on their way to wherever the next screen has them, while both screens leave their place empty.
 * A book that is caught in flight turns around right there.
 */
class Flights(private val scope: CoroutineScope) {
    private class Spot(val at: LayoutCoordinates, val turn: () -> Float)
    class Flight(val book: Book, val from: Pose, val to: String, val under: Int) { val t = Animatable(0f) }

    /** The book the finger holds. Drawn over everything, right where the finger is: nothing can cut it off, fade it or hide it. */
    class Hand(val book: Book, val from: Pose) {
        var by by mutableStateOf(Offset.Zero)
        val lift = Animatable(0f)
        val pose get() = Pose(from.x + by.x, from.foot + by.y - lift.value * 14, from.w * (1 + lift.value * 0.2f), from.turn)
    }

    var root: LayoutCoordinates? = null
    var hand by mutableStateOf<Hand?>(null)
        private set
    private val spots = HashMap<String, Spot>()
    val going = mutableStateMapOf<Long, Flight>()

    fun put(name: String, at: LayoutCoordinates, turn: () -> Float) { spots[name] = Spot(at, turn) }
    /** Only once it is off the screen: the next screen may have taken over the name already. */
    fun drop(name: String) { if (spots[name]?.at?.isAttached != true) spots.remove(name) }

    private fun pose(name: String): Pose? {
        val s = spots[name]?.takeIf { it.at.isAttached } ?: return null
        val r = root?.takeIf { it.isAttached }?.localBoundingBoxOf(s.at, false) ?: return null
        return Pose(r.center.x, r.bottom, r.width, s.turn())
    }

    fun now(f: Flight): Pose {
        val e = pose(f.to) ?: return f.from
        val a = f.from; val t = f.t.value
        return Pose(a.x + (e.x - a.x) * t, a.foot + (e.foot - a.foot) * t, a.w + (e.w - a.w) * t, a.turn + (e.turn - a.turn) * t)
    }

    fun grab(b: Book, from: String) {
        hand = Hand(b, going.remove(b.id)?.let(::now) ?: pose("$from ${b.id}") ?: return).also { scope.launch { it.lift.animateTo(1f, spring(1f, 900f)) } }
    }

    /** Lets the held book go to its place on [to]. */
    fun release(to: String) { hand?.let { fly(listOf(it.book), "", to) }; hand = null }

    /** Call it before the screen changes. A book that has no place of its own [from] here starts at the first one's. */
    fun fly(books: List<Book>, from: String, to: String) {
        val lead = books.firstNotNullOfOrNull { pose("$from ${it.id}") }
        books.take(20).forEachIndexed { i, b ->
            val f = Flight(b, hand?.takeIf { it.book.id == b.id }?.pose ?: going[b.id]?.let(::now) ?: pose("$from ${b.id}") ?: lead ?: return@forEachIndexed, "$to ${b.id}", i)
            going[b.id] = f
            scope.launch {
                try {
                    for (n in 0..6) if (pose(f.to) == null) withFrameNanos { }
                    if (pose(f.to) != null) { delay(i * 16L); f.t.animateTo(1f, spring(1f, 260f, 0.002f)) }
                } finally { if (going[b.id] === f) going.remove(b.id) }
            }
        }
    }
}

val LocalFlights = staticCompositionLocalOf<Flights> { error("no Flights") }

@Composable
fun FlightDeck(flights: Flights) {
    val sizes = with(LocalDensity.current) { listOf(LARGE.roundToPx(), SMALL.roundToPx()) }
    Canvas(Modifier.fillMaxSize()) {
        fun put(b: Book, at: Pose) = translate(at.x, at.foot) { drawBook(b, sizes.firstNotNullOfOrNull { Covers.cached(b.coverUrl, it) }?.asImageBitmap(), at.w, at.turn) }
        flights.going.values.sortedByDescending { it.under }.forEach { put(it.book, flights.now(it)) }
        flights.hand?.let { put(it.book, it.pose) }
    }
}
