package dev.local.vault.ui

import android.app.Activity
import android.net.Uri
import android.view.autofill.AutofillManager
import androidx.activity.compose.LocalActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearOutSlowInEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.semantics.toggleableState
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.credentials.CredentialManagerCallback
import androidx.credentials.providerevents.ProviderEventsManager
import androidx.credentials.providerevents.exception.ImportCredentialsException
import androidx.credentials.providerevents.transfer.CredentialTypes
import androidx.credentials.providerevents.transfer.ImportCredentialsRequest
import androidx.credentials.providerevents.transfer.ProviderImportCredentialsResponse
import dev.local.vault.authenticate
import dev.local.vault.backup.Backup
import dev.local.vault.canUseBiometric
import dev.local.vault.crypto.Keystore
import dev.local.vault.data.CsvImport
import dev.local.vault.data.CxfImport
import dev.local.vault.repo
import kotlin.math.roundToInt
import kotlinx.coroutines.launch

@Composable
fun SettingsScreen(sheet: (SheetKind) -> Unit, say: (String) -> Unit) {
    val ctx = LocalContext.current
    val act = ctx as Activity
    val repo = ctx.repo
    val p = LocalP.current
    var tick by remember { mutableIntStateOf(0) } // bumps to re-read prefs after an action
    val m = repo.meta
    @Suppress("UNUSED_EXPRESSION") tick // read so the preference values below refresh after each action

    Column(
        Modifier.fillMaxSize().statusBarsPadding().verticalScroll(rememberScrollState()).padding(horizontal = 14.dp).padding(top = 10.dp, bottom = 110.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        T("Settings", Modifier.padding(horizontal = 8.dp, vertical = 6.dp), size = 30.sp, weight = 700)

        BackupTile(say)
        GoogleTile(say)

        // Both can change in Android's own settings: looked up again on every return to the app.
        val here = LocalWindowInfo.current.isWindowFocused
        val fill = remember(here) { ctx.getSystemService(AutofillManager::class.java)?.hasEnabledAutofillServices() == true }
        val finger = remember(here, tick) { repo.hasBio() }
        val canFinger = remember(here) { act.canUseBiometric() }
        var filled by remember { mutableStateOf(fill) }
        LaunchedEffect(fill) { if (fill && !filled) say("Turn it on in Chrome too: Settings, Autofill services"); filled = fill }
        Row(Modifier.height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Toggle(Glyph.FINGER, "Fingerprint", if (finger) "On" else if (canFinger) "Off" else "None set up on this phone", finger, Modifier.weight(1f), if (!finger && !canFinger) null else ({
                if (finger) { repo.disableBio(); say("Fingerprint unlock off"); tick++ }
                else act.authenticate(Keystore.bioCipherForEncrypt(), "Turn on fingerprint unlock", onOk = { c -> repo.enableBio(c); say("Fingerprint unlock on"); tick++ })
            }))
            Toggle(Glyph.FILL, "Autofill", if (fill) "On" else "Off", fill, Modifier.weight(1f)) { openAutofillSettings(act) }
        }

        Tile(Modifier.fillMaxWidth()) {
            val stops = listOf(30 to "30 s", 60 to "1 min", 300 to "5 min")
            val at = stops.indexOfFirst { it.first == m.getInt("autoLockSec", 60) }.coerceAtLeast(0)
            Row(verticalAlignment = Alignment.CenterVertically) {
                T("Lock after leaving", Modifier.weight(1f), weight = 600)
                Num(stops[at].second, 26.sp)
            }
            Gap(14)
            Stops(stops.map { it.second }, at) { m.edit().putInt("autoLockSec", stops[it].first).apply(); tick++ }
        }

        Tile(Modifier.fillMaxWidth()) {
            val themes = listOf("dark" to "Dark", "light" to "Light", "system" to "System")
            Segments(themes.map { it.second }, themes.indexOfFirst { it.first == UiPrefs.theme }) { m.edit().putString("theme", themes[it].first).apply(); UiPrefs.theme = themes[it].first }
            Gap(18)
            Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween) {
                Wood.entries.forEach { w ->
                    val on = UiPrefs.wood == w
                    Column(
                        Modifier.press({ m.edit().putString("wood", w.name).apply(); UiPrefs.wood = w })
                            .semantics(mergeDescendants = true) { contentDescription = "${w.label} bookcase"; selected = on; role = Role.RadioButton },
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        val ring by animateColorAsState(if (on) p.fg else p.fg.copy(0f), calm(), label = "wood")
                        LittleCase(w, Modifier.border(2.5.dp, ring, RoundedCornerShape(13.dp)).padding(5.5.dp).size(60.dp, 76.dp).clip(RoundedCornerShape(8.dp)))
                        Gap(7)
                        T(w.label, size = 13.sp, weight = if (on) 700 else 500, color = if (on) p.fg else p.muted)
                    }
                }
            }
        }

        Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(p.tile)) {
            Line("Change master password") { sheet(SheetKind.Password) }
            Line("Import passwords") { sheet(SheetKind.Import) }
            Line("Restore from backup") { sheet(SheetKind.Restore) }
            Line("What leaves this phone") { sheet(SheetKind.Privacy) }
            Line("Perch", remember { ctx.packageManager.getPackageInfo(ctx.packageName, 0).versionName }, null)
        }
    }
}

