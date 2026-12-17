package dev.local.vault.ui

import android.content.ClipData
import android.content.ClipDescription
import android.content.ClipboardManager
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.os.Handler
import android.os.Looper
import android.os.PersistableBundle
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputConnection
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.spring
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.InterceptPlatformTextInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.PlatformTextInputMethodRequest
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.local.vault.loans.Lenders
import kotlinx.coroutines.launch
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.graphics.ImageBitmap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Springs from the design: critically damped by default, a little bounce only after a gesture. */
fun <T> calm() = spring<T>(dampingRatio = 1f, stiffness = 400f)
fun <T> flick() = spring<T>(dampingRatio = 0.8f, stiffness = 400f)

/** Scales to 0.97 the instant a finger lands, springs back on release; tap and long-press callbacks. */
fun Modifier.press(onClick: (() -> Unit)?, onLongClick: (() -> Unit)? = null): Modifier =
    if (onClick == null && onLongClick == null) this else composed {
        val scale = remember { Animatable(1f) }
        val scope = rememberCoroutineScope()
        val haptic = LocalHapticFeedback.current
        graphicsLayer { scaleX = scale.value; scaleY = scale.value }
            .pointerInput(onClick, onLongClick) {
                detectTapGestures(
                    onPress = {
                        scope.launch { scale.animateTo(0.97f, spring(1f, 1500f)) }
                        tryAwaitRelease()
                        scope.launch { scale.animateTo(1f, spring(0.7f, 600f)) }
                    },
                    onTap = { onClick?.invoke() },
                    onLongPress = onLongClick?.let { f -> { haptic.performHapticFeedback(HapticFeedbackType.LongPress); f() } },
                )
            }
    }

@Composable
fun Tile(
    modifier: Modifier = Modifier,
    onClick: (() -> Unit)? = null,
    onLongClick: (() -> Unit)? = null,
    color: Color = LocalP.current.tile,
    padding: Dp = 18.dp,
    content: @Composable ColumnScope.() -> Unit,
) = Column(
    modifier.press(onClick, onLongClick).clip(RoundedCornerShape(26.dp)).background(color).padding(padding),
    content = content,
)

@Composable
fun Chip(text: String, modifier: Modifier = Modifier, filled: Boolean = true, onClick: (() -> Unit)? = null) {
    val p = LocalP.current
    Box(
        modifier.press(onClick).clip(RoundedCornerShape(99.dp))
            .then(if (filled) Modifier.background(p.raised) else Modifier.drawBehind {
                drawRoundRect(p.muted.copy(alpha = 0.5f), cornerRadius = androidx.compose.ui.geometry.CornerRadius(size.height / 2),
                    style = androidx.compose.ui.graphics.drawscope.Stroke(1.dp.toPx(), pathEffect = androidx.compose.ui.graphics.PathEffect.dashPathEffect(floatArrayOf(8f, 6f))))
            })
            .padding(horizontal = 12.dp, vertical = 7.dp),
    ) { T(text, size = 14.sp, color = if (filled) p.fg else p.muted, weight = if (filled) 600 else 400) }
}

@Composable
fun Button(text: String, modifier: Modifier = Modifier, enabled: Boolean = true, danger: Boolean = false, quiet: Boolean = false, onClick: () -> Unit) {
    val p = LocalP.current
    val bg = when { quiet -> p.raised; danger -> p.red; else -> p.fg }
    val fg = when { quiet -> p.fg; danger -> Color.White; else -> p.onFg }
    Box(
        modifier.height(52.dp).press(if (enabled) onClick else null).clip(RoundedCornerShape(26.dp)).background(bg.copy(alpha = if (enabled) 1f else 0.35f)),
        contentAlignment = Alignment.Center,
    ) { T(text, color = fg, weight = 600) }
}

