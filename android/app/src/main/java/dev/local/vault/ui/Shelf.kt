package dev.local.vault.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Canvas
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.CanvasDrawScope
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.floor
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** What the bookcase is made of; chosen in Settings, apart from dark and light. [grain] is how strongly the rings show. */
enum class Wood(
    val label: String, room: Long, ink: Long, mut: Long, field: Long, sheet: Long, on: Long,
    back: Long, top: Long, front: Long, wall: Long, val grain: Float, val light: Boolean = false,
) {
    WALNUT("Walnut", 0xFF241711, 0xFFF6ECE2, 0xFFC3AB98, 0xFF3B2920, 0xFF33231B, 0xFF241711, 0xFF4A2D1C, 0xFF7A4D2F, 0xFF6F4529, 0xFFFDF1E4, 0.9f),
    OAK("Oak", 0xFFF1E8DA, 0xFF2A1D10, 0xFF6F5A42, 0xFFFFFAF1, 0xFFFFFAF1, 0xFFFFFAF1, 0xFFB98D58, 0xFFE3BD87, 0xFFD3A76C, 0xFF231606, 0.55f, true),
    WHITE("White", 0xFFE6E3DD, 0xFF1C1B19, 0xFF625E57, 0xFFFBFAF8, 0xFFFBFAF8, 0xFFFFFFFF, 0xFFC9C4BA, 0xFFF7F5F0, 0xFFEFECE5, 0xFF1C1B19, 0.16f, true),
    BLACK("Black", 0xFF000000, 0xFFF2F2F2, 0xFFA3A09C, 0xFF1F1D1B, 0xFF1F1D1B, 0xFF000000, 0xFF1D1917, 0xFF3A332E, 0xFF2F2925, 0xFFF2F2F2, 0.8f);

    val field = Color(field)
    val back = Color(back)
    val top = Color(top)
    val front = Color(front)
    /** Text that stands on the back wall. */
    val wall = Color(wall)
    val palette = Palette(Color(room), Color(sheet), androidx.compose.ui.graphics.lerp(Color(sheet), Color(ink), 0.12f), Color(ink), Color(mut), Color(0xFFFF4433), Color(on))
}

val LocalWood = staticCompositionLocalOf { Wood.WALNUT }

// ---------- the bookcase ----------

/** From the bottom of a shelf to where its books stand, a little into the top of the board. */
val BOARD = 25.dp

/** Wood grain as a see-through black picture: rings that wander, and fine fibres. [up]: it runs upwards. */
private fun grain(w: Int, h: Int, up: Boolean): ImageBitmap {
    val rnd = FloatArray(4096) { val v = sin(it * 127.1 + 7) * 43758.5453; (v - floor(v)).toFloat() }
    fun noise(x: Float, y: Float): Float {
        val a = floor(x).toInt(); val b = floor(y).toInt()
        val u = (x - a).let { it * it * (3 - 2 * it) }; val v = (y - b).let { it * it * (3 - 2 * it) }
        fun at(i: Int, j: Int) = rnd[(i * 57 + j * 131) and 4095]
        val top = at(a, b) + (at(a + 1, b) - at(a, b)) * u
        return top + (at(a, b + 1) + (at(a + 1, b + 1) - at(a, b + 1)) * u - top) * v
    }
    val px = IntArray(w * h) { i ->
        val l = (if (up) i / w else i % w).toFloat(); val c = (if (up) i % w else i / w).toFloat()
        val ring = 0.5f + 0.5f * sin((c * 0.11f + noise(l / 130, c / 26) * 3.4f) * 6.283f)
        val dark = ring * ring * ring * 0.16f + (noise(l / 34, c / 0.9f) - 0.35f) * 0.3f + (noise(l / 220, c / 44) - 0.4f) * 0.34f
        (255 * dark.coerceIn(0f, 0.6f)).toInt() shl 24
    }
    return android.graphics.Bitmap.createBitmap(px, w, h, android.graphics.Bitmap.Config.ARGB_8888).asImageBitmap()
}

private val along by lazy { grain(390, 40, false) }
private val upright by lazy { grain(390, 380, true) }

private fun DrawScope.grained(g: ImageBitmap, wood: Wood, from: Offset, size: Size, shift: Int = 0) {
    val w = (size.width / density).toInt().coerceIn(1, g.width); val h = (size.height / density).toInt().coerceIn(1, g.height - shift)
    drawImage(g, IntOffset(0, shift), IntSize(w, h), IntOffset(from.x.toInt(), from.y.toInt()), IntSize(size.width.roundToInt(), size.height.roundToInt()), alpha = wood.grain)
}