/** White on red. Deeper than the red of the texts, on which white would be hard to read. */
private val Alarm = Color(0xFFCB2D22).let { Palette(it, it, Color(0xFFA2231A), Color.White, Color.White.copy(0.92f), Color.White, it) }

/** The largest tile, because losing this phone without a backup loses everything. Red when it needs you. */
@Composable
private fun BackupTile(say: (String) -> Unit) {
    val act = LocalActivity.current!!
    val bg = rememberBg()
    val m = act.repo.meta
    @Suppress("UNUSED_EXPRESSION") Backup.version // read again after each attempt
    val uri = m.getString("backupUri", null)
    val last = m.getLong("lastBackup", 0)
    val error = m.getString("backupError", null)
    var running by remember { mutableStateOf(false) }
    val pick = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/octet-stream")) { to ->
        if (to != null) { saveBackupUri(act, to); say("Backing up to the new place") }
    }
    fun choose() = pick.launch("vault-backup.vbk")
    val p = LocalP.current
    val bad = uri == null || error != null
    // How long it takes is not known: the fill slows down on its way and stays there until the file is read back.
    val part by animateFloatAsState(if (running) 0.94f else 0f, if (running) tween(2500, easing = LinearOutSlowInEasing) else snap(), label = "backup")
    CompositionLocalProvider(LocalP provides if (bad) Alarm else p) {
        val q = LocalP.current
        Tile(Modifier.fillMaxWidth(), color = q.tile, padding = 0.dp) {
            Column(Modifier.fillMaxWidth().drawBehind { drawRect(q.raised, size = Size(size.width * part, size.height)) }.padding(18.dp)) {
                T(if (uri == null) "No backup yet" else if (error != null) "Backup failed" else "Last backup", weight = 600)
                Num(if (last == 0L) "None" else ago(last).removeSuffix(" ago").replace("just now", "Now"), 62.sp, Modifier.padding(top = 14.dp, bottom = 4.dp), fit = true)
                T(
                    when {
                        uri == null -> "If you lose this phone, everything in Perch is gone. Choose a file in Google Drive."
                        error != null -> error
                        last == 0L -> "The place is set. The first backup follows by itself."
                        else -> "New changes follow by themselves."
                    }, size = 14.sp, color = q.muted,
                )
                Gap(16)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (uri == null) Button("Choose place", Modifier.weight(1f)) { choose() }
                    else {
                        Button(if (running) "Backing up" else if (error != null) "Try again" else "Back up now", Modifier.weight(1f)) {
                            if (!running) { running = true; bg.bg({ Backup.backupNow(act, Uri.parse(uri)) }) { ok -> running = false; say(if (ok) "Backed up" else "Backup failed. Choose the place again.") } }
                        }
                        Button("Change place", Modifier.weight(1f), quiet = true) { choose() }
                    }
                }
            }
        }
    }
}

/** A tile that is a switch: light when on. */
@Composable
private fun Toggle(glyph: Glyph, name: String, state: String, on: Boolean, modifier: Modifier, onClick: (() -> Unit)?) {
    val p = LocalP.current
    val back by animateColorAsState(if (on) p.fg else p.tile, calm(), label = "tile")
    val ink by animateColorAsState(if (on) p.onFg else if (onClick == null) p.muted else p.fg, calm(), label = "ink")
    Tile(modifier.fillMaxHeight().semantics(mergeDescendants = true) { role = Role.Switch; toggleableState = ToggleableState(on) }, onClick, color = back, padding = 16.dp) {
        GlyphIcon(glyph, ink, size = 30.dp)
        Spacer(Modifier.weight(1f).heightIn(min = 34.dp))
        T(name, weight = 600, color = ink)
        T(state, size = 14.sp, color = ink.copy(0.75f))
    }
}

