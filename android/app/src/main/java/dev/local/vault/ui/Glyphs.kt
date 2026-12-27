package dev.local.vault.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.animation.core.animateFloat
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/** Line icons on a 24-unit grid, drawn with a round 1.8-unit stroke. */
enum class Glyph(private val d: String) {
    TRAIN("M8.5 3h7A3.5 3.5 0 0 1 19 6.5v7a3.5 3.5 0 0 1-3.5 3.5h-7A3.5 3.5 0 0 1 5 13.5v-7A3.5 3.5 0 0 1 8.5 3z M5 10h14 M9 20.5L7.5 22 M15 20.5l1.5 1.5 M8.5 17l-1 3.5 M15.5 17l1 3.5 M9 13.5h0.01 M15 13.5h0.01"),
    TICKET("M3 8a1 1 0 0 1 1-1h16a1 1 0 0 1 1 1v2a2 2 0 0 0 0 4v2a1 1 0 0 1-1 1H4a1 1 0 0 1-1-1v-2a2 2 0 0 0 0-4z M15 8v1 M15 11.5v1 M15 15v1"),
    PAY("M12.2 8a3.2 3.2 0 1 1-6.4 0a3.2 3.2 0 1 1 6.4 0z M3 20c0-3.3 2.7-6 6-6s6 2.7 6 6 M16 4h5v5 M21 4l-5.5 5.5"),
    RECEIPT("M6 3h12v18l-3-2l-3 2l-3-2l-3 2z M9 8h6 M9 12h6 M9 16h3"),
    BANK("M3 9.5L12 4l9 5.5 M5.5 10v8 M10 10v8 M14 10v8 M18.5 10v8 M3 20.5h18"),
    GRIP("M5 9h14 M5 15h14"),
    HOME("M4 10.5L12 4l8 6.5V19a1 1 0 0 1-1 1h-4.5v-5.5h-5V20H5a1 1 0 0 1-1-1z"),
    LOCK("M6.5 10h11a2.5 2.5 0 0 1 2.5 2.5v5a2.5 2.5 0 0 1-2.5 2.5h-11A2.5 2.5 0 0 1 4 17.5v-5A2.5 2.5 0 0 1 6.5 10z M8 10V7.5a4 4 0 0 1 8 0V10 M12 15h0.01"),
    PULSE("M3 12h4l2.5-6l5 12l2.5-6h4"),
    BOOK("M5 19.5V4.5A1.5 1.5 0 0 1 6.5 3H19v15H6.5A1.5 1.5 0 0 0 5 19.5z M5 19.5A1.5 1.5 0 0 0 6.5 21H19v-3"),
    SCAN("M4 8V5.5A1.5 1.5 0 0 1 5.5 4H8 M16 4h2.5A1.5 1.5 0 0 1 20 5.5V8 M20 16v2.5a1.5 1.5 0 0 1-1.5 1.5H16 M8 20H5.5A1.5 1.5 0 0 1 4 18.5V16"),
    CLOCK("M20.5 12a8.5 8.5 0 1 1-17 0a8.5 8.5 0 1 1 17 0z M12 7.5V12l3 2"),
    PHOTO("M5.5 4h13A1.5 1.5 0 0 1 20 5.5v13a1.5 1.5 0 0 1-1.5 1.5h-13A1.5 1.5 0 0 1 4 18.5v-13A1.5 1.5 0 0 1 5.5 4z M4 16l4.5-4.5l4 4l2.5-2.5l5 5 M15.5 8.5h0.01"),
    STAR("M12 3.5L14.6 8.9L20.5 9.7L16.2 13.8L17.3 19.7L12 16.9L6.7 19.7L7.8 13.8L3.5 9.7L9.4 8.9z"),
    BOLT("M13 3L5.5 13.5H11L10 21L18.5 10.5H12.5z"),
    FLAME("M12.4 2.5c0.5 3.6 5.6 6 5.6 11.3a6 6 0 0 1-12 0c0-2.4 1.2-4.2 2.7-5.3c0.1 1.7 0.8 2.7 1.9 3c-0.4-3.3 0.2-6.5 1.8-9z"),
    FIND("M10.5 4a6.5 6.5 0 1 1 0 13a6.5 6.5 0 0 1 0-13z M15.3 15.3L20 20"),
    DOWN("M5 9l7 7l7-7"),
    CLOSE("M6 6l12 12 M18 6L6 18"),
    BACK("M19.5 12H5 M11 5.5L4.5 12L11 18.5"),
    DOTS("M5 12h0.01 M12 12h0.01 M19 12h0.01"),
    BAG("M6 8h12l1 12H5z M9 10.5V7a3 3 0 0 1 6 0v3.5"),
    BOOKMARK("M7 4h10a1 1 0 0 1 1 1v15l-6-4.2L6 20V5a1 1 0 0 1 1-1z"),
    PAGES("M12 6.5C10 5 7 4.5 3.5 4.5v13.5c3.5 0 6.5 0.5 8.5 2c2-1.5 5-2 8.5-2V4.5C17 4.5 14 5 12 6.5z M12 6.5V20"),
    CHECK("M4.5 12.8l5 5L19.5 7"),
    PAUSE("M8.5 5.5v13 M15.5 5.5v13"),
    GEAR("M15 12a3 3 0 1 1-6 0a3 3 0 0 1 6 0z M19.4 15a1.65 1.65 0 0 0 0.33 1.82l0.06 0.06a2 2 0 1 1-2.83 2.83l-0.06-0.06a1.65 1.65 0 0 0-2.82 1.18V21a2 2 0 0 1-4 0v-0.09A1.65 1.65 0 0 0 7.18 19.73l-0.06 0.06a2 2 0 1 1-2.83-2.83l0.06-0.06A1.65 1.65 0 0 0 3.09 14H3a2 2 0 0 1 0-4h0.09A1.65 1.65 0 0 0 4.27 7.18l-0.06-0.06a2 2 0 1 1 2.83-2.83l0.06 0.06A1.65 1.65 0 0 0 10 3.09V3a2 2 0 0 1 4 0v0.09a1.65 1.65 0 0 0 2.82 1.18l0.06-0.06a2 2 0 1 1 2.83 2.83l-0.06 0.06A1.65 1.65 0 0 0 20.91 10H21a2 2 0 0 1 0 4h-0.09a1.65 1.65 0 0 0-1.51 1z"),
    FINGER("M5.5 14.5v-3a6.5 6.5 0 0 1 13 0v3 M8.3 18.5c0.6-1.8 0.7-3.8 0.7-7a3 3 0 0 1 6 0c0 3.2 0 5.3-0.6 7.8 M12 11.5c0 4 0 6.3-1 9"),
    FILL("M4 7.5A1.5 1.5 0 0 1 5.5 6h13A1.5 1.5 0 0 1 20 7.5v9a1.5 1.5 0 0 1-1.5 1.5h-13A1.5 1.5 0 0 1 4 16.5z M7.5 9.5v5 M11 12h0.01 M14 12h0.01 M17 12h0.01"),
    NEXT("M9 5l7 7l-7 7");