@Composable
fun Field(
    value: TextFieldValue,
    onValue: (TextFieldValue) -> Unit,
    placeholder: String,
    modifier: Modifier = Modifier,
    password: Boolean = false,
    numeric: Boolean = false,
    focus: FocusRequester? = null,
    imeAction: ImeAction = ImeAction.Done,
    onDone: () -> Unit = {},
) {
    val p = LocalP.current
    BasicTextField(
        value = value,
        onValueChange = onValue,
        singleLine = true,
        textStyle = TextStyle(fontFamily = Grotesk, fontSize = 17.sp, color = p.fg, fontWeight = FontWeight(500)),
        cursorBrush = SolidColor(p.fg),
        visualTransformation = if (password) PasswordVisualTransformation('•') else VisualTransformation.None,
        keyboardOptions = KeyboardOptions(
            autoCorrectEnabled = false,
            keyboardType = when { password -> KeyboardType.Password; numeric -> KeyboardType.Number; else -> KeyboardType.Text },
            imeAction = imeAction,
        ),
        // "Next" keeps the default (move to the next field); every other action runs onDone.
        keyboardActions = if (imeAction == ImeAction.Next) KeyboardActions.Default else KeyboardActions(onAny = { onDone() }),
        modifier = modifier.then(if (focus != null) Modifier.focusRequester(focus) else Modifier),
        decorationBox = { inner ->
            Box(Modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp)).background(p.raised).padding(horizontal = 18.dp, vertical = 15.dp)) {
                if (value.text.isEmpty()) T(placeholder, size = 17.sp, color = p.muted)
                inner()
            }
        },
    )
}

/**
 * Every text field in the app tells the keyboard not to learn what is typed (no personalised dictionary,
 * no suggestions built from passwords or amounts). Compose has no direct option, so this wraps the input request.
 */
@OptIn(ExperimentalComposeUiApi::class)
@Composable
fun NoKeyboardLearning(content: @Composable () -> Unit) = InterceptPlatformTextInput(
    interceptor = { request, next ->
        next.startInputMethod(object : PlatformTextInputMethodRequest {
            override fun createInputConnection(outAttributes: EditorInfo): InputConnection =
                request.createInputConnection(outAttributes).also {
                    outAttributes.imeOptions = outAttributes.imeOptions or EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING
                }
        })
    },
    content = content,
)

/** Bottom sheet: rises with a spring, follows the finger, flicks or drags closed. */
@Composable
fun Sheet(onClose: () -> Unit, content: @Composable ColumnScope.() -> Unit) {
    val p = LocalP.current
    val y = remember { Animatable(1600f) }
    val scope = rememberCoroutineScope()
    LaunchedEffect(Unit) { y.animateTo(0f, spring(0.86f, 300f)) }
    fun close(v: Float = 0f) = scope.launch { y.animateTo(1600f, spring(1f, 400f), initialVelocity = v); onClose() }
    Box(Modifier.fillMaxSize()) {
        Box(Modifier.fillMaxSize().graphicsLayer { alpha = (1f - y.value / 1600f).coerceIn(0f, 1f) }.background(Color.Black.copy(alpha = 0.6f)).press({ close() }))
        Column(
            Modifier.align(Alignment.BottomCenter).fillMaxWidth()
                .graphicsLayer { translationY = y.value }
                .clip(RoundedCornerShape(topStart = 30.dp, topEnd = 30.dp)).background(p.tile)
                .pointerInput(Unit) {
                    var vel = 0f
                    detectVerticalDragGestures(
                        onVerticalDrag = { ch, d ->
                            ch.consume(); vel = d * 60f
                            scope.launch { y.snapTo((y.value + d).let { if (it < 0) it * 0.3f else it }) }
                        },
                        onDragEnd = { if (y.value + vel * 0.2f > 220f) close(vel) else scope.launch { y.animateTo(0f, flick(), initialVelocity = vel) } },
                    )
                }
                .navigationBarsPadding().imePadding().padding(start = 20.dp, end = 20.dp, top = 10.dp, bottom = 20.dp),
        ) {
            Box(Modifier.align(Alignment.CenterHorizontally).width(38.dp).height(5.dp).clip(RoundedCornerShape(3.dp)).background(p.muted.copy(alpha = 0.4f)))
            androidx.compose.foundation.layout.Spacer(Modifier.height(14.dp))
            content()
        }
    }
}

@Composable
fun Row2(modifier: Modifier = Modifier, gap: Dp = 8.dp, content: @Composable androidx.compose.foundation.layout.RowScope.() -> Unit) =
    Row(modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(gap), verticalAlignment = Alignment.CenterVertically, content = content)

// ---------- logos ----------

private val parsedPaths = HashMap<String, androidx.compose.ui.graphics.Path>()

/**
 * A site or app logo, offline. Order: the linked app's own icon, a bundled Simple Icons mark,
 * the icon of an installed app that opens the site, then a lettermark in the lender's or a derived color.
 * App icons are found off the main thread and kept for the whole process, so fast scrolling stays smooth.
 */
