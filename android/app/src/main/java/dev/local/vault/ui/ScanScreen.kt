package dev.local.vault.ui

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.net.Uri
import android.os.SystemClock
import android.provider.Settings
import android.util.Size
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.resolutionselector.ResolutionSelector
import androidx.camera.core.resolutionselector.ResolutionStrategy
import androidx.camera.mlkit.vision.MlKitAnalyzer
import androidx.camera.view.CameraController
import androidx.camera.view.LifecycleCameraController
import androidx.camera.view.PreviewView
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathFillType
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.unit.toSize
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.lifecycle.LifecycleOwner
import com.google.mlkit.vision.objects.ObjectDetection
import com.google.mlkit.vision.objects.defaults.ObjectDetectorOptions
import com.google.mlkit.vision.text.Text
import dev.local.vault.library
import dev.local.vault.library.Block
import dev.local.vault.library.Frame
import dev.local.vault.library.Scan
import dev.local.vault.library.Steady
import java.util.UUID
import kotlin.math.hypot
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** The moment of capture: the camera picture, and where the cover is on it. */
private class Shot(val screen: Bitmap, val at: Rect) {
    fun cut(r: Rect): Bitmap = Bitmap.createBitmap(screen, r.left.toInt(), r.top.toInt(), r.width.toInt().coerceAtLeast(1), r.height.toInt().coerceAtLeast(1))
    val cover = cut(at)

    /** Small, for sending. A little more than the cover: a title in odd letters can lie outside the text that was read. */
    fun jpeg() = cut(at.inflate(maxOf(at.width, at.height) * 0.2f).intersect(Rect(0f, 0f, screen.width.toFloat(), screen.height.toFloat()))).small()
}