    val path: Path by lazy { PathParser().parsePathString(d).toPath() }
}

@Composable
fun GlyphIcon(g: Glyph, color: Color, modifier: Modifier = Modifier, size: Dp = 22.dp, fill: Boolean = false, stroke: Float = 1.8f) = Canvas(modifier.size(size)) {
    scale(this.size.width / 24f, pivot = Offset.Zero) {
        if (fill) drawPath(g.path, color)
        drawPath(g.path, color, style = Stroke(stroke, cap = StrokeCap.Round, join = StrokeJoin.Round))
    }
}

/** One colour per kind of card, so a glance tells Metro from a loan. */
enum class Kind(val glyph: Glyph, private val base: Long, private val onDark: Long) {
    METRO(Glyph.TRAIN, 0xFF3E7BEB, 0xFF7EAEFF),
    PASS(Glyph.TICKET, 0xFF7C5CE0, 0xFFBBA6FF),
    PAY(Glyph.PAY, 0xFFC8871A, 0xFFF7C76E),
    LOAN(Glyph.BANK, 0xFFD04A6E, 0xFFF08CA6),
    SPENT(Glyph.RECEIPT, 0xFF1E9E5A, 0xFF6BE6A3);

    @Composable fun ink(): Color = Color(if (LocalP.current === Dark) onDark else base)
    fun wash(): Color = Color(base).copy(alpha = 0.15f)
}

@Composable
fun Badge(k: Kind, modifier: Modifier = Modifier, size: Dp = 36.dp) = Box(
    modifier.size(size).clip(RoundedCornerShape(size * 0.28f)).background(k.wash()),
    contentAlignment = Alignment.Center,
) { GlyphIcon(k.glyph, k.ink(), size = size * 0.6f) }

private val perchBranch by lazy { PathParser().parsePathString("M66 52C52 50 42 51 30 56").toPath() }
private val perchLeaf by lazy { PathParser().parsePathString("M42 51c-1-5 2-8 6-9-1 4-2 7-6 9z").toPath() }

/** The Perch mark: two amber eyes that blink now and then, and a branch with a leaf. Drawn on the icon's 64-unit grid. */
@Composable
fun PerchMark(modifier: Modifier = Modifier, size: Dp = 96.dp) {
    val blink by androidx.compose.animation.core.rememberInfiniteTransition(label = "blink").animateFloat(
        1f, 1f,
        androidx.compose.animation.core.infiniteRepeatable(androidx.compose.animation.core.keyframes {
            durationMillis = 5000
            1f at 4600; 0.12f at 4720; 1f at 4850
        }), label = "eyes",
    )
    Canvas(modifier.size(size)) {
        scale(this.size.width / 64f, pivot = Offset.Zero) {
            val amber = Color(0xFFF5B544)
            val dark = Color(0xFF0D0D0D)
            for ((cx, px) in listOf(25f to 26f, 42f to 43f)) {
                scale(1f, blink, pivot = Offset(cx, 27f)) {
                    drawCircle(amber, 8.5f, Offset(cx, 27f))
                    drawCircle(dark, 3.4f, Offset(px, 28f))
                }
            }
            drawPath(perchBranch, Color(0xFFF2F2F2), style = Stroke(3f, cap = StrokeCap.Round))
            drawPath(perchLeaf, Color(0xFFF2F2F2))
        }
    }
}
