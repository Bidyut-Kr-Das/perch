package dev.local.vault.ui

import android.content.Context
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.Velocity
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.local.vault.library
import dev.local.vault.library.Item
import dev.local.vault.library.LibraryData
import dev.local.vault.library.Status
import dev.local.vault.net.Covers
import java.io.IOException
import java.time.LocalDate
import java.time.temporal.ChronoUnit
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.roundToInt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private val Soft = Color.White.copy(0.15f)
private val Faint = Color.White.copy(0.78f)
private val Dock = Color(0xFF1B1512)

private class Backdrop(val art: ImageBitmap, val base: Color)

/** The cover, blurred and darkened. Made once, from a copy only 28 points wide, so it works the same on every Android. */
private fun backdrop(ctx: Context, url: String): Backdrop? {
    val small = Covers.load(ctx, url, 28, soft = true) ?: return null
    val w = small.width; val h = small.height
    var px = IntArray(w * h).also { small.getPixels(it, 0, w, 0, 0, w, h) }
    repeat(3) {
        val from = px
        px = IntArray(w * h) { i ->
            var r = 0; var g = 0; var b = 0; var n = 0
            for (y in maxOf(0, i / w - 2)..minOf(h - 1, i / w + 2)) for (x in maxOf(0, i % w - 2)..minOf(w - 1, i % w + 2)) from[y * w + x].let { r += it shr 16 and 255; g += it shr 8 and 255; b += it and 255; n++ }
            (255 shl 24) or (r / n shl 16) or (g / n shl 8) or (b / n)
        }
    }
    fun sum(shift: Int) = px.sumOf { it shr shift and 255 } / (255f * px.size)
    fun dark(v: Int) = (v * 0.5f).toInt()
    val art = IntArray(w * h) { i -> px[i].let { (255 shl 24) or (dark(it shr 16 and 255) shl 16) or (dark(it shr 8 and 255) shl 8) or dark(it and 255) } }
    return Backdrop(android.graphics.Bitmap.createBitmap(art, w, h, android.graphics.Bitmap.Config.ARGB_8888).asImageBitmap(), Color(sum(16) * 0.34f, sum(8) * 0.34f, sum(0) * 0.34f))
}

