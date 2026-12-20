package dev.local.vault.ui

import android.app.Activity
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.local.vault.authenticate
import dev.local.vault.backup.Backup
import dev.local.vault.canUseBiometric
import dev.local.vault.crypto.Keystore
import dev.local.vault.data.VaultFormat
import dev.local.vault.repo
import java.text.DateFormat
import java.util.Date

private const val MIN_PW = 10

@Composable
private fun Screen(content: @Composable ColumnScope.() -> Unit) = Column(
    Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding().imePadding().verticalScroll(rememberScrollState()).padding(horizontal = 22.dp, vertical = 16.dp),
    content = content,
)

@Composable
private fun Title(text: String, sub: String? = null) {
    T(text, size = 30.sp, weight = 700)
    if (sub != null) { Gap(8); T(sub, color = LocalP.current.muted, size = 15.sp) }
    Gap(24)
}

// ---------- first run ----------

@Composable
fun Onboarding(onDone: () -> Unit) {
    val ctx = LocalContext.current
    val act = ctx as Activity
    val repo = ctx.repo
    val bg = rememberBg()
    // Resume where setup stopped. If the recovery code was never confirmed (app closed or rotated on that
    // screen), a new code is issued, because the first one cannot be shown again.
    val acked = repo.meta.getBoolean("recoveryAck", false)
    var step by rememberSaveable { mutableIntStateOf(if (!repo.isSetUp()) 0 else if (!acked) 1 else 2) }
    var words by remember { mutableStateOf<List<String>>(emptyList()) }
    var reissued by remember { mutableStateOf(false) }
    LaunchedEffect(step) { if (step == 1 && words.isEmpty() && repo.isSetUp()) bg.bg({ repo.newRecoveryCode() }) { words = it.orEmpty(); reissued = true } }
    var busy by remember { mutableStateOf(false) }
    val p = LocalP.current

    when (step) {
        0 -> Screen {
            Gap(28)
            Num("VAULT", 64.sp)
            Gap(18)
            Title("Create your master password", "It unlocks your backup on a new phone. Nobody can reset it, so write it on paper and keep it somewhere safe.")
            var a by remember { mutableStateOf(TextFieldValue()) }
            var b by remember { mutableStateOf(TextFieldValue()) }
            Field(a, { a = it }, "Master password, $MIN_PW+ characters", password = true, imeAction = ImeAction.Next)
            Gap(8)
            Field(b, { b = it }, "Type it again", password = true)
            Gap(10)
            val err = when {
                a.text.isNotEmpty() && a.text.length < MIN_PW -> "At least $MIN_PW characters"
                b.text.isNotEmpty() && a.text != b.text -> "The two passwords do not match"
                else -> null
            }
            T(err ?: " ", size = 14.sp, color = p.red)
            Gap(14)
            Button(if (busy) "Creating vault..." else "Create vault", Modifier.fillMaxWidth(), enabled = !busy && err == null && a.text.length >= MIN_PW && a.text == b.text) {
                busy = true
                val pw = a.text.toCharArray()
                bg.bg({ repo.setUp(pw).also { pw.fill(' ') } }) { repo.meta.edit().putBoolean("recoveryAck", false).apply(); words = it; busy = false; step = 1 }
            }
            Gap(10)
            Button("I have a backup", Modifier.fillMaxWidth(), quiet = true) { step = 9 }
        }
        1 -> Screen {
            // Writing 24 words takes a while: keep the screen on so the vault does not lock mid-way.
            val view = LocalView.current
            DisposableEffect(Unit) { view.keepScreenOn = true; onDispose { view.keepScreenOn = false } }
            Title("Your recovery code", "If you forget the master password, these 24 words open your backup. Write them down in order. They are shown only once.")
            if (reissued) {
                T("This is a new code. Any code you saw before no longer works.", size = 14.sp, color = p.red, weight = 600)
                Gap(14)
            }
            words.chunked(3).forEachIndexed { r, row ->
                Row(Modifier.fillMaxWidth().padding(vertical = 3.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    row.forEachIndexed { c, w ->
                        Row(Modifier.weight(1f).clip(RoundedCornerShape(12.dp)).background(p.tile).padding(horizontal = 10.dp, vertical = 9.dp)) {
                            T("${r * 3 + c + 1}", size = 13.sp, color = p.muted, modifier = Modifier.padding(end = 6.dp))
                            T(w, size = 15.sp, weight = 600)
                        }
                    }
                }
            }
            Gap(14)
            T("Anyone with these words can open your backup. Store them like a spare house key.", size = 14.sp, color = p.muted)
            Gap(18)
            var ok by remember { mutableStateOf(false) }
            Row(Modifier.press({ ok = !ok }).padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(24.dp).clip(RoundedCornerShape(7.dp)).background(if (ok) p.fg else p.raised), contentAlignment = Alignment.Center) {
                    if (ok) T("✓", size = 15.sp, color = p.onFg, weight = 700)
                }
                T("I wrote them down", Modifier.padding(start = 12.dp), weight = 500)
            }
            Gap(18)
            Button("Continue", Modifier.fillMaxWidth(), enabled = ok && words.isNotEmpty()) {
                repo.meta.edit().putBoolean("recoveryAck", true).apply(); words = emptyList(); step = 2
            }
        }
        2 -> Screen {
            Title("Unlock with fingerprint", "Everyday unlock uses your fingerprint. The master password is only needed on a new phone, or after you add a new fingerprint.")
            if (act.canUseBiometric()) {
                Button("Use fingerprint", Modifier.fillMaxWidth()) {
                    act.authenticate(Keystore.bioCipherForEncrypt(), "Turn on fingerprint unlock", onOk = { c -> repo.enableBio(c); step = 3 })
                }
            } else {
                T("No fingerprint is set up on this phone. You can turn this on later in Settings.", color = p.muted)
            }
            Gap(10)
            Button("Skip", Modifier.fillMaxWidth(), quiet = true) { step = 3 }
        }
        3 -> Screen {
            Title("Fill passwords everywhere", "Set Perch as the phone's autofill service. When you tap a login field in an app or website, your matching logins appear right below it.")
            Button("Set as autofill service", Modifier.fillMaxWidth()) { openAutofillSettings(act) }
            Gap(16)
            Tile {
                T("For websites in Chrome", weight = 600)
                Gap(6)
                T("Chrome menu, Settings, Autofill services, then choose \"Autofill using another service\". Restart Chrome after.", size = 14.sp, color = p.muted)
            }
            Gap(16)
            Button("Continue", Modifier.fillMaxWidth(), quiet = true) { step = 4 }
        }
        4 -> Screen {
            Title("Back up to Google Drive", "Pick a folder in Drive. Perch keeps an encrypted copy there, updated after every change. Only your master password or recovery code can open it.")
            val pick = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/octet-stream")) { uri ->
                if (uri != null) { saveBackupUri(act, uri); onDone() }
            }
            Button("Choose backup location", Modifier.fillMaxWidth()) { pick.launch("vault-backup.vbk") }
            Gap(10)
            Button("Later", Modifier.fillMaxWidth(), quiet = true, onClick = onDone)
        }
        9 -> Screen {
            Title("Restore from backup")
            RestoreFlow(onDone = onDone)
            Gap(10)
            Button("Back", Modifier.fillMaxWidth(), quiet = true) { step = 0 }
        }
    }
}