/** Point, hold still, next: finds the cover and takes the picture by itself. Books are looked up in the background and wait at the bottom. */
@Composable
fun ScanScreen(close: () -> Unit) {
    val ctx = LocalContext.current
    var allowed by remember { mutableStateOf(ctx.checkSelfPermission(Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) }
    var asked by remember { mutableStateOf(false) }
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { allowed = it; asked = true }
    LaunchedEffect(Unit) { if (!allowed) ask.launch(Manifest.permission.CAMERA) }
    // Back from the settings page.
    androidx.lifecycle.compose.LifecycleResumeEffect(Unit) {
        allowed = ctx.checkSelfPermission(Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED
        onPauseOrDispose { }
    }
    Box(Modifier.fillMaxSize().background(Color.Black).pointerInput(Unit) { awaitPointerEventScope { while (true) awaitPointerEvent() } }) {
        if (allowed) Scanner(close)
        else {
            BackHandler(onBack = close)
            if (asked) Column(Modifier.align(Alignment.Center), horizontalAlignment = Alignment.CenterHorizontally) {
                T("Camera is off for Perch", size = 20.sp, weight = 600, color = Color.White)
                Gap(18)
                Button("Turn on", Modifier.width(200.dp)) {
                    // After a second "no" Android stops asking, and only the settings page is left.
                    if ((ctx as Activity).shouldShowRequestPermissionRationale(Manifest.permission.CAMERA)) ask.launch(Manifest.permission.CAMERA)
                    else ctx.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", ctx.packageName, null)))
                }
            }
            Round("Close", "×", Modifier.statusBarsPadding().padding(14.dp), onClick = close)
        }
    }
}

@Composable
private fun BoxScope.Scanner(close: () -> Unit) {
    val ctx = LocalContext.current
    val lib = ctx.library
    val haptic = LocalHapticFeedback.current
    val scope = rememberCoroutineScope()
    val steady = remember { Steady() }
    var target by remember { mutableStateOf<Frame?>(null) }
    var hold by remember { mutableFloatStateOf(0f) }
    /** On its way down to the others. */
    var flying by remember { mutableStateOf<Shot?>(null) }
    /** The scan being confirmed. */
    var open by remember { mutableStateOf<String?>(null) }
    var added by remember { mutableStateOf(false) }
    val scans = lib.data.scans
    var pill by remember { mutableStateOf<String?>(null) }
    var torch by remember { mutableStateOf(false) }
    // After a picture, a moment to move the phone before it looks again.
    val quietUntil = remember { longArrayOf(0) }
    val doneBarcode = remember { arrayOfNulls<String>(1) }

    fun say(s: String) { pill = s; scope.launch { delay(1600); if (pill == s) pill = null } }
    fun closeSheet() {
        open = null
        if (!added) doneBarcode[0] = null // not wanted: the same book may be tried again
        added = false
        quietUntil[0] = SystemClock.uptimeMillis() + 900
    }

    val view = remember {
        PreviewView(ctx).apply {
            implementationMode = PreviewView.ImplementationMode.COMPATIBLE // so the picture can be taken from the screen
            scaleType = PreviewView.ScaleType.FILL_CENTER
            keepScreenOn = true
        }
    }

    fun capture(at: Frame, barcode: String?, seen: List<Block>) {
        val screen = view.bitmap ?: return
        val l = at.left.toInt().coerceIn(0, screen.width - 2)
        val t = at.top.toInt().coerceIn(0, screen.height - 2)
        val w = at.width.toInt().coerceIn(1, screen.width - l)
        val h = at.height.toInt().coerceIn(1, screen.height - t)
        val s = Shot(screen, Rect(l.toFloat(), t.toFloat(), (l + w).toFloat(), (t + h).toFloat()))
        val blocks = steady.best.orEmpty().ifEmpty { seen }
        haptic.performHapticFeedback(HapticFeedbackType.Confirm)
        flying = s
        steady.reset(skip = blocks)
        val done = doneBarcode[0]
        if (barcode != null) doneBarcode[0] = barcode
        quietUntil[0] = SystemClock.uptimeMillis() + 900
        hold = 0f; target = null
        reader.execute {
            // The still picture is sharper than what the camera reads from, and it can show a barcode that was missed.
            val code = barcode ?: barcodeIn(screen)?.also { found ->
                if (found == done || lib.data.scans.any { it.barcode == found }) { ctx.mainExecutor.execute { say("Already scanned") }; return@execute }
                ctx.mainExecutor.execute { doneBarcode[0] = found }
            }
            lib.queue(Scan(UUID.randomUUID().toString(), code, blocks, System.currentTimeMillis()), s.jpeg())
        }
    }

    val controller = remember { LifecycleCameraController(ctx) }
    DisposableEffect(Unit) {
        val main = ContextCompat.getMainExecutor(ctx)
        val text = textReader()
        val codes = codeReader()
        val things = ObjectDetection.getClient(ObjectDetectorOptions.Builder().setDetectorMode(ObjectDetectorOptions.STREAM_MODE).build())
        controller.setEnabledUseCases(CameraController.IMAGE_ANALYSIS)
        // The bars of a whole book in view are too thin in a smaller picture.
        controller.imageAnalysisResolutionSelector = ResolutionSelector.Builder()
            .setResolutionStrategy(ResolutionStrategy(Size(1920, 1080), ResolutionStrategy.FALLBACK_RULE_CLOSEST_HIGHER_THEN_LOWER)).build()
        controller.setImageAnalysisAnalyzer(main, MlKitAnalyzer(listOf(things, text, codes), ImageAnalysis.COORDINATE_SYSTEM_VIEW_REFERENCED, main) { r ->
            val now = SystemClock.uptimeMillis()
            if (open != null || now < quietUntil[0]) return@MlKitAnalyzer
            val thing = r.getValue(things)?.maxByOrNull { it.boundingBox.width() * it.boundingBox.height() }?.boundingBox
                ?.let { Frame(it.left.toFloat(), it.top.toFloat(), it.right.toFloat(), it.bottom.toFloat()) }
            val (frame, blocks) = readCover(thing, r.getValue(text), view.width.toFloat(), view.height.toFloat())
            target = frame
            // A book's barcode is certain, so it needs no holding still.
            val code = r.getValue(codes)?.firstNotNullOfOrNull(::isbn)
            if (code != null) {
                if (code == doneBarcode[0]) return@MlKitAnalyzer // the back of the book just dealt with
                if (lib.data.scans.any { it.barcode == code }) { if (pill == null) say("Already scanned"); return@MlKitAnalyzer }
                val b = r.getValue(codes)?.firstOrNull { it.rawValue == code }?.boundingBox
                capture(frame ?: b?.let { Frame(it.left.toFloat(), it.top.toFloat(), it.right.toFloat(), it.bottom.toFloat()) } ?: return@MlKitAnalyzer, code, blocks)
                return@MlKitAnalyzer
            }
            hold = steady.see(frame, blocks, now)
            if (hold >= 1f && frame != null) capture(frame, null, blocks)
        })
        controller.bindToLifecycle(ctx as LifecycleOwner)
        view.controller = controller
        onDispose {
            controller.clearImageAnalysisAnalyzer()
            controller.unbind()
            text.close(); codes.close(); things.close()
        }
    }
    LaunchedEffect(torch) { controller.enableTorch(torch) }
    BackHandler { if (open != null) closeSheet() else close() }
    // A small tick when a book was found.
    val ready = scans.count { it.match != null }
    val before = remember { intArrayOf(ready) }
    LaunchedEffect(ready) { if (ready > before[0]) haptic.performHapticFeedback(HapticFeedbackType.SegmentTick); before[0] = ready }

    AndroidView({ view }, Modifier.fillMaxSize())
    Finder(target, hold)

    Row(Modifier.fillMaxWidth().statusBarsPadding().padding(14.dp), horizontalArrangement = Arrangement.SpaceBetween) {
        Round("Close", "×") { close() }
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            val gallery = LocalGallery.current
            Round("Pick photos", null, glyph = Glyph.PHOTO) { close(); gallery() }
            Round("Light", null, on = torch) { torch = !torch }
        }
    }
    // Lettering that cannot be read never starts by itself, so after a moment there is a button.
    var slow by remember { mutableStateOf(false) }
    LaunchedEffect(flying, open) { slow = false; if (flying == null && open == null) { delay(3000); slow = true } }
    if (slow) Box(
        Modifier.align(Alignment.BottomCenter).navigationBarsPadding().padding(bottom = if (scans.isEmpty()) 34.dp else 104.dp)
            .press({ capture(target ?: view.run { Frame(width * 0.1f, height * 0.15f, width * 0.9f, height * 0.85f) }, null, emptyList()) })
            .size(74.dp).border(4.dp, Color.White, CircleShape).padding(9.dp).clip(CircleShape).background(Color.White)
            .semantics { contentDescription = "Take the picture" },
    )
    Pill(pill, Modifier.align(Alignment.TopCenter).statusBarsPadding().padding(top = 18.dp))

    // The newest first, where the picture lands.
    var tray by remember { mutableStateOf<Rect?>(null) }
    Box(Modifier.align(Alignment.BottomStart).fillMaxWidth().navigationBarsPadding().padding(bottom = 18.dp).height(64.dp).onGloballyPositioned { tray = Rect(it.positionInRoot(), it.size.toSize()) }) {
        Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 14.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            scans.asReversed().forEach { key(it.id) { Waiting(it) { open = it.id } } }
        }
    }
    val f = flying
    val to = tray
    if (f != null && to != null) Flying(f, to) { if (flying === f) flying = null }

    open?.let { id ->
        Sheet(::closeSheet) {
            key(id) { ConfirmSheet(id, next = { open = it }, close = ::closeSheet, say = { text, _ -> added = true; haptic.performHapticFeedback(HapticFeedbackType.Confirm); say(text) }) }
        }
    }
}