/** A book: large in the middle, in front of its own blurred cover. [mates] are the other books of its series. */
@Composable
fun BookPage(i: Item, mates: List<Item>, back: () -> Unit, toSeries: () -> Unit, open: (Item) -> Unit, edit: ((LibraryData) -> LibraryData) -> Unit, say: Say) {
    val ctx = LocalContext.current
    val lib = ctx.library
    val haptic = LocalHapticFeedback.current
    val scope = rememberCoroutineScope()
    val u = unit()
    val b = i.book
    val today = LocalDate.now()
    fun change(f: (Item) -> Item) = edit { d -> d.update(b.id, f) }
    var choosing by remember { mutableStateOf(false) }
    var picking by remember { mutableStateOf(false) }
    var more by remember { mutableStateOf(false) }
    val pager = remember { PageState(i.page ?: 0) }
    LaunchedEffect(i.page) { if (!pager.open) pager.pos.snapTo((i.page ?: 0).toFloat()) }

    // A book that came without its Amazon page: found while you look at it.
    LaunchedEffect(b.id) {
        if (i.amazon == null && b.id > 0) try {
            val url = withContext(Dispatchers.IO) { Covers.recent("amazon ${b.id}") { listOf(lib.ask { it.amazon(b.id) }) } }.first()
            if (url.isNotEmpty()) change { it.copy(amazon = url) }
        } catch (e: IOException) { }
    }
    val url = i.art.coverUrl
    val behind by produceState<Backdrop?>(null, url) { value = withContext(coverLoads) { backdrop(ctx, url) } }
    val plain = remember(b.title) { clothOf(b.title).let { Color(it.red * 0.6f, it.green * 0.6f, it.blue * 0.6f) } }
    val base = behind?.base ?: plain

    fun status(s: Status) { if (s != i.status) change { it.withStatus(s, today) } }
    fun save(n: Int) {
        val done = b.pages in 1..n && i.status != Status.READ
        if (n != (i.page ?: 0)) edit { it.turn(b.id, n, today) }
        if (done) {
            haptic.performHapticFeedback(HapticFeedbackType.Confirm)
            // The pages of the day go back with it.
            say("Finished", "Undo" to { edit { d -> d.turn(b.id, i.page ?: 0, today).update(b.id) { i.copy(id = it.id, dirty = true) } } })
        }
    }

    // Pulled down from its top, the page comes along and closes.
    var pull by remember { mutableFloatStateOf(0f) }
    val far = with(LocalDensity.current) { 110.dp.toPx() }
    val leave by rememberUpdatedState(back)
    val pulling = remember {
        object : NestedScrollConnection {
            override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset {
                if (pull <= 0f || available.y >= 0f) return Offset.Zero
                val used = maxOf(available.y, -pull); pull += used
                return Offset(0f, used)
            }
            override fun onPostScroll(consumed: Offset, available: Offset, source: NestedScrollSource): Offset {
                if (source != NestedScrollSource.UserInput || available.y <= 0f || pager.open) return Offset.Zero
                pull += available.y
                return Offset(0f, available.y)
            }
            override suspend fun onPreFling(available: Velocity): Velocity {
                if (pull <= 0f) return Velocity.Zero
                if (pull > far || available.y > 2500) leave() else Animatable(pull).animateTo(0f, calm()) { pull = value }
                return available
            }
        }
    }

    val shown = remember(base) { Palette(base, Dock, Soft, Color.White, Faint, Color.White, Color.Black) }
    CompositionLocalProvider(LocalP provides shown) {
        Box(Modifier.fillMaxSize().graphicsLayer { translationY = pull * 0.6f; alpha = (1 - pull / (far * 5)).coerceIn(0.4f, 1f) }.background(base).pointerInput(Unit) { }.nestedScroll(pulling)) {
            // The bar below stays behind the keyboard: there is room for the number, or for the bar.
            Box(Modifier.fillMaxSize().imePadding().verticalScroll(rememberScrollState())) {
                Crossfade(behind, animationSpec = tween(380), label = "backdrop") { a ->
                    Canvas(Modifier.fillMaxWidth().height(640.dp)) {
                        a?.let { drawImage(it.art, dstSize = IntSize(size.width.toInt(), size.height.toInt())); drawRect(Brush.verticalGradient(0.45f to it.base.copy(0f), 1f to it.base)) }
                    }
                }
                Column(Modifier.fillMaxWidth().statusBarsPadding().padding(bottom = 124.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                    Box(Modifier.fillMaxWidth().height(326.dp * u.value), contentAlignment = Alignment.BottomCenter) {
                        BookView(i.art, u * 176, "page", Modifier.press({ picking = true }), turn = { -0.42f })
                    }
                    Column(Modifier.padding(start = 30.dp, end = 30.dp, top = 26.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                        T(b.title, size = 27.sp, weight = 700, center = true, lines = 4)
                        T(authorsOf(b), Modifier.padding(top = 6.dp), size = 16.sp, color = Faint, center = true, lines = 2)
                        i.series?.let { s ->
                            Box(Modifier.press(if (mates.isEmpty()) null else toSeries).height(44.dp), contentAlignment = Alignment.Center) { T(s.trim() + i.seriesNumber?.let { ", book $it" }.orEmpty(), size = 15.sp, weight = 600, lines = 1) }
                        }
                    }
                    Gap(if (i.series == null) 20 else 6)
                    Hero(i, pager, ::status, ::save) { n ->
                        haptic.performHapticFeedback(HapticFeedbackType.SegmentTick)
                        change { it.copy(rating = if (it.rating == n) null else n, dirty = true) }
                    }
                    if (b.description.isNotEmpty()) T(b.description, Modifier.fillMaxWidth().padding(start = 24.dp, end = 24.dp, top = 26.dp))
                    if (mates.isNotEmpty()) {
                        T("More in ${i.series!!.trim()}", Modifier.fillMaxWidth().padding(start = 24.dp, end = 24.dp, top = 28.dp, bottom = 12.dp), size = 18.sp, weight = 700, lines = 1)
                        mates.chunked(PER_SHELF).forEach { row ->
                            Shelf(125.dp * u.value, posts = false) {
                                row.forEachIndexed { n, m -> key(m.book.id) { BookView(m.art, u * 54, "mates", Modifier.align(Alignment.BottomStart).offset(u * (21 + 73 * n), -BOARD).press({ open(m) })) } }
                            }
                        }
                    }
                    Column(Modifier.fillMaxWidth().padding(start = 24.dp, end = 24.dp, top = 22.dp)) {
                        listOfNotNull(
                            i.started?.let { "Started" to "${shortDate(it)}, ${it.year}" }, i.finished?.let { "Finished" to "${shortDate(it)}, ${it.year}" },
                            b.pages.takeIf { it > 0 }?.let { "Pages" to "$it" }, b.published.take(4).ifEmpty { null }?.let { "Published" to it },
                        ).forEachIndexed { n, (k, v) ->
                            if (n > 0) Box(Modifier.fillMaxWidth().height(1.dp).background(Color.White.copy(0.14f)))
                            Row(Modifier.fillMaxWidth().padding(vertical = 13.dp), Arrangement.SpaceBetween) { T(k, color = Faint); T(v, weight = 600) }
                        }
                    }
                }
            }
            // ---- what stays in place
            Box(Modifier.align(Alignment.BottomCenter).fillMaxWidth().height(130.dp).background(Brush.verticalGradient(0f to base.copy(0f), 0.66f to base)))
            Row(Modifier.align(Alignment.BottomCenter).navigationBarsPadding().padding(bottom = 18.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
                Round(Glyph.PHOTO, "Change cover", 48.dp, Dock, icon = 24.dp) { picking = true }
                StatusBadge(i.status, Modifier.semantics { contentDescription = "Status: ${i.status.label}" }, width = 150.dp) { choosing = true }
                Round(Glyph.BAG, "Buy on Amazon", 48.dp, Dock, icon = 24.dp) { ctx.visit(i.amazon ?: b.amazonSearch) }
            }
            Round(Glyph.DOTS, "More", 48.dp, base.copy(0.7f), Modifier.align(Alignment.TopEnd).statusBarsPadding().padding(end = 14.dp, top = 4.dp)) { more = true }
            Ribbon(Modifier.padding(start = 20.dp), back)
            StatusList(i.status, choosing, { choosing = false }) { choosing = false; status(it) }
        }
    }
    BackHandler(choosing || picking || more || pager.open) { if (choosing || picking || more) { choosing = false; picking = false; more = false } else pager.shut(scope, i.page ?: 0) }
    if (picking) Sheet({ picking = false }) {
        CoverPicker(b, url, i.amazon, { picking = false }) { u ->
            haptic.performHapticFeedback(HapticFeedbackType.SegmentTick)
            change { it.copy(cover = u.takeIf { u != b.coverUrl }, dirty = true) }
        }
    }
    if (more) Sheet({ more = false }) {
        Advanced(i, ::change) {
            back()
            edit { it.remove(b.id) }
            say("Removed ${b.title}", "Undo" to { edit { it.restore(i) } })
        }
    }
}

/** The way back: a bookmark hanging into the page. */
@Composable
private fun Ribbon(modifier: Modifier, back: () -> Unit) {
    val y = remember { Animatable(-1f) }
    LaunchedEffect(Unit) { y.animateTo(0f, spring(0.8f, 300f)) }
    Box(modifier.graphicsLayer { translationY = y.value * size.height }.press(back, shrink = false).width(48.dp).height(112.dp).semantics { contentDescription = "Back"; role = Role.Button }, contentAlignment = Alignment.BottomCenter) {
        Canvas(Modifier.fillMaxSize()) {
            fun ribbon(up: Float) = Path().apply { moveTo(0f, -40f); lineTo(size.width, -40f); lineTo(size.width, size.height + up); lineTo(size.width / 2, size.height * 0.87f + up); lineTo(0f, size.height + up); close() }
            drawPath(ribbon(5f), Color.Black.copy(0.28f))
            drawPath(ribbon(0f), Brush.horizontalGradient(0f to Color(0xFF9C2C22), 0.3f to Color(0xFFB3362B), 0.75f to Color(0xFFB3362B), 1f to Color(0xFF9C2C22)))
        }
        GlyphIcon(Glyph.BACK, Color.White, Modifier.padding(bottom = 28.dp), size = 26.dp)
    }
}

/**
 * The other statuses, above the badge. The current one stays exactly where the finger just was, and only closes the list:
 * whoever taps the same spot twice changes nothing.
 */
@Composable
private fun StatusList(now: Status, open: Boolean, shut: () -> Unit, pick: (Status) -> Unit) {
    AnimatedVisibility(open, enter = fadeIn(tween(160)), exit = fadeOut(tween(160))) { Box(Modifier.fillMaxSize().background(Color.Black.copy(0.55f)).pointerInput(Unit) { detectTapGestures { shut() } }) }
    Box(Modifier.fillMaxSize()) {
        AnimatedVisibility(
            open, Modifier.align(Alignment.BottomCenter).navigationBarsPadding().padding(bottom = 18.dp),
            fadeIn(tween(120)), fadeOut(tween(120)),
        ) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                val rise = Modifier.animateEnterExit(slideInVertically(spring(0.86f, 500f)) { it / 2 } + scaleIn(spring(0.86f, 500f), 0.8f, TransformOrigin(0.5f, 1f)), scaleOut(tween(120), 0.8f, TransformOrigin(0.5f, 1f)))
                Column(rise) { Status.entries.filter { it != now }.reversed().forEach { s -> StatusBadge(s, width = 150.dp) { pick(s) } } }
                StatusBadge(now, Modifier.semantics { contentDescription = "Keep ${now.label}" }, width = 150.dp, onClick = shut)
            }
        }
    }
}

// ---------- the page ----------

/** The ruler's place, and whether it can be moved. */
private class PageState(page: Int) {
    val pos = Animatable(page.toFloat())
    var open by mutableStateOf(false)
    var typed by mutableStateOf<TextFieldValue?>(null)
    val now get() = pos.value.roundToInt()

    /** Locks it again, at [page]. */
    fun shut(scope: kotlinx.coroutines.CoroutineScope, page: Int) { open = false; typed = null; scope.launch { pos.animateTo(page.toFloat(), calm()) } }
}

/** The one thing you came for: start the book, set the page, or rate it. */
@Composable
private fun Hero(i: Item, s: PageState, status: (Status) -> Unit, save: (Int) -> Unit, rate: (Int) -> Unit) {
    @Composable
    fun Stars() = Row {
        (1..5).forEach { n ->
            val on = n <= (i.rating ?: 0)
            Box(Modifier.press({ rate(n) }).size(50.dp).semantics { contentDescription = "$n stars" }, contentAlignment = Alignment.Center) { GlyphIcon(Glyph.STAR, if (on) Amber else Color.White, size = 34.dp, fill = on) }
        }
    }
    when (i.status) {
        Status.WANT -> Go("Start reading") { status(Status.READING) }
        Status.READ -> {
            val days = if (i.started != null && i.finished != null && !i.finished.isBefore(i.started)) ChronoUnit.DAYS.between(i.started, i.finished) + 1 else 0
            T(when (days) { 0L -> "Read"; 1L -> "Read in 1 day"; else -> "Read in $days days" }, size = 17.sp, weight = 600)
            Gap(4)
            Stars()
        }
        else -> {
            Setter(i, s, status, save)
            if (i.status == Status.DROPPED) { Gap(10); Stars() }
        }
    }
}

@Composable
private fun Go(text: String, modifier: Modifier = Modifier, go: () -> Unit) =
    Box(modifier.press(go).height(50.dp).clip(CircleShape).background(Color.White).padding(horizontal = 34.dp).semantics { role = Role.Button }, contentAlignment = Alignment.Center) { T(text, weight = 600, color = Color.Black, lines = 1) }

/** From one page to the next on the ruler. */
private val GAP = 9.dp

/**
 * The page, and a ruler with a line for every page. Both only show it until "Update page" unlocks them, right here; the same button
 * then saves. Locked, a swipe over the ruler scrolls the screen like anywhere else.
 */
@Composable
private fun Setter(i: Item, s: PageState, status: (Status) -> Unit, save: (Int) -> Unit) {
    val scope = rememberCoroutineScope()
    val haptic = LocalHapticFeedback.current
    val focus = LocalFocusManager.current
    val pages = i.book.pages
    val was = i.page ?: 0
    val now by remember { derivedStateOf { s.now } }
    val gap = with(LocalDensity.current) { GAP.toPx() }
    LaunchedEffect(now) { if (s.open) haptic.performHapticFeedback(HapticFeedbackType.SegmentTick) }
    val reading = i.status == Status.READING
    fun unlock() { s.open = true }
    fun keep() {
        val n = s.typed?.text?.toIntOrNull()?.let { if (pages > 0) it.coerceAtMost(pages) else it } ?: now
        focus.clearFocus()
        s.open = false; s.typed = null
        scope.launch { s.pos.snapTo(n.toFloat()) }
        save(n)
    }
    // Locked, it takes a sideways swipe and does nothing with it: otherwise that would count as the tap that unlocks.
    val drag = rememberDraggableState { by -> if (s.open) { s.typed = null; scope.launch { s.pos.snapTo((s.pos.value - by / gap).coerceIn(0f, pages.toFloat())) } } }
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Row(Modifier.fillMaxWidth().draggable(drag, Orientation.Horizontal, enabled = !s.open).pointerInput(s.open) { if (!s.open) detectTapGestures { unlock() } }, verticalAlignment = Alignment.Bottom) {
            T(if (pages > 0) "${(now * 100f / pages).roundToInt()}%" else "", Modifier.weight(1f).padding(bottom = 9.dp, end = 9.dp), color = Faint, end = true)
            val style = TextStyle(fontFamily = Doto, fontSize = 66.sp, color = Color.White, textAlign = TextAlign.Center, fontWeight = FontWeight(900))
            if (s.open) BasicTextField(
                s.typed ?: TextFieldValue("$now", TextRange("$now".length)),
                { v -> if (v.text.length <= 5 && v.text.all(Char::isDigit) && (v.text != "$now" || s.typed != null || v.selection != TextRange("$now".length))) { s.typed = v; v.text.toIntOrNull()?.let { n -> scope.launch { s.pos.snapTo((if (pages > 0) n.coerceAtMost(pages) else n).toFloat()) } } } },
                Modifier.width((maxOf(1, (s.typed?.text ?: "$now").length) * 40 + 12).dp).semantics { contentDescription = "Page" }, singleLine = true, textStyle = style, cursorBrush = SolidColor(Amber),
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number, imeAction = ImeAction.Done), keyboardActions = KeyboardActions(onDone = { keep() }),
            ) { inner -> Box(Modifier.background(Brush.verticalGradient(0.96f to Color.Transparent, 0.96f to Color.White.copy(0.4f)))) { inner() } }
            else Num("$now", 66.sp)
            T(if (pages > 0) "of $pages" else "", Modifier.weight(1f).padding(bottom = 9.dp, start = 9.dp), color = Faint)
        }
        if (pages > 0) {
            val measurer = rememberTextMeasurer(32)
            val small = remember { TextStyle(fontFamily = Grotesk, fontSize = 13.sp, fontWeight = FontWeight(600), color = Color.White.copy(0.85f)) }
            Canvas(
                Modifier.padding(top = 8.dp).fillMaxWidth().height(64.dp).graphicsLayer { alpha = if (s.open) 1f else 0.6f }
                    .draggable(drag, Orientation.Horizontal, startDragImmediately = s.pos.isRunning, onDragStarted = { focus.clearFocus() }, onDragStopped = stop@{ v ->
                        if (!s.open) return@stop
                        // Comes to rest on a page, as far on as the swipe was fast.
                        s.pos.animateTo((s.pos.value - v / gap * 0.3f).roundToInt().coerceIn(0, pages).toFloat(), spring(1f, 60f, 0.01f), -v / gap)
                    })
                    .pointerInput(s.open) { if (!s.open) detectTapGestures { unlock() } }
                    .semantics {
                        contentDescription = "Page $now of $pages"
                        progressBarRangeInfo = ProgressBarRangeInfo(now.toFloat(), 0f..pages.toFloat())
                        if (s.open) setProgress { v -> scope.launch { s.pos.snapTo(v.roundToInt().coerceIn(0, pages).toFloat()) }; true }
                    },
            ) {
                val at = s.pos.value; val mid = size.width / 2; val side = mid / gap
                for (n in maxOf(0, floor(at - side).toInt())..minOf(pages, ceil(at + side).toInt())) {
                    val x = mid + (n - at) * gap
                    val fade = ((1 - kotlin.math.abs(x - mid) / mid) / 0.44f).coerceIn(0f, 1f)
                    val read = n <= at + 0.5f
                    drawRect(if (read) Color(0xFFF0A020).copy(fade) else Color.White.copy(0.5f * fade), Offset(x - 1.dp.toPx(), 6.dp.toPx()), Size(2.dp.toPx(), (if (n % 10 == 0) 24 else if (n % 5 == 0) 17 else 11).dp.toPx()))
                    if (n % 10 == 0) measurer.measure("$n", small).let { drawText(it, alpha = fade, topLeft = Offset(x - it.size.width / 2, 36.dp.toPx())) }
                }
                drawRect(Color.White, Offset(mid - 1.5.dp.toPx(), 0f), Size(3.dp.toPx(), 34.dp.toPx()))
            }
        }
        Gap(14)
        Box(contentAlignment = Alignment.Center) {
            androidx.compose.animation.AnimatedVisibility(s.open, Modifier.offset((-121).dp), slideInHorizontally(calm()) { it } + fadeIn(), slideOutHorizontally(calm()) { it } + fadeOut()) {
                Round(Glyph.CLOSE, "Leave the page as it was", 50.dp, Soft) { focus.clearFocus(); s.shut(scope, was) }
            }
            Go(if (s.open) "Save" else if (reading) "Update page" else "Continue reading", Modifier.width(182.dp)) { if (s.open) keep() else if (reading) unlock() else status(Status.READING) }
        }
    }
}