/** A bar with a stop for every choice: drag it, or tap where it should be. */
@Composable
private fun Stops(names: List<String>, at: Int, set: (Int) -> Unit) {
    val p = LocalP.current
    val scope = rememberCoroutineScope()
    val haptic = LocalHapticFeedback.current
    val fill = remember { Animatable(at / names.lastIndex.toFloat()) }
    val now by rememberUpdatedState(at)
    val choose by rememberUpdatedState(set)
    fun to(i: Int) { if (i != now) { haptic.performHapticFeedback(HapticFeedbackType.SegmentTick); choose(i) } }
    fun rest(i: Int) { scope.launch { fill.animateTo(i / names.lastIndex.toFloat(), flick()) } }
    Box(
        Modifier.fillMaxWidth().height(52.dp).clip(CircleShape).background(p.raised)
            .pointerInput(Unit) {
                val end = 26.dp.toPx()
                detectTapGestures { o -> (((o.x - end) / (size.width - 2 * end)).coerceIn(0f, 1f) * names.lastIndex).roundToInt().let { to(it); rest(it) } }
            }
            .pointerInput(Unit) {
                val way = size.width - 52.dp.toPx()
                detectHorizontalDragGestures(onDragEnd = { rest(now) }, onDragCancel = { rest(now) }) { c, by ->
                    c.consume()
                    val f = (fill.value + by / way).coerceIn(0f, 1f)
                    scope.launch { fill.snapTo(f) }
                    to((f * names.lastIndex).roundToInt())
                }
            }
            .semantics {
                contentDescription = "Lock after leaving"; stateDescription = names[at]
                progressBarRangeInfo = ProgressBarRangeInfo(at.toFloat(), 0f..names.lastIndex.toFloat(), names.size - 2)
                setProgress { v -> v.roundToInt().coerceIn(names.indices).let { to(it); rest(it) }; true }
            }
            .drawBehind {
                val w = size.height + (size.width - size.height) * fill.value
                drawRoundRect(p.fg, size = Size(w, size.height), cornerRadius = CornerRadius(size.height / 2))
                drawRoundRect(p.onFg.copy(0.6f), Offset(w - 16.dp.toPx(), size.height / 2 - 10.dp.toPx()), Size(4.dp.toPx(), 20.dp.toPx()), CornerRadius(2.dp.toPx()))
            },
    )
}

/** One of a few, side by side; the light part slides to the chosen one. */
@Composable
private fun Segments(names: List<String>, at: Int, pick: (Int) -> Unit) {
    val p = LocalP.current
    val x by animateFloatAsState(at.toFloat(), flick(), label = "segment")
    Row(Modifier.fillMaxWidth().clip(CircleShape).background(p.raised).padding(4.dp).drawBehind {
        val w = size.width / names.size
        drawRoundRect(p.fg, Offset(w * x, 0f), Size(w, size.height), CornerRadius(size.height / 2))
    }) {
        names.forEachIndexed { i, n ->
            Box(Modifier.weight(1f).height(44.dp).press({ pick(i) }, shrink = false).semantics(mergeDescendants = true) { selected = i == at; role = Role.RadioButton }, contentAlignment = Alignment.Center) {
                T(n, size = 15.sp, weight = 600, color = if (i == at) p.onFg else p.muted, lines = 1)
            }
        }
    }
}

/** A picture of a bookcase, the size of an icon. Real shelves are [Shelf]. */
@Composable
private fun LittleCase(wood: Wood, modifier: Modifier) = Canvas(modifier) {
    val d = density
    val books = listOf(0xFF8A2F2A, 0xFFC9A24A, 0xFF33566B, 0xFF6D7F4E)
    drawRect(wood.front)
    for (r in 0..1) {
        val h = size.height / 2
        val room = Offset(4 * d, r * h); val roomSize = Size(size.width - 8 * d, h - 5 * d)
        drawRect(wood.back, room, roomSize)
        drawRect(Brush.verticalGradient(listOf(Color.Black.copy(0.45f), Color.Black.copy(0.05f)), room.y, room.y + roomSize.height), room, roomSize)
        for (c in 0..1) drawRect(Color(books[r * 2 + c]), Offset(room.x + (5 + 22 * c) * d, room.y + roomSize.height - 28 * d), Size(19 * d, 28 * d))
        drawRect(wood.top, Offset(0f, room.y + roomSize.height), Size(size.width, 2 * d))
    }
}

