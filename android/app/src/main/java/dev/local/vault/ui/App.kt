package dev.local.vault.ui

import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.BackHandler
import androidx.activity.enableEdgeToEdge
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.Crossfade
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.expandHorizontally
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkHorizontally
import androidx.compose.foundation.background
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.local.vault.backup.Backup
import dev.local.vault.data.BalanceCard
import dev.local.vault.data.Loan
import dev.local.vault.data.Login
import dev.local.vault.data.PassCard
import dev.local.vault.data.VaultData
import dev.local.vault.data.VaultState
import dev.local.vault.repo
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** App-wide settings the UI reacts to. */
object UiPrefs {
    var theme by mutableStateOf("dark")
    var wood by mutableStateOf(Wood.WALNUT)
}

sealed interface SheetKind {
    data class LoanLine(val edit: Loan?) : SheetKind
    data class LoginEdit(val edit: Login?) : SheetKind
    data class Entry(val id: String) : SheetKind
    data class Group(val key: String) : SheetKind
    data object Restore : SheetKind
    data object Password : SheetKind
    data object Import : SheetKind
    data object Privacy : SheetKind
    data object Add : SheetKind
    data object Spent : SheetKind
    data object Paid : SheetKind
    data class Confirm(val scanId: String) : SheetKind
    data class BalanceAction(val id: String) : SheetKind
    data class Renew(val id: String) : SheetKind
    data class Month(val ym: java.time.YearMonth) : SheetKind
    /** [kind] is balance, pass or pay; [edit] is the card id when editing. */
    data class CardForm(val kind: String, val edit: String?) : SheetKind
}

@Composable
fun App() {
    val ctx = LocalContext.current
    val repo = ctx.repo
    LaunchedEffect(Unit) {
        UiPrefs.theme = repo.meta.getString("theme", "dark")!!
        UiPrefs.wood = Wood.entries.firstOrNull { it.name == repo.meta.getString("wood", null) } ?: Wood.WALNUT
    }
    val dark = when (UiPrefs.theme) { "dark" -> true; "light" -> false; else -> isSystemInDarkTheme() }
    LaunchedEffect(dark) {
        val t = android.graphics.Color.TRANSPARENT
        val style = if (dark) SystemBarStyle.dark(t) else SystemBarStyle.light(t, t)
        (ctx as ComponentActivity).enableEdgeToEdge(style, style)
    }
    VaultTheme(dark) {
        NoKeyboardLearning {
            Box(Modifier.fillMaxSize().background(LocalP.current.bg)) {
                var onboarded by remember { mutableStateOf(repo.meta.getBoolean("onboarded", false)) }
                GalleryHost {
                    when (val s = repo.state) {
                        VaultState.Locked -> Unlock()
                        else -> if (!onboarded) {
                            Onboarding(onDone = { repo.meta.edit().putBoolean("onboarded", true).apply(); onboarded = true })
                        } else if (s is VaultState.Unlocked) {
                            Main(s.data)
                        }
                    }
                }
            }
        }
    }
}

/** Runs [work] off the main thread (Argon2 and file IO), then [then] back on it. */
fun <T> CoroutineScopeHolder.bg(work: () -> T, then: (T) -> Unit) {
    scope.launch { then(withContext(Dispatchers.Default) { work() }) }
}

class CoroutineScopeHolder(val scope: kotlinx.coroutines.CoroutineScope)

@Composable
fun rememberBg() = rememberCoroutineScope().let { remember(it) { CoroutineScopeHolder(it) } }

