package dev.local.vault.ui

import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.ExperimentalTextApi
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontVariation
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import dev.local.vault.R

/** Bento tokens from the design: true black, one red, everything else greyscale. */
class Palette(val bg: Color, val tile: Color, val raised: Color, val fg: Color, val muted: Color, val red: Color, val onFg: Color)

val Dark = Palette(Color(0xFF000000), Color(0xFF151515), Color(0xFF1F1F1F), Color(0xFFF2F2F2), Color(0xFF8A8A8A), Color(0xFFFF4433), Color(0xFF000000))
val Light = Palette(Color(0xFFF2F2F2), Color(0xFFFFFFFF), Color(0xFFE6E6E6), Color(0xFF111111), Color(0xFF6B6B6B), Color(0xFFE5352A), Color(0xFFFFFFFF))

val LocalP = staticCompositionLocalOf { Dark }

@Composable
fun VaultTheme(dark: Boolean, content: @Composable () -> Unit) = CompositionLocalProvider(LocalP provides if (dark) Dark else Light, content = content)

@OptIn(ExperimentalTextApi::class)
private fun grotesk(w: Int) = Font(R.font.schibsted_grotesk, FontWeight(w), variationSettings = FontVariation.Settings(FontVariation.weight(w)))

/** Schibsted Grotesk for all text, Doto (dot matrix) for the big numbers only. */
val Grotesk = FontFamily(grotesk(400), grotesk(500), grotesk(600), grotesk(700))
val Doto = FontFamily(Font(R.font.doto))

@Composable
fun T(
    text: String,
    modifier: Modifier = Modifier,
    size: TextUnit = 16.sp,
    color: Color = LocalP.current.fg,
    weight: Int = 400,
    lines: Int = Int.MAX_VALUE,
    center: Boolean = false,
    end: Boolean = false,
) = BasicText(
    text, modifier,
    style = TextStyle(fontFamily = Grotesk, fontSize = size, fontWeight = FontWeight(weight), color = color, letterSpacing = if (size.value >= 24) (-0.02).em else 0.em, textAlign = if (center) TextAlign.Center else if (end) TextAlign.End else TextAlign.Unspecified),
    maxLines = lines, overflow = TextOverflow.Ellipsis,
)

@Composable
/** Dot-matrix number. [fit] shrinks it (down to half) instead of clipping when the space is narrow or the font scale is large. */
fun Num(text: String, size: TextUnit, modifier: Modifier = Modifier, color: Color = LocalP.current.fg, fit: Boolean = false) = BasicText(
    text, modifier, style = TextStyle(fontFamily = Doto, fontSize = size, color = color, letterSpacing = (-0.02).em, lineHeight = size * 0.95),
    maxLines = 1, softWrap = false,
    autoSize = if (fit) androidx.compose.foundation.text.TextAutoSize.StepBased(size * 0.5f, size, 2.sp) else null,
)
