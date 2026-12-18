package dev.local.vault.ui

import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.TextRange
import dev.local.vault.autofill.Domains
import dev.local.vault.autofill.Fill
import dev.local.vault.data.AppLink
import dev.local.vault.crypto.PasswordGen
import dev.local.vault.data.Login
import dev.local.vault.data.VaultData
import dev.local.vault.repo
import java.util.UUID

fun logoKeys(l: Login) = l.apps.map { it.pkg } + l.urls + l.title

@Composable
fun VaultScreen(data: VaultData, sheet: (SheetKind) -> Unit) {
    val p = LocalP.current
    var q by remember { mutableStateOf(TextFieldValue()) }
    val query = q.text.trim().lowercase()
    val list = remember(data.logins, query) {
        data.logins
            .filter { query.isEmpty() || it.title.lowercase().contains(query) || it.username.lowercase().contains(query) || it.urls.any { u -> u.lowercase().contains(query) } }
            .sortedWith(compareByDescending<Login> { it.lastUsed }.thenBy { it.title.lowercase() })
            // Same name, one tile; a search shows each matching login on its own.
            .let { if (query.isEmpty()) it.groupBy(::groupKey).values.toList() else it.map(::listOf) }
            .map { it to logoKeys(it.first()) }
    }

    LazyVerticalGrid(
        GridCells.Fixed(4),
        Modifier.fillMaxSize().statusBarsPadding(),
        contentPadding = PaddingValues(start = 14.dp, end = 14.dp, top = 10.dp, bottom = 110.dp),
        verticalArrangement = Arrangement.spacedBy(18.dp),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        item(span = { GridItemSpan(4) }, contentType = "header") {
            Column {
                Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 6.dp), verticalAlignment = Alignment.Bottom) {
                    T("Vault", size = 30.sp, weight = 700)
                    Spacer(Modifier.weight(1f))
                    Num("${data.logins.size}", 30.sp, color = p.muted)
                }
                Gap(8)
                Field(q, { q = it }, "Search ${data.logins.size} login" + if (data.logins.size == 1) "" else "s", imeAction = ImeAction.Search)
            }
        }
        if (list.isEmpty()) item(span = { GridItemSpan(4) }) {
            T(
                if (data.logins.isEmpty()) "Nothing saved yet. Sign in to an app and Vault offers to save it, or tap + to add one. You can also import from Google Password Manager in Settings."
                else "No login matches \"${q.text}\".",
                Modifier.padding(8.dp), size = 15.sp, color = p.muted,
            )
        }
        items(list, key = { it.first.first().id }, contentType = { "login" }) { (group, keys) ->
            val l = group.first()
            Column(Modifier.press({ sheet(if (group.size == 1) SheetKind.Entry(l.id) else SheetKind.Group(groupKey(l))) }), horizontalAlignment = Alignment.CenterHorizontally) {
                Box {
                    Logo(keys, l.title, 58.dp)
                    if (group.size > 1) T(
                        "${group.size}", Modifier.align(Alignment.TopEnd).offset(6.dp, (-6).dp).clip(RoundedCornerShape(50)).background(p.fg).padding(horizontal = 6.dp),
                        size = 12.sp, color = p.onFg, weight = 700,
                    )
                }
                Gap(8)
                T(l.title, size = 12.sp, color = p.muted, lines = 1)
            }
        }
    }
}

/** Logins with the same name share one tile in the vault: "Amazon" and "amazon" are one group. */
fun groupKey(l: Login) = l.title.trim().lowercase()

/** The accounts behind one grouped tile; tapping one opens it. */
@Composable
fun GroupSheet(group: List<Login>, open: (String) -> Unit) {
    val p = LocalP.current
    val first = group.first()
    Row(verticalAlignment = Alignment.CenterVertically) {
        Logo(logoKeys(first), first.title, 52.dp)
        Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f)) {
            T(first.title, size = 22.sp, weight = 700, lines = 1)
            T("${group.size} accounts", size = 14.sp, color = p.muted)
        }
    }
    Gap(18)
    group.forEach { l ->
        Tile(Modifier.fillMaxWidth(), color = p.raised, onClick = { open(l.id) }) {
            T(l.username.ifEmpty { "No username" }, size = 17.sp, weight = 500, lines = 1)
            if (l.urls.isNotEmpty()) T(l.urls.joinToString { Domains.registrable(it) ?: it }, size = 13.sp, color = p.muted, lines = 1)
        }
        Gap(8)
    }
}