/** Draws one empty shelf: the wall behind, the board books stand on, its front edge, the posts, and the lamp shining from [lamp] dp. */
private fun DrawScope.paintShelf(wood: Wood, lamp: Float?, posts: Boolean) {
    val d = density
    val shade = if (wood.light) Color(0xFF281400) else Color.Black
    val much = if (wood.light) 0.66f else 1f
    drawRect(wood.back)
    grained(upright, wood, Offset.Zero, size)
    if (lamp == null) drawRect(Brush.verticalGradient(0f to shade.copy(0.62f * much), 0.34f to shade.copy(0.2f * much), 0.75f to shade.copy(0.06f * much), 1 - 26 * d / size.height to shade.copy(0.3f * much), 1f to shade.copy(0.3f * much)))
    else scale(1f, 0.95f * size.height / (0.75f * size.width), Offset(lamp * d, 0f)) {
        val r = 0.75f * size.width
        drawCircle(Brush.radialGradient(0f to Color(0x80FFD68C), 0.55f to Color(0x29FFBE64), 0.8f to Color.Transparent, center = Offset(lamp * d, 0f), radius = r), r, Offset(lamp * d, 0f))
    }
    drawRect(Brush.horizontalGradient(0f to shade.copy(0.45f * much), 0.13f to shade.copy(0f), 0.87f to shade.copy(0f), 1f to shade.copy(0.45f * much)))
    if (posts) for (right in listOf(false, true)) scale(if (right) -1f else 1f, 1f) {
        val s = Size(13 * d, size.height)
        drawRect(wood.front, size = s)
        grained(upright, wood, Offset.Zero, s)
        drawRect(Brush.horizontalGradient(0f to Color.White.copy(0.14f), 0.3f to Color.White.copy(0f), 0.3f to Color.Black.copy(0f), 1f to Color.Black.copy(0.35f), endX = s.width), size = s)
    }
    val top = Offset(0f, size.height - 31 * d); val topSize = Size(size.width, 12 * d)
    drawRect(wood.top, top, topSize)
    grained(along, wood, top, topSize)
    drawRect(Brush.verticalGradient(listOf(Color.Black.copy(0.5f), Color.Black.copy(0.06f)), top.y, top.y + topSize.height), top, topSize)
    val front = Offset(0f, size.height - 19 * d); val frontSize = Size(size.width, 19 * d)
    drawRect(wood.front, front, frontSize)
    grained(along, wood, front, frontSize, 14)
    drawRect(Brush.verticalGradient(0f to Color.White.copy(0.3f), 0.1f to Color.White.copy(0.05f), 0.6f to Color.White.copy(0f), 0.6f to Color.Black.copy(0f), 1f to Color.Black.copy(0.4f), startY = front.y, endY = size.height), front, frontSize)
}

private val painted = ConcurrentHashMap<String, ImageBitmap>()

/**
 * One shelf of the bookcase, the only one there is: every place that shows books on wood uses it. [content] stands on it;
 * `Modifier.onBoard` puts something there. The wood is painted once per size and then only copied, so a shelf costs next to nothing.
 */
@Composable
fun Shelf(height: Dp, modifier: Modifier = Modifier, lamp: Float? = null, posts: Boolean = true, content: @Composable BoxScope.() -> Unit) {
    val wood = LocalWood.current
    val density = LocalDensity.current
    val width = LocalContext.current.resources.displayMetrics.widthPixels
    val h = with(density) { height.roundToPx() }
    val key = "$wood $width $h $lamp $posts"
    val art = painted[key] ?: produceState<ImageBitmap?>(null, key) {
        value = withContext(Dispatchers.Default) {
            painted.keys.removeAll { !it.startsWith("$wood ") }
            painted.getOrPut(key) {
                ImageBitmap(width, h).also { CanvasDrawScope().draw(Density(density.density), LayoutDirection.Ltr, Canvas(it), Size(width.toFloat(), h.toFloat())) { paintShelf(wood, lamp, posts) } }
            }
        }
    }.value
    Box(modifier.fillMaxWidth().height(height).drawBehind {
        if (art == null) drawRect(wood.back) else drawImage(art, dstSize = IntSize(size.width.roundToInt(), size.height.roundToInt()))
    }, content = content)
}

/** The plain board that closes the bookcase at its top and bottom. */
@Composable
fun Board(height: Dp) {
    val wood = LocalWood.current
    Canvas(Modifier.fillMaxWidth().height(height)) {
        drawRect(wood.top)
        drawRect(Brush.verticalGradient(0f to Color.White.copy(0.28f), 3.dp.toPx() / size.height to Color.White.copy(0f), 0.55f to Color.Black.copy(0f), 0.56f to Color.Black.copy(0.18f), 1f to Color.Black.copy(0.45f)))
    }
}

private val brass = Brush.verticalGradient(listOf(Color(0xFFF3D58E), Color(0xFFC99A45)))

/** The little brass plate on a shelf's edge. */
@Composable
fun BoxScope.Plate(text: String, mid: Dp, max: Dp = 86.dp) = Box(Modifier.align(Alignment.BottomStart).offset(mid - max / 2, (-2).dp).size(max, 15.dp), contentAlignment = Alignment.Center) {
    T(
        text, Modifier.drawBehind { drawRect(Color.Black.copy(0.4f), Offset(0f, 1.dp.toPx())); drawRect(brass) }.height(15.dp).padding(horizontal = 7.dp),
        size = 11.sp, color = Color(0xFF2B1A04), weight = 700, lines = 1,
    )
}