@Composable
private fun Main(data: VaultData) {
    val repo = LocalContext.current.repo
    var tab by remember { mutableIntStateOf(0) }
    var sheet by remember { mutableStateOf<SheetKind?>(null) }
    var scanning by remember { mutableStateOf(false) }
    var full by remember { mutableStateOf(false) } // the Library shows a book or a series, which need the dock's place
    var toast by remember { mutableStateOf<String?>(null) }
    var toastAction by remember { mutableStateOf<Pair<String, () -> Unit>?>(null) }
    val scope = rememberCoroutineScope()
    val sayWith: (String, Pair<String, () -> Unit>?) -> Unit = { msg, action ->
        toast = msg; toastAction = action
        scope.launch { delay(if (action != null) 5000 else 2600); if (toast == msg) { toast = null; toastAction = null } }
    }
    val say: (String) -> Unit = { sayWith(it, null) }

    BackHandler(sheet != null || tab != 0) { if (sheet != null) sheet = null else tab = 0 }

    Box(Modifier.fillMaxSize()) {
        Crossfade(tab, animationSpec = calm(), label = "tab") { t ->
            when (t) {
                0 -> Home(data, open = { tab = it }, sheet = { sheet = it }, say = sayWith)
                1 -> VaultScreen(data, sheet = { sheet = it })
                2 -> TrackScreen(sheet = { sheet = it }, say = sayWith)
                3 -> LibraryScreen(scan = { scanning = true }, sheet = { sheet = it }, full = { full = it }, say = sayWith)
                else -> SettingsScreen(sheet = { sheet = it }, say = say)
            }
        }
        if (!full) NavPill(tab, Modifier.align(Alignment.BottomCenter), onTab = { tab = it }, onAdd = {
            when (tab) { 1 -> sheet = SheetKind.LoginEdit(null); 3 -> scanning = true; else -> sheet = SheetKind.Add }
        })
        Toast(toast, toastAction?.let { (label, f) -> label to { f(); toast = null; toastAction = null } })
        when (val s = sheet) {
            is SheetKind.LoanLine -> Sheet({ sheet = null }) { LoanLineSheet(s.edit, close = { sheet = null }, say = say) }
            is SheetKind.LoginEdit -> Sheet({ sheet = null }) { LoginEditSheet(s.edit, close = { sheet = null }, say = say) }
            is SheetKind.Entry -> data.logins.firstOrNull { it.id == s.id }?.let { l ->
                Sheet({ sheet = null }) { EntrySheet(l, edit = { sheet = SheetKind.LoginEdit(l) }, close = { sheet = null }, say = say) }
            }
            is SheetKind.Group -> data.logins.filter { groupKey(it) == s.key }.sortedByDescending { it.lastUsed }.takeIf { it.isNotEmpty() }?.let { g ->
                Sheet({ sheet = null }) { GroupSheet(g, open = { sheet = SheetKind.Entry(it) }) }
            }
            SheetKind.Restore -> Sheet({ sheet = null }) { RestoreFlow(onDone = { sheet = null; say("Restored") }) }
            SheetKind.Password -> Sheet({ sheet = null }) { ChangePasswordSheet(close = { sheet = null }, say = say) }
            SheetKind.Import -> Sheet({ sheet = null }) { ImportSheet() }
            SheetKind.Privacy -> Sheet({ sheet = null }) { PrivacySheet() }
            SheetKind.Add -> Sheet({ sheet = null }) { AddSheet(sheet = { sheet = it }) }
            SheetKind.Spent -> Sheet({ sheet = null }) { SpentSheet(close = { sheet = null }, say = sayWith) }
            is SheetKind.Confirm -> Sheet({ sheet = null }) {
                key(s.scanId) { ConfirmSheet(s.scanId, next = { sheet = SheetKind.Confirm(it) }, close = { sheet = null }, say = sayWith) }
            }
            SheetKind.Paid -> Sheet({ sheet = null }) { PaidSheet(say = sayWith) }
            is SheetKind.BalanceAction -> (repo.track.cards.firstOrNull { it.id == s.id } as? BalanceCard)?.let { c ->
                Sheet({ sheet = null }) { BalanceActionSheet(c, close = { sheet = null }, say = sayWith) }
            }
            is SheetKind.Renew -> (repo.track.cards.firstOrNull { it.id == s.id } as? PassCard)?.let { c ->
                Sheet({ sheet = null }) { RenewSheet(c, close = { sheet = null }, say = sayWith) }
            }
            is SheetKind.Month -> Sheet({ sheet = null }) { MonthSheet(s.ym, say = sayWith) }
            is SheetKind.CardForm -> Sheet({ sheet = null }) {
                CardFormSheet(s.kind, s.edit?.let { id -> repo.track.cards.firstOrNull { it.id == id } }, close = { sheet = null }, say = say)
            }
            null -> {}
        }
        if (scanning) ScanScreen(close = { scanning = false })
    }
}