/** The cover shrinks into the first place of the [tray]. */
@Composable
private fun Flying(s: Shot, tray: Rect, landed: () -> Unit) {
    val photo = remember(s) { s.cover.asImageBitmap() }
    val fly = remember(s) { Animatable(0f) }
    LaunchedEffect(s) { fly.animateTo(1f, spring(1f, 170f)); landed() }
    val d = LocalDensity.current
    fun mix(a: Float, b: Float) = a + (b - a) * fly.value
    val left = with(d) { 14.dp.toPx() }
    val w = mix(s.at.width, with(d) { 43.dp.toPx() })
    val h = mix(s.at.height, tray.height)
    Image(
        photo, null,
        Modifier.graphicsLayer { translationX = mix(s.at.left, tray.left + left); translationY = mix(s.at.top, tray.top) }
            .size(with(d) { w.toDp() }, with(d) { h.toDp() }).clip(RoundedCornerShape(8.dp)),
        contentScale = ContentScale.Crop,
    )
}

/**
 * The cover's place on screen and the lines on it, measured from the cover itself.
 * [thing] is the most prominent object; when the text says otherwise, the text wins.
 */
fun readCover(thing: Frame?, text: Text?, viewWidth: Float, viewHeight: Float): Pair<Frame?, List<Block>> {
    val lines = text?.textBlocks.orEmpty().flatMap { it.lines }.filter { it.boundingBox != null && it.text.any(Char::isLetter) }
    if (lines.isEmpty() || viewWidth <= 0f) return thing to emptyList()
    fun Frame.holds(l: Text.Line) = l.boundingBox!!.let { it.exactCenterX() in left..right && it.exactCenterY() in top..bottom }
    // Letters count, not lines: a shelf behind the book has many small lines.
    fun size(l: Text.Line) = l.boundingBox!!.let { it.width().toLong() * it.height() }
    val all = lines.sumOf(::size)
    val frame = thing?.takeIf { t -> lines.filter { t.holds(it) }.sumOf(::size) * 2 >= all } ?: run {
        // No clear object: a little more than the text itself. Tiny far-away text does not stretch it.
        val big = lines.sortedByDescending(::size).let { s -> s.filter { size(it) * 12 >= size(s.first()) } }.map { it.boundingBox!! }
        val l = big.minOf { it.left }.toFloat(); val r = big.maxOf { it.right }.toFloat()
        val t = big.minOf { it.top }.toFloat(); val b = big.maxOf { it.bottom }.toFloat()
        val pad = (r - l) * 0.12f
        Frame((l - pad).coerceAtLeast(0f), (t - pad).coerceAtLeast(0f), (r + pad).coerceAtMost(viewWidth), (b + pad).coerceAtMost(viewHeight))
    }
    // Too far away to read well: keep looking.
    if (frame.width < viewWidth * 0.22f) return null to emptyList()
    val blocks = lines.filter { frame.holds(it) }.map { l ->
        val box = l.boundingBox!!
        // The letter height along the line itself, so a tilted book does not look like huge type.
        val c = l.cornerPoints
        val tall = if (c != null && c.size == 4) hypot((c[3].x - c[0].x).toFloat(), (c[3].y - c[0].y).toFloat()) else box.height().toFloat()
        Block(l.text, (box.top - frame.top) / frame.height, (box.left - frame.left) / frame.width, tall / frame.height)
    }
    return frame to blocks
}