@Composable
fun Logo(keys: List<String>, title: String, size: Dp, modifier: Modifier = Modifier) {
    val ctx = LocalContext.current
    val shape = RoundedCornerShape(size * 0.28f)
    val icon = remember(keys) {
        keys.firstNotNullOfOrNull { k -> dev.local.vault.autofill.Domains.registrable(k)?.let { LogoData.ICONS[it] } ?: LogoData.ICONS[k] }
            ?: keys.firstNotNullOfOrNull { k -> nameOf(k)?.let { bundledByName[it] } }
    }
    val appIcon by produceState(appIconFor(ctx, keys, icon != null, cachedOnly = true), keys) {
        if (value == null) value = withContext(Dispatchers.Default) { appIconFor(ctx, keys, icon != null, cachedOnly = false) }
    }
    appIcon?.let { Image(it, title, modifier.size(size).clip(shape)); return }
    Box(modifier.size(size).clip(shape).background(if (icon != null) Color.White else letterColor(title)), contentAlignment = Alignment.Center) {
        if (icon != null) {
            val path = remember(icon) { parsedPaths.getOrPut(icon.path) { PathParser().parsePathString(icon.path).toPath() } }
            androidx.compose.foundation.Canvas(Modifier.size(size * 0.6f)) {
                val s = this.size.minDimension / 24f
                drawContext.transform.scale(s, s, androidx.compose.ui.geometry.Offset.Zero)
                drawPath(path, Color(icon.color))
            }
        } else {
            val mark = Lenders.byName(title)?.mark ?: title.trim().take(1).uppercase()
            T(mark, size = (size.value * if (mark.length > 2) 0.26f else 0.4f).sp, color = Color.White, weight = 700)
        }
    }
}

@Composable
fun Logo(key: String, title: String, size: Dp, modifier: Modifier = Modifier) = Logo(listOf(key), title, size, modifier)

private fun letterColor(title: String): Color {
    Lenders.byName(title)?.let { return Color(it.color) }
    val hues = listOf(0xFF3D5AFE, 0xFF00897B, 0xFF8E24AA, 0xFFD81B60, 0xFF6D4C41, 0xFF546E7A, 0xFFEF6C00, 0xFF2E7D32)
    return Color(hues[Math.floorMod(title.lowercase().hashCode(), hues.size)])
}

/** Installed apps with a launcher icon, as (label, package), sorted by label. Browsers and Vault itself are left out. */
fun launcherApps(ctx: Context): List<Pair<String, String>> {
    val pm = ctx.packageManager
    return pm.queryIntentActivities(android.content.Intent(android.content.Intent.ACTION_MAIN).addCategory(android.content.Intent.CATEGORY_LAUNCHER), 0)
        .map { it.loadLabel(pm).toString() to it.activityInfo.packageName }
        .filter { (_, pkg) -> pkg != ctx.packageName && !dev.local.vault.autofill.Fill.isBrowser(pkg) }
        .distinctBy { it.second }
        .sortedBy { it.first.lowercase() }
}

// Per key: an ImageBitmap, or NO_ICON once we know there is none. Lives as long as the process.
private val iconCache = java.util.concurrent.ConcurrentHashMap<String, Any>()
private val NO_ICON = Any()
@Volatile private var browserPkgs: Set<String>? = null

/** The linked app's icon, else (only when no bundled logo) the icon of an installed app that opens the site. */
private fun appIconFor(ctx: Context, keys: List<String>, hasBundled: Boolean, cachedOnly: Boolean): ImageBitmap? {
    fun cached(k: String, make: () -> ImageBitmap?): ImageBitmap? {
        iconCache[k]?.let { return it as? ImageBitmap }
        if (cachedOnly) return null
        return make().also { iconCache[k] = it ?: NO_ICON }
    }
    keys.filter { isPackageName(it) }.forEach { pkg -> cached("app:$pkg") { appIconOf(ctx, pkg) }?.let { return it } }
    if (hasBundled) return null
    keys.filter { it.contains('.') && !it.contains(' ') }.forEach { k ->
        val host = k.substringAfter("://").substringBefore('/').substringBefore(':').lowercase()
        val site = dev.local.vault.autofill.Domains.registrable(k) ?: return@forEach
        cached("site:$host") { siteAppOf(ctx, listOf(host, site, "www.$site"))?.let { appIconOf(ctx, it) } }?.let { return it }
    }
    // Most apps don't declare their website, so also match by name: hoyolab.com or "HoYoLAB" -> the HoYoLAB app.
    keys.mapNotNull { nameOf(it) }.distinct().forEach { name ->
        cached("name:$name") { nameAppOf(ctx, name)?.let { appIconOf(ctx, it) } }?.let { return it }
    }
    return null
}