fun openAutofillSettings(act: Activity) {
    try {
        act.startActivity(Intent(Settings.ACTION_REQUEST_SET_AUTOFILL_SERVICE).setData(Uri.parse("package:${act.packageName}")))
    } catch (e: Exception) {
        act.startActivity(Intent(Settings.ACTION_SETTINGS))
    }
}

/** Remembers the backup file and keeps permission to rewrite it, then writes the first backup. */
fun saveBackupUri(act: Activity, uri: Uri) {
    val flags = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
    try { act.contentResolver.takePersistableUriPermission(uri, flags) } catch (e: SecurityException) { }
    act.repo.meta.edit().putString("backupUri", uri.toString()).apply()
    Thread { Backup.backupNow(act.applicationContext, uri) }.start()
}

// ---------- unlock ----------

@Composable
fun Unlock() {
    val ctx = LocalContext.current
    val act = ctx as Activity
    val repo = ctx.repo
    val bg = rememberBg()
    val p = LocalP.current
    var pw by remember { mutableStateOf(TextFieldValue()) }
    var err by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    var restoring by remember { mutableStateOf(false) }
    val focus = remember { FocusRequester() }

    fun bio() {
        val c = repo.bioUnlockCipher() ?: return
        act.authenticate(c, "Unlock Perch", onOk = { ok -> bg.bg({ repo.unlockWithBio(ok) }) { if (!it) err = "Fingerprint unlock failed. Use your password." } },
            onCancel = { runCatching { focus.requestFocus() } })
    }
    // Prompt each time the locked screen comes to the front (it may have locked while the screen was off).
    LifecycleResumeEffect(Unit) {
        if (repo.hasBio() && act.canUseBiometric()) bio()
        onPauseOrDispose { }
    }

    if (restoring) {
        Screen {
            Title("Restore with recovery code", "Pick your backup file, then enter the 24 words and a new master password.")
            RestoreFlow(recoveryOnly = true, onDone = { restoring = false })
            Gap(10)
            Button("Back", Modifier.fillMaxWidth(), quiet = true) { restoring = false }
        }
        return
    }
    Screen {
        Gap(48)
        PerchMark(Modifier.align(Alignment.CenterHorizontally))
        Gap(8)
        T("Perch", Modifier.align(Alignment.CenterHorizontally), size = 34.sp, weight = 700)
        Gap(30)
        Field(pw, { pw = it; err = null }, "Master password", password = true, focus = focus, onDone = {})
        Gap(10)
        T(err ?: " ", size = 14.sp, color = p.red)
        Gap(12)
        Button(if (busy) "Unlocking..." else "Unlock", Modifier.fillMaxWidth(), enabled = !busy && pw.text.isNotEmpty()) {
            val wait = repo.failedAttemptsDelayMs()
            if (wait > 0) { err = "Too many attempts. Try again in ${wait / 1000 + 1} s."; return@Button }
            busy = true
            val chars = pw.text.toCharArray()
            bg.bg({ repo.unlockWithPassword(chars).also { chars.fill(' ') } }) { ok ->
                busy = false
                if (ok) {
                    pw = TextFieldValue()
                    // A new fingerprint invalidated the old key: offer to re-enable right away.
                    if (!repo.hasBio() && repo.meta.getBoolean("bioWanted", false) && act.canUseBiometric()) {
                        act.authenticate(Keystore.bioCipherForEncrypt(), "Turn fingerprint unlock back on", onOk = repo::enableBio)
                    }
                } else err = "Wrong password"
            }
        }
        if (repo.hasBio()) {
            Gap(10)
            Button("Use fingerprint", Modifier.fillMaxWidth(), quiet = true) { bio() }
        }
        Gap(28)
        T("Forgot the password? Use recovery code", Modifier.press({ restoring = true }).padding(vertical = 8.dp), size = 14.sp, color = p.muted)
    }
}

