package dev.local.vault.autofill

import android.content.Intent
import android.os.Bundle
import android.view.autofill.AutofillManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.local.vault.VaultApp
import dev.local.vault.authenticate
import dev.local.vault.canUseBiometric
import dev.local.vault.data.Login
import dev.local.vault.repo
import dev.local.vault.secureWindow
import dev.local.vault.ui.Button
import dev.local.vault.ui.Field
import dev.local.vault.ui.Gap
import dev.local.vault.ui.LocalP
import dev.local.vault.ui.Logo
import dev.local.vault.ui.NoKeyboardLearning
import dev.local.vault.ui.T
import dev.local.vault.ui.UiPrefs
import dev.local.vault.ui.VaultTheme
import dev.local.vault.ui.bg
import dev.local.vault.ui.logoKeys
import dev.local.vault.ui.press
import dev.local.vault.ui.rememberBg

/** Floats over the app being filled: unlocks the vault, lets the user pick a login, or finishes a save. */
class AutofillAuthActivity : ComponentActivity() {
    private val mode by lazy { intent.getStringExtra(Fill.EXTRA_MODE) ?: Fill.MODE_UNLOCK }
    private val request by lazy { Fill.pendingRequest(intent.getIntExtra(Fill.EXTRA_REQ, -1)) }
    private var unlocked by mutableStateOf(false)

    override fun onCreate(savedInstanceState: Bundle?) {
        secureWindow()
        super.onCreate(savedInstanceState)
        unlocked = repo.unlocked != null
        if (!unlocked) repo.bioUnlockCipher()?.takeIf { canUseBiometric() }?.let { c ->
            authenticate(c, "Unlock Vault", onOk = { ok ->
                Thread { val done = repo.unlockWithBio(ok); runOnUiThread { if (done) onUnlocked() } }.start()
            })
        }
        if (unlocked) onUnlocked()
        setContent {
            val dark = when (UiPrefs.theme) { "dark" -> true; "light" -> false; else -> isSystemInDarkTheme() }
            VaultTheme(dark) { NoKeyboardLearning { Card() } }
        }
    }

    private fun onUnlocked() {
        unlocked = true
        (application as VaultApp).scheduleLock()
        when (mode) {
            Fill.MODE_UNLOCK -> {
                val p = request ?: return cancel()
                val logins = repo.unlocked?.data?.logins ?: return cancel()
                val req = intent.getIntExtra(Fill.EXTRA_REQ, -1)
                finishWith(Intent().putExtra(AutofillManager.EXTRA_AUTHENTICATION_RESULT, Fill.unlockedResponse(this, p, logins, req)))
            }
            Fill.MODE_SAVE -> {
                val p = Fill.pendingSave ?: return cancel()
                Fill.pendingSave = null
                Fill.fromSave(this, p, repo.unlocked?.data?.logins.orEmpty())?.let(repo::upsertLogin)
                finishWith(Intent())
            }
            // MODE_PICK shows the list in Card().
        }
    }

    private fun pick(l: Login) {
        val p = request ?: return cancel()
        val linked = Fill.link(this, l, p).copy(lastUsed = System.currentTimeMillis())
        repo.upsertLogin(linked)
        finishWith(Intent().putExtra(AutofillManager.EXTRA_AUTHENTICATION_RESULT, Fill.dataset(this, linked, p)))
    }

    private fun finishWith(data: Intent) { setResult(RESULT_OK, data); finish() }
    private fun cancel() {
        Fill.pendingSave = null // never keep a typed password around after the user backs out
        setResult(RESULT_CANCELED); finish()
    }

    @Composable
    private fun Card() {
        val p = LocalP.current
        Box(Modifier.fillMaxSize().press({ cancel() }), contentAlignment = Alignment.BottomCenter) {
            Column(
                Modifier.fillMaxWidth().press({}).clip(RoundedCornerShape(topStart = 30.dp, topEnd = 30.dp)).background(p.tile)
                    .navigationBarsPadding().imePadding().padding(20.dp),
            ) {
                if (!unlocked) PasswordUnlock() else if (mode == Fill.MODE_PICK) Picker()
            }
        }
    }

    @Composable
    private fun PasswordUnlock() {
        val p = LocalP.current
        val bg = rememberBg()
        var pw by remember { mutableStateOf(TextFieldValue()) }
        var err by remember { mutableStateOf(false) }
        var lockout by remember { mutableStateOf(0L) }
        T("Unlock Vault", size = 22.sp, weight = 700)
        Gap(14)
        Field(pw, { pw = it; err = false }, "Master password", password = true)
        Gap(6)
        T(if (lockout > 0) "Too many attempts. Try again in $lockout s." else if (err) "Wrong password" else " ", size = 14.sp, color = p.red)
        Gap(8)
        Button("Unlock", Modifier.fillMaxWidth(), enabled = pw.text.isNotEmpty()) {
            val chars = pw.text.toCharArray()
            val wait = repo.failedAttemptsDelayMs()
            if (wait > 0) { err = true; lockout = wait / 1000 + 1; return@Button }
            bg.bg({ repo.unlockWithPassword(chars).also { chars.fill(' ') } }) { ok -> if (ok) onUnlocked() else { err = true; lockout = 0 } }
        }
    }

    @Composable
    private fun Picker() {
        val p = LocalP.current
        val req = request
        var q by remember { mutableStateOf(TextFieldValue()) }
        var chosen by remember { mutableStateOf<Login?>(null) }
        val target = req?.webDomain ?: req?.let { Fill.appLabel(this, it.pkg) } ?: "this app"
        val c = chosen
        if (c != null) {
            T("Use ${c.title} here?", size = 22.sp, weight = 700)
            Gap(8)
            T("Vault will remember $target for this login and suggest it directly next time. Only do this if you trust $target.", size = 14.sp, color = p.muted)
            Gap(16)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button("Back", Modifier.weight(1f), quiet = true) { chosen = null }
                Button("Fill", Modifier.weight(1f)) { pick(c) }
            }
            return
        }
        T("Pick a login for $target", size = 20.sp, weight = 700)
        Gap(12)
        Field(q, { q = it }, "Search")
        Gap(10)
        val all = repo.unlocked?.data?.logins.orEmpty()
        val s = q.text.trim().lowercase()
        val list = all.filter { s.isEmpty() || it.title.lowercase().contains(s) || it.username.lowercase().contains(s) || it.urls.any { u -> u.contains(s) } }
            .sortedByDescending { it.lastUsed }
        LazyColumn(Modifier.heightIn(max = 380.dp)) {
            items(list, key = { it.id }) { l ->
                Row(Modifier.fillMaxWidth().press({ chosen = l }).padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Logo(logoKeys(l), l.title, 40.dp)
                    Spacer(Modifier.width(12.dp))
                    Column {
                        T(l.title, weight = 600, lines = 1)
                        T(l.username, size = 14.sp, color = p.muted, lines = 1)
                    }
                }
            }
        }
    }
}