/** Four corners that glide to the cover and turn amber as the hold fills up. */
@Composable
private fun Finder(target: Frame?, hold: Float) {
    androidx.compose.foundation.layout.BoxWithConstraints(Modifier.fillMaxSize()) {
        val w = constraints.maxWidth.toFloat()
        val h = constraints.maxHeight.toFloat()
        val rest = Frame(w * 0.16f, h * 0.5f - w * 0.51f, w * 0.84f, h * 0.5f + w * 0.51f)
        val to = target ?: rest
        val move = spring<Float>(dampingRatio = 0.85f, stiffness = 260f)
        val l by animateFloatAsState(to.left, move, label = "l")
        val t by animateFloatAsState(to.top, move, label = "t")
        val r by animateFloatAsState(to.right, move, label = "r")
        val b by animateFloatAsState(to.bottom, move, label = "b")
        val seen by animateFloatAsState(if (target != null) 1f else 0f, tween(200), label = "seen")
        val full by animateFloatAsState(hold, tween(140), label = "hold")
        Canvas(Modifier.fillMaxSize()) {
            val round = 14.dp.toPx()
            val hole = Path().apply {
                fillType = PathFillType.EvenOdd
                addRect(Rect(0f, 0f, size.width, size.height))
                addRoundRect(androidx.compose.ui.geometry.RoundRect(Rect(l, t, r, b), CornerRadius(round)))
            }
            drawPath(hole, Color.Black.copy(alpha = 0.28f))
            val arm = minOf(r - l, b - t) * (0.13f + 0.37f * full)
            val ink = lerp(Color.White.copy(alpha = 0.75f), Amber, maxOf(full, seen * 0.35f))
            val pen = Stroke((3f + 1.5f * full).dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round)
            // The corners grow along the edges and meet when the picture is taken.
            for ((x, y, sx, sy) in listOf(listOf(l, t, 1f, 1f), listOf(r, t, -1f, 1f), listOf(l, b, 1f, -1f), listOf(r, b, -1f, -1f))) {
                drawPath(Path().apply {
                    moveTo(x, y + sy * arm.coerceAtLeast(round))
                    lineTo(x, y + sy * round)
                    quadraticTo(x, y, x + sx * round, y)
                    lineTo(x + sx * arm.coerceAtLeast(round), y)
                }, ink, style = pen)
            }
        }
    }
}

@Composable
private fun Round(label: String, text: String?, modifier: Modifier = Modifier, on: Boolean = false, glyph: Glyph = Glyph.BOLT, onClick: () -> Unit) {
    Box(modifier.press(onClick).size(44.dp).clip(CircleShape).background(if (on) Amber else Color.Black.copy(alpha = 0.5f)).semantics { contentDescription = label },
        contentAlignment = Alignment.Center) {
        val ink = if (on) Color.Black else Color.White
        if (text != null) T(text, size = 24.sp, color = ink) else GlyphIcon(glyph, ink)
    }
}

@Composable
private fun Pill(text: String?, modifier: Modifier) {
    var last by remember { mutableStateOf("") }
    if (text != null) last = text
    val a by animateFloatAsState(if (text != null) 1f else 0f, calm(), label = "pill")
    if (a > 0f) Box(modifier.graphicsLayer { alpha = a; translationY = (a - 1f) * 40f }.clip(RoundedCornerShape(99.dp)).background(Color.White).padding(horizontal = 18.dp, vertical = 9.dp)) {
        T(last, size = 15.sp, weight = 600, color = Color.Black)
    }
}