@Composable
fun NavPill(tab: Int, modifier: Modifier, onTab: (Int) -> Unit, onAdd: () -> Unit) {
    val p = LocalP.current
    val items = listOf(Glyph.HOME to "Home", Glyph.LOCK to "Vault", Glyph.PULSE to "Track", Glyph.BOOK to "Library", Glyph.GEAR to "Settings")
    val m = LocalContext.current.repo.meta
    @Suppress("UNUSED_EXPRESSION") Backup.version // a backup attempt changes what the preferences below say
    val alarm = m.getString("backupUri", null) == null || m.getString("backupError", null) != null
    // Icons only; the open tab grows a pill with its name, and the name slides over when the tab changes.
    Row(modifier.navigationBarsPadding().padding(bottom = 18.dp), verticalAlignment = Alignment.CenterVertically) {
        Row(Modifier.clip(RoundedCornerShape(99.dp)).background(p.raised).padding(5.dp), horizontalArrangement = Arrangement.spacedBy(2.dp)) {
            items.forEachIndexed { i, (glyph, label) ->
                val on = i == tab
                val bg by androidx.compose.animation.animateColorAsState(if (on) p.fg else p.raised, calm(), label = "tabBg")
                val ink by androidx.compose.animation.animateColorAsState(if (on) p.onFg else p.muted, calm(), label = "tabInk")
                Row(Modifier.height(44.dp).clip(RoundedCornerShape(99.dp)).background(bg).press({ onTab(i) })
                    .semantics(mergeDescendants = true) { contentDescription = if (i == 4 && alarm) "$label, the backup needs you" else label; role = androidx.compose.ui.semantics.Role.Tab; selected = on }
                    .animateContentSize(flick()).padding(horizontal = 11.dp),
                    verticalAlignment = Alignment.CenterVertically) {
                    GlyphIcon(glyph, ink, if (i == 4 && alarm && !on) Modifier.drawWithContent { drawContent(); drawCircle(p.raised, 7.dp.toPx(), Offset(size.width - 1.dp.toPx(), 2.dp.toPx())); drawCircle(p.red, 4.5.dp.toPx(), Offset(size.width - 1.dp.toPx(), 2.dp.toPx())) } else Modifier)
                    if (on) {
                        Spacer(Modifier.width(8.dp))
                        T(label, size = 15.sp, weight = 600, color = ink, lines = 1)
                    }
                }
            }
        }
        // Nothing to add on Settings.
        AnimatedVisibility(tab != 4, enter = expandHorizontally(calm()) + fadeIn(), exit = shrinkHorizontally(calm()) + fadeOut()) { Box(Modifier.padding(start = 8.dp).size(52.dp).press(onAdd).clip(CircleShape).background(if (tab == 3) Amber else p.raised).semantics { contentDescription = if (tab == 3) "Scan a book" else "Add"; role = androidx.compose.ui.semantics.Role.Button }, contentAlignment = Alignment.Center) {
            if (tab == 3) GlyphIcon(Glyph.SCAN, androidx.compose.ui.graphics.Color.Black, size = 24.dp) else T("+", size = 26.sp, weight = 500)
        } }
    }
}


@Composable
fun Gap(h: Int) = Spacer(Modifier.height(h.dp))