// ---------- restore and password ----------

@Composable
fun RestoreFlow(recoveryOnly: Boolean = false, onDone: () -> Unit) {
    val ctx = LocalContext.current
    val act = ctx as Activity
    val repo = ctx.repo
    val bg = rememberBg()
    val p = LocalP.current
    var file by remember { mutableStateOf<Pair<Uri, ByteArray>?>(null) }
    var useCode by remember { mutableStateOf(recoveryOnly) }
    var pw by remember { mutableStateOf(TextFieldValue()) }
    var code by remember { mutableStateOf(TextFieldValue()) }
    var newPw by remember { mutableStateOf(TextFieldValue()) }
    var err by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    val open = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) Backup.read(act, uri)?.let { file = uri to it } ?: run { err = "Could not read that file" }
    }

    Button(if (file == null) "Choose backup file" else "Choose a different file", Modifier.fillMaxWidth(), quiet = file != null) { open.launch(arrayOf("*/*")) }
    file?.let { (_, bytes) ->
        Gap(12)
        val date = runCatching { DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT).format(Date(VaultFormat.changedAt(bytes))) }.getOrNull()
        T(if (date != null) "Backup from $date. Restoring replaces everything on this phone." else "This is not a Vault backup file.", size = 14.sp, color = if (date != null) p.muted else p.red)
        if (date == null) return
        Gap(14)
        if (!recoveryOnly) Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Chip("Master password", filled = !useCode, onClick = { useCode = false })
            Chip("Recovery code", filled = useCode, onClick = { useCode = true })
        }
        Gap(12)
        if (!useCode) {
            Field(pw, { pw = it; err = null }, "Master password", password = true)
        } else {
            BasicTextField(
                code, { code = it; err = null },
                textStyle = TextStyle(fontFamily = Grotesk, fontSize = 16.sp, color = p.fg),
                cursorBrush = SolidColor(p.fg),
                keyboardOptions = KeyboardOptions(autoCorrectEnabled = false, keyboardType = KeyboardType.Password),
                modifier = Modifier.fillMaxWidth(),
                decorationBox = { inner ->
                    Box(Modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp)).background(p.raised).padding(16.dp)) {
                        if (code.text.isEmpty()) T("24 words, separated by spaces", color = p.muted)
                        inner()
                    }
                },
            )
            Gap(8)
            Field(newPw, { newPw = it }, "New master password, $MIN_PW+ characters", password = true)
        }
        Gap(8)
        T(err ?: " ", size = 14.sp, color = p.red)
        Gap(8)
        val ready = if (useCode) code.text.isNotBlank() && newPw.text.length >= MIN_PW else pw.text.isNotEmpty()
        Button(if (busy) "Restoring..." else "Restore", Modifier.fillMaxWidth(), enabled = ready && !busy) {
            busy = true
            val (uri, bytes) = file!!
            val a = pw.text.toCharArray(); val n = newPw.text.toCharArray()
            bg.bg({ if (useCode) repo.restore(bytes, null, code.text, n) else repo.restore(bytes, a, null, null) }) { ok ->
                busy = false; a.fill(' '); n.fill(' ')
                if (ok) {
                    // Keep backing up to the same file.
                    saveBackupUri(act, uri)
                    repo.meta.edit().putBoolean("onboarded", true).apply()
                    onDone()
                } else err = if (useCode) "That recovery code does not open this backup" else "Wrong password for this backup"
            }
        }
    }
}