@Composable
private fun Line(name: String, value: String? = null, onClick: (() -> Unit)?) {
    val p = LocalP.current
    if (name != "Change master password") Box(Modifier.fillMaxWidth().padding(horizontal = 18.dp).height(1.dp).background(p.raised))
    Row(Modifier.fillMaxWidth().press(onClick, shrink = false).heightIn(min = 56.dp).padding(horizontal = 18.dp, vertical = 14.dp), verticalAlignment = Alignment.CenterVertically) {
        T(name, Modifier.weight(1f), weight = 600)
        if (value != null) T(value, color = p.muted) else GlyphIcon(Glyph.NEXT, p.muted, size = 18.dp)
    }
}

@Composable
fun ImportSheet() {
    val ctx = LocalContext.current
    val act = ctx as Activity
    val repo = ctx.repo
    val p = LocalP.current
    val bg = rememberBg()
    var note by remember { mutableStateOf<String?>(null) }
    val pickCsv = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
        if (uri != null) bg.bg({
            runCatching {
                val text = ctx.contentResolver.openInputStream(uri)!!.use { it.readBytes().decodeToString() }
                repo.importLogins(CsvImport.parse(text, System.currentTimeMillis()))
            }
        }) { r ->
            note = r.fold({ "Imported $it new logins. Now delete the CSV file: it holds your passwords unencrypted." }, { it.message ?: "Could not read that file" })
        }
    }
    T("Import passwords", size = 24.sp, weight = 700)
    Gap(6)
    T(note ?: "From Google Password Manager or another app. Android asks which one, then sends the passwords straight to Perch.", color = if (note != null) p.fg else p.muted)
    Gap(18)
    Button("Choose an app", Modifier.fillMaxWidth()) {
        ProviderEventsManager.create(ctx).importCredentialsAsync(
            act, ImportCredentialsRequest(setOf(CredentialTypes.CREDENTIAL_TYPE_BASIC_AUTH, CredentialTypes.CREDENTIAL_TYPE_NOTE), emptySet()),
            null, act.mainExecutor,
            object : CredentialManagerCallback<ProviderImportCredentialsResponse, ImportCredentialsException> {
                override fun onResult(result: ProviderImportCredentialsResponse) {
                    bg.bg({ runCatching { repo.importLogins(CxfImport.parse(result.response.responseJson, System.currentTimeMillis())) } }) { r ->
                        note = r.fold({ "Imported $it new logins." }, { "Could not read what the other app sent: ${it.message}" })
                    }
                }
                override fun onError(e: ImportCredentialsException) {
                    note = e.errorMessage?.toString() ?: "Import cancelled"
                }
            },
        )
    }
    Gap(8)
    Button("Use a CSV file", Modifier.fillMaxWidth(), quiet = true) { pickCsv.launch(arrayOf("text/*", "application/csv", "*/*")) }
}

@Composable
fun PrivacySheet() {
    val p = LocalP.current
    @Composable
    fun Part(title: String, vararg lines: String) {
        T(title, size = 18.sp, weight = 700)
        lines.forEach { T(it, Modifier.padding(top = 6.dp), color = p.muted) }
        Gap(22)
    }
    Part("Stays on this phone", "Passwords, loans and spending. They only leave it inside the encrypted backup, which goes where you put it.")
    Part(
        "Goes online, for the Library only", "The text on a cover you scan", "Your list of books, kept on the server", "Your Google email address, if you sign in", "A book's title, searched on Amazon when you choose a cover",
        "Google's text reader works on the phone and reports only its own usage statistics.",
    )
    Part(
        "How it is encrypted", "Passwords: AES-256-GCM, under a key that only your fingerprint, master password (Argon2id) or recovery code can open.",
        "Loans: a hardware key that works without unlocking, so reminders keep working.",
    )
    Part("Not protected", "A rooted or infected phone while the vault is open.")
}