/** A comparable name for a key: "https://www.amazon.co.uk/" -> "amazon", "Genshin Impact" -> "genshinimpact". Null if too short to trust. */
private fun nameOf(k: String): String? {
    val raw = if (k.contains("://") || (k.contains('.') && !k.contains(' '))) dev.local.vault.autofill.Domains.registrable(k)?.substringBefore('.') ?: k else k
    return raw.lowercase().filter { it.isLetterOrDigit() }.takeIf { it.length >= 4 && it !in GENERIC }
}

// Words in many package names or hosts, so they say nothing about which app or site it is.
private val GENERIC = setOf("android", "mobile", "client", "mediaclient", "google", "accounts", "account", "login", "apps", "shopping", "online", "secure")

private val bundledByName: Map<String, Icon> by lazy {
    val m = HashMap<String, Icon>()
    LogoData.ICONS.forEach { (k, v) -> nameOf(k)?.let { m.putIfAbsent(it, v) } }
    m
}

@Volatile private var launcherCache: List<Pair<String, String>>? = null

/** An installed app whose name or package matches: "hoyolab" -> com.mihoyo.hoyolab ("HoYoLAB"). For the icon only, never for autofill. */
private fun nameAppOf(ctx: Context, name: String): String? {
    val apps = launcherCache ?: launcherApps(ctx).also { launcherCache = it }
    return apps.firstOrNull { (label, _) -> label.lowercase().filter { it.isLetterOrDigit() } == name }?.second
        ?: apps.firstOrNull { (_, pkg) -> pkg.lowercase().split('.').any { it == name } }?.second
}

private fun isPackageName(k: String) = k.contains('.') && !k.contains('/') && !k.contains(':') && !k.contains(' ')

/** An installed, non-browser app that declares it opens one of these hosts (from its own intent filters). */
private fun siteAppOf(ctx: Context, hosts: List<String>): String? {
    val pm = ctx.packageManager
    fun handlers(url: String) = pm.queryIntentActivities(
        android.content.Intent(android.content.Intent.ACTION_VIEW, android.net.Uri.parse(url)).addCategory(android.content.Intent.CATEGORY_BROWSABLE),
        android.content.pm.PackageManager.MATCH_ALL,
    ).map { it.activityInfo.packageName }
    // Apps that open any https link are browsers, not the site's app.
    val browsers = browserPkgs ?: handlers("https://example.invalid/").toSet().also { browserPkgs = it }
    return hosts.distinct().flatMap { handlers("https://$it/") }
        .firstOrNull { it !in browsers && it != ctx.packageName && !dev.local.vault.autofill.Fill.isBrowser(it) }
}

private fun appIconOf(ctx: Context, pkg: String) = try {
    ctx.packageManager.getApplicationIcon(pkg).let { d ->
        val b = Bitmap.createBitmap(96, 96, Bitmap.Config.ARGB_8888)
        d.setBounds(0, 0, 96, 96); d.draw(Canvas(b)); b.asImageBitmap()
    }
} catch (e: Exception) {
    null
}

// ---------- clipboard ----------

private val clipHandler = Handler(Looper.getMainLooper())

/** Copies as sensitive (hidden from clipboard previews) and clears it after 30 s if it is still ours. */
fun copySecret(ctx: Context, label: String, text: String) {
    val cm = ctx.getSystemService(ClipboardManager::class.java)
    val clip = ClipData.newPlainText(label, text).apply {
        description.extras = PersistableBundle().apply { putBoolean(ClipDescription.EXTRA_IS_SENSITIVE, true) }
    }
    cm.setPrimaryClip(clip)
    clipHandler.removeCallbacksAndMessages(null)
    clipHandler.postDelayed({
        if (cm.primaryClip?.getItemAt(0)?.text?.toString() == text) cm.clearPrimaryClip()
    }, 30_000)
}

@Composable
fun BoxScope.Toast(text: String?, action: Pair<String, () -> Unit>? = null) {
    if (text == null) return
    val p = LocalP.current
    Row(
        Modifier.align(Alignment.BottomCenter).padding(bottom = 96.dp).clip(RoundedCornerShape(99.dp)).background(p.fg).padding(start = 18.dp, end = if (action != null) 6.dp else 18.dp, top = 6.dp, bottom = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        T(text, Modifier.padding(vertical = 5.dp), size = 14.sp, color = p.onFg, weight = 600)
        action?.let { (label, f) ->
            Box(Modifier.padding(start = 10.dp).press(f).clip(RoundedCornerShape(99.dp)).background(p.onFg).padding(horizontal = 14.dp, vertical = 7.dp)) {
                T(label, size = 14.sp, color = p.fg, weight = 700)
            }
        }
    }
}