@Composable
fun EntrySheet(l: Login, edit: () -> Unit, close: () -> Unit, say: (String) -> Unit) {
    val ctx = LocalContext.current
    val repo = ctx.repo
    val p = LocalP.current
    var reveal by remember { mutableStateOf(false) }
    var confirmDelete by remember { mutableStateOf(false) }

    Row(verticalAlignment = Alignment.CenterVertically) {
        Logo(logoKeys(l), l.title, 52.dp)
        Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f)) {
            T(l.title, size = 22.sp, weight = 700, lines = 1)
            if (l.urls.isNotEmpty()) T(l.urls.joinToString { Domains.registrable(it) ?: it }, size = 14.sp, color = p.muted, lines = 1)
        }
    }
    Gap(18)
    Tile(Modifier.fillMaxWidth(), color = p.raised, onClick = {
        copySecret(ctx, "Username", l.username); say("Username copied")
    }) {
        T("Username", size = 13.sp, color = p.muted)
        Gap(2)
        T(l.username.ifEmpty { "None" }, size = 17.sp, weight = 500)
    }
    Gap(8)
    Tile(
        Modifier.fillMaxWidth().pointerInput(l.id) {
            detectTapGestures(
                onPress = { reveal = true; tryAwaitRelease(); reveal = false },
                // A long hold only reveals; without this, lifting the finger would also count as a tap and copy.
                onLongPress = {},
                onTap = { copySecret(ctx, "Password", l.password); repo.touchLogin(l.id); say("Copied. Clears in 30 s") },
            )
        },
        color = p.raised,
    ) {
        T("Password, hold to show, tap to copy", size = 13.sp, color = p.muted)
        Gap(2)
        T(if (reveal) l.password else "•".repeat(12), size = 17.sp, weight = 500)
    }
    if (l.note.isNotBlank()) {
        Gap(8)
        Tile(Modifier.fillMaxWidth(), color = p.raised) {
            T("Note", size = 13.sp, color = p.muted)
            Gap(2)
            T(l.note, size = 15.sp)
        }
    }
    if (l.apps.isNotEmpty()) {
        Gap(10)
        T("Fills in: ${l.apps.joinToString { it.pkg }}", size = 13.sp, color = p.muted)
    }
    Gap(18)
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Button("Edit", Modifier.weight(1f), quiet = true, onClick = edit)
        Button(if (confirmDelete) "Tap again to delete" else "Delete", Modifier.weight(1f), danger = confirmDelete, quiet = !confirmDelete) {
            if (confirmDelete) { repo.deleteLogin(l.id); say("Deleted ${l.title}"); close() } else confirmDelete = true
        }
    }
}

/** Website (or name), username, password. Generate fills a strong password. */
@Composable
fun LoginEditSheet(edit: Login?, close: () -> Unit, say: (String) -> Unit) {
    val ctx = LocalContext.current
    val repo = ctx.repo
    val p = LocalP.current
    val installed = remember { launcherApps(ctx) }
    var picked by remember { mutableStateOf<String?>(null) }
    var site by remember { mutableStateOf(TextFieldValue(edit?.urls?.firstOrNull() ?: edit?.title ?: "")) }
    var user by remember { mutableStateOf(TextFieldValue(edit?.username ?: "")) }
    var pass by remember { mutableStateOf(TextFieldValue(edit?.password ?: "")) }
    var show by remember { mutableStateOf(false) }
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { runCatching { focus.requestFocus() } }

    T(if (edit == null) "New login" else "Edit login", size = 22.sp, weight = 700)
    Gap(16)
    Row(verticalAlignment = Alignment.CenterVertically) {
        Logo(listOfNotNull(picked, edit?.apps?.firstOrNull()?.pkg, site.text.trim()), site.text.trim().ifEmpty { "?" }, 44.dp)
        Spacer(Modifier.width(10.dp))
        Field(site, { if (it.text != site.text) picked = null; site = it }, "App or website, like Genshin or netflix.com", Modifier.weight(1f), imeAction = ImeAction.Next, focus = focus)
    }
    val q = site.text.trim().lowercase()
    val hits = if (q.length < 2 || picked != null) emptyList() else installed.filter { it.first.lowercase().contains(q) }.take(6)
    if (hits.isNotEmpty()) {
        Gap(8)
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            hits.forEach { (label, pkg) ->
                Row(
                    Modifier.press({ site = TextFieldValue(label, TextRange(label.length)); picked = pkg })
                        .clip(RoundedCornerShape(99.dp)).background(p.raised).padding(start = 5.dp, end = 12.dp, top = 5.dp, bottom = 5.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Logo(pkg, label, 22.dp)
                    Spacer(Modifier.width(8.dp))
                    T(label, size = 14.sp, weight = 600)
                }
            }
        }
    }
    Gap(8)
    Field(user, { user = it }, "Username or email", imeAction = ImeAction.Next)
    Gap(8)
    Field(pass, { pass = it }, "Password", password = !show)
    Gap(10)
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Chip("Generate strong password", onClick = { pass = TextFieldValue(PasswordGen.generate()); show = true })
        Chip(if (show) "Hide" else "Show", filled = false, onClick = { show = !show })
    }
    Gap(18)
    val s = site.text.trim()
    Button("Save", Modifier.fillMaxWidth(), enabled = s.isNotEmpty() && pass.text.isNotEmpty()) {
        val looksLikeSite = s.contains('.') && !s.contains(' ')
        val host = if (looksLikeSite) Domains.registrable(s) else null
        val now = System.currentTimeMillis()
        // Typing an installed app's exact name links it too, so the logo and autofill work without picking the chip.
        val pkg = picked ?: if (looksLikeSite) null else installed.firstOrNull { it.first.equals(s, ignoreCase = true) }?.second
        val oldApps = edit?.apps ?: emptyList()
        val login = Login(
            id = edit?.id ?: UUID.randomUUID().toString(),
            title = if (edit != null && edit.title.isNotBlank() && edit.urls.firstOrNull() == s) edit.title else host?.substringBefore('.')?.replaceFirstChar(Char::uppercase) ?: s,
            username = user.text.trim(),
            password = pass.text,
            urls = if (looksLikeSite) listOf(if (s.contains("://")) s else "https://$s") else emptyList(),
            apps = if (pkg == null) oldApps else oldApps.filterNot { it.pkg == pkg } + AppLink(pkg, Fill.certsOf(ctx, pkg)),
            note = edit?.note ?: "",
            created = edit?.created ?: now, updated = now, lastUsed = edit?.lastUsed ?: 0,
        )
        repo.upsertLogin(login)
        say("Saved ${login.title}")
        close()
    }
}