@Composable
fun ChangePasswordSheet(close: () -> Unit, say: (String) -> Unit) {
    val repo = LocalContext.current.repo
    val bg = rememberBg()
    var cur by remember { mutableStateOf(TextFieldValue()) }
    var a by remember { mutableStateOf(TextFieldValue()) }
    var b by remember { mutableStateOf(TextFieldValue()) }
    var err by remember { mutableStateOf<String?>(null) }
    val ctx = LocalContext.current
    val act = ctx as Activity
    var bioOk by remember { mutableStateOf(false) } // fingerprint confirmed: the current password is not needed
    T("New master password", size = 22.sp, weight = 700)
    Gap(6)
    T("Your recovery code stays the same.", size = 14.sp, color = LocalP.current.muted)
    Gap(16)
    if (bioOk) T("Fingerprint confirmed", size = 14.sp, color = LocalP.current.muted)
    else {
        Field(cur, { cur = it; err = null }, "Current password", password = true, imeAction = ImeAction.Next)
        val cipher = remember { if (act.canUseBiometric()) repo.bioUnlockCipher() else null }
        if (cipher != null) {
            Gap(4)
            T("Forgot it? Use fingerprint", Modifier.press({
                act.authenticate(cipher, "Confirm it's you", onOk = { c -> bg.bg({ repo.checkBio(c) }) { ok -> if (ok) bioOk = true else err = "Fingerprint did not match this vault" } })
            }).padding(vertical = 8.dp), size = 14.sp, color = LocalP.current.muted)
        }
    }
    Gap(8)
    Field(a, { a = it }, "New password, $MIN_PW+ characters", password = true, imeAction = ImeAction.Next)
    Gap(8)
    Field(b, { b = it }, "Type it again", password = true)
    Gap(8)
    T(err ?: " ", size = 14.sp, color = LocalP.current.red)
    Gap(8)
    Button("Change password", Modifier.fillMaxWidth(), enabled = (bioOk || cur.text.isNotEmpty()) && a.text.length >= MIN_PW && a.text == b.text) {
        val old = cur.text.toCharArray(); val pw = a.text.toCharArray()
        bg.bg({ ((bioOk || repo.checkPassword(old)) && repo.changePassword(pw)).also { old.fill(' '); pw.fill(' ') } }) { ok ->
            if (ok) { say("Password changed"); close() } else err = "Current password is wrong"
        }
    }
}
