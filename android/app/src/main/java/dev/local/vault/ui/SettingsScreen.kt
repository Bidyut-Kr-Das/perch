package dev.local.vault.ui

import android.app.Activity
import android.net.Uri
import android.view.autofill.AutofillManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.local.vault.authenticate
import dev.local.vault.backup.Backup
import dev.local.vault.canUseBiometric
import dev.local.vault.crypto.Keystore
import androidx.credentials.CredentialManagerCallback
import androidx.credentials.providerevents.ProviderEventsManager
import androidx.credentials.providerevents.exception.ImportCredentialsException
import androidx.credentials.providerevents.transfer.CredentialTypes
import androidx.credentials.providerevents.transfer.ImportCredentialsRequest
import androidx.credentials.providerevents.transfer.ProviderImportCredentialsResponse
import dev.local.vault.data.CsvImport
import dev.local.vault.data.CxfImport
import dev.local.vault.repo

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SettingsScreen(sheet: (SheetKind) -> Unit, say: (String) -> Unit) {
    val ctx = LocalContext.current
    val act = ctx as Activity
    val repo = ctx.repo
    val p = LocalP.current
    val bg = rememberBg()
    var tick by remember { mutableIntStateOf(0) } // bumps to re-read prefs after an action
    val m = repo.meta
    @Suppress("UNUSED_EXPRESSION") tick // read so the preference values below refresh after each action
    @Suppress("UNUSED_EXPRESSION") Backup.version

    val pickBackup = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/octet-stream")) { uri ->
        if (uri != null) { saveBackupUri(act, uri); say("Backing up to the new location"); tick++ }
    }
    var importNote by remember { mutableStateOf<String?>(null) }
    val pickCsv = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
        if (uri != null) bg.bg({
            runCatching {
                val text = ctx.contentResolver.openInputStream(uri)!!.use { it.readBytes().decodeToString() }
                repo.importLogins(CsvImport.parse(text, System.currentTimeMillis()))
            }
        }) { r ->
            importNote = r.fold({ "Imported $it new logins. Now delete the CSV file: it holds your passwords unencrypted." }, { it.message ?: "Could not read that file" })
        }
    }

    Column(
        Modifier.fillMaxSize().statusBarsPadding().verticalScroll(rememberScrollState()).padding(horizontal = 14.dp).padding(top = 10.dp, bottom = 110.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        T("Settings", Modifier.padding(horizontal = 8.dp, vertical = 6.dp), size = 30.sp, weight = 700)

        Tile(Modifier.fillMaxWidth()) {
            T("Backup", weight = 600)
            Gap(4)
            val uri = m.getString("backupUri", null)
            val last = m.getLong("lastBackup", 0)
            T(
                m.getString("backupError", null) ?: when {
                    uri == null -> "Not set up. Choose a file in Google Drive."
                    last == 0L -> "Location set, no backup yet."
                    else -> "Last backup ${ago(last)}. Updates automatically after changes."
                },
                size = 14.sp, color = if (m.getString("backupError", null) != null) p.red else p.muted,
            )
            Gap(12)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (uri != null) Button("Back up now", Modifier.weight(1f)) {
                    bg.bg({ Backup.backupNow(ctx, Uri.parse(uri)) }) { ok -> say(if (ok) "Backed up" else "Backup failed. Choose the location again."); tick++ }
                }
                Button(if (uri == null) "Choose location" else "Change", Modifier.weight(1f), quiet = uri != null) { pickBackup.launch("vault-backup.vbk") }
            }
        }

        Tile(Modifier.fillMaxWidth(), onClick = { sheet(SheetKind.Restore) }) {
            T("Restore from backup", weight = 600)
            Gap(4)
            T("Replaces everything on this phone with a backup file.", size = 14.sp, color = p.muted)
        }

        Tile(Modifier.fillMaxWidth(), onClick = {
            ProviderEventsManager.create(ctx).importCredentialsAsync(
                act, ImportCredentialsRequest(setOf(CredentialTypes.CREDENTIAL_TYPE_BASIC_AUTH, CredentialTypes.CREDENTIAL_TYPE_NOTE), emptySet()),
                null, act.mainExecutor,
                object : CredentialManagerCallback<ProviderImportCredentialsResponse, ImportCredentialsException> {
                    override fun onResult(result: ProviderImportCredentialsResponse) {
                        bg.bg({ runCatching { repo.importLogins(CxfImport.parse(result.response.responseJson, System.currentTimeMillis())) } }) { r ->
                            importNote = r.fold({ "Imported $it new logins." }, { "Could not read what the other app sent: ${it.message}" })
                        }
                    }
                    override fun onError(e: ImportCredentialsException) {
                        importNote = e.errorMessage?.toString() ?: "Import cancelled"
                    }
                },
            )
        }) {
            T("Import from another password manager", weight = 600)
            Gap(4)
            T(importNote ?: "Like Google Password Manager. Android asks which one, then sends the passwords straight to Vault.", size = 14.sp, color = if (importNote != null) p.fg else p.muted)
            Gap(10)
            Chip("Or import a CSV file", filled = false, onClick = { pickCsv.launch(arrayOf("text/*", "application/csv", "*/*")) })
        }

        Tile(Modifier.fillMaxWidth()) {
            T("Unlock", weight = 600)
            Gap(10)
            // A button that does not fit goes to the next line whole, instead of growing taller than its neighbour.
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (repo.hasBio()) {
                    Chip("Fingerprint on", onClick = { repo.disableBio(); say("Fingerprint unlock off"); tick++ })
                } else if (act.canUseBiometric()) {
                    Chip("Turn on fingerprint", filled = false, onClick = {
                        act.authenticate(Keystore.bioCipherForEncrypt(), "Turn on fingerprint unlock", onOk = { c -> repo.enableBio(c); say("Fingerprint unlock on"); tick++ })
                    })
                }
                Chip("Change password", filled = false, onClick = { sheet(SheetKind.Password) })
            }
            Gap(14)
            T("Lock after leaving the app", size = 14.sp, color = p.muted)
            Gap(8)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                val cur = m.getInt("autoLockSec", 60)
                listOf(30 to "30 s", 60 to "1 min", 300 to "5 min").forEach { (s, label) ->
                    Chip(label, filled = cur == s, onClick = { m.edit().putInt("autoLockSec", s).apply(); tick++ })
                }
            }
        }

        Tile(Modifier.fillMaxWidth()) {
            T("Look", weight = 600)
            Gap(10)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf("dark" to "Dark", "light" to "Light", "system" to "System").forEach { (k, label) ->
                    Chip(label, filled = UiPrefs.theme == k, onClick = { m.edit().putString("theme", k).apply(); UiPrefs.theme = k })
                }
            }
        }

        val autofillOn = remember(tick) { ctx.getSystemService(AutofillManager::class.java)?.hasEnabledAutofillServices() == true }
        Tile(Modifier.fillMaxWidth(), onClick = { openAutofillSettings(act) }) {
            T("Autofill", weight = 600)
            Gap(4)
            T(
                if (autofillOn) "Vault fills logins in apps and Chrome. In Chrome, keep \"Autofill using another service\" on."
                else "Off. Tap to set Vault as the autofill service.",
                size = 14.sp, color = if (autofillOn) p.muted else p.red,
            )
        }

        Tile(Modifier.fillMaxWidth()) {
            T("About", weight = 600)
            Gap(6)
            T(
                "Perch ${ctx.packageManager.getPackageInfo(ctx.packageName, 0).versionName}. Passwords, loans and spending never leave this phone, except in the encrypted backup you place in Drive. " +
                    "Only the Library uses the internet: it sends the text on a scanned cover, and keeps your list of books on the server. When you choose a cover, it searches Amazon for the title. Google's text reader works on the phone and reports only its own usage statistics. " +
                    "Passwords are encrypted with AES-256-GCM under a key that only your fingerprint, master password (Argon2id) or recovery code can open. " +
                    "Loans are encrypted with a hardware key that works without unlocking, so reminders keep working. " +
                    "Not protected: a rooted or infected phone while the vault is open.",
                size = 14.sp, color = p.muted,
            )
        }
    }
}
