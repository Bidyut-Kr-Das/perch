package dev.local.vault.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.local.vault.data.BalanceCard
import dev.local.vault.data.Card
import dev.local.vault.data.Loan
import dev.local.vault.data.LoanCard
import dev.local.vault.data.PassCard
import dev.local.vault.data.PayCard
import dev.local.vault.data.TrackData
import dev.local.vault.track.TrackMath
import dev.local.vault.track.TrackOps
import dev.local.vault.data.VaultData
import dev.local.vault.loans.LoanMath
import dev.local.vault.repo
import java.time.LocalDate
import java.time.YearMonth
import java.time.format.TextStyle
import java.time.temporal.ChronoUnit
import java.util.Locale
import kotlinx.coroutines.launch

fun kindWord(l: Loan) = l.kind.name.lowercase()
fun lenderKeys(name: String) = listOfNotNull(dev.local.vault.loans.Lenders.byName(name)?.domain?.takeIf { it.isNotEmpty() }, name)
fun monthShort(m: YearMonth) = m.month.getDisplayName(TextStyle.SHORT, Locale.ENGLISH)
fun dayLabel(d: LocalDate) = "${d.dayOfWeek.getDisplayName(TextStyle.SHORT, Locale.ENGLISH)} ${d.dayOfMonth} ${d.month.getDisplayName(TextStyle.SHORT, Locale.ENGLISH)}"

/** "in 3 days", "today", "2 days late". */
fun relDays(due: LocalDate, today: LocalDate): String = ChronoUnit.DAYS.between(today, due).toInt().let {
    when {
        it == 0 -> "today"
        it == 1 -> "tomorrow"
        it > 1 -> "$it days"
        it == -1 -> "1 day late"
        else -> "${-it} days late"
    }
}

@Composable
fun Home(data: VaultData, open: (Int) -> Unit, sheet: (SheetKind) -> Unit, say: (String, Pair<String, () -> Unit>?) -> Unit) {
    val ctx = LocalContext.current
    val repo = ctx.repo
    val p = LocalP.current
    val today = LocalDate.now()
    val t = repo.track
    val loans = TrackMath.loans(t)
    val thisMonth = YearMonth.from(today)
    val monthSpend = TrackMath.monthSpend(t.entries, thisMonth)
    // The most urgent dated thing across loans, repeating passes and unpaid pays.
    val hero = buildList {
        t.cards.filterIsInstance<LoanCard>().forEach { c ->
            val l = TrackMath.loanOf(c, t.entries)
            LoanMath.nextDueMonth(l)?.let { add(LoanMath.dueDate(l, it) to (c as Card)) }
        }
        t.cards.filterIsInstance<PassCard>().filter { it.repeats }.forEach { add(it.validTill to it) }
        t.cards.filterIsInstance<PayCard>().filter { !it.done }.forEach { add(it.due to it) }
    }.minByOrNull { it.first }?.second
    // Payments are undone from the Paid list on Track, so the toast opens it instead of undoing.
    fun paid(text: String, change: (TrackData) -> TrackData) {
        repo.editTrack(change)
        say(text, "View" to { open(2); sheet(SheetKind.Paid) })
    }

    Column(
        Modifier.fillMaxSize().statusBarsPadding().verticalScroll(rememberScrollState()).padding(horizontal = 14.dp).padding(top = 10.dp, bottom = 110.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 6.dp), verticalAlignment = Alignment.Bottom) {
            T(today.month.getDisplayName(TextStyle.FULL, Locale.ENGLISH), size = 30.sp, weight = 700)
            Spacer(Modifier.weight(1f))
            T("Settings", Modifier.press({ open(3) }).padding(vertical = 6.dp), size = 15.sp, color = p.muted, weight = 500)
        }

        when (val h = hero) {
            null -> Tile(Modifier.fillMaxWidth().height(200.dp), onClick = { sheet(SheetKind.Add) }) {
                T("Nothing due", weight = 600)
                Spacer(Modifier.weight(1f))
                T("Add a loan, your Metro card, a pass or someone to pay, and the next thing due shows here.", size = 14.sp, color = p.muted)
            }
            is LoanCard -> {
                val l = TrackMath.loanOf(h, t.entries)
                val m = LoanMath.nextDueMonth(l)!!
                val due = LoanMath.dueDate(l, m)
                Hero(h.id to m, lenderKeys(l.lender), "${l.lender} ${kindWord(l)}", due, today, groupIndian(l.emiPaise / 100),
                    "Due ${dayLabel(due)}. Swipe right when paid.",
                    onSwipe = { paid("${l.lender} EMI paid") { TrackOps.markLoanPaid(it, h.id, m, LocalDate.now()) } }, onClick = { open(2) })
            }
            is PayCard -> Hero(h.id to h.due, listOf(h.name), "Pay ${h.name}", h.due, today, groupIndian(h.amountPaise / 100),
                "Due ${dayLabel(h.due)}. Swipe right when paid.",
                onSwipe = { paid("Paid ${h.name}") { TrackOps.settlePay(it, h.id, LocalDate.now()) } }, onClick = { open(2) })
            is PassCard -> Hero(h.id to h.validTill, listOf(h.name), h.name, h.validTill, today,
                "${ChronoUnit.DAYS.between(today, h.validTill).coerceAtLeast(0)}",
                "Valid till ${dayLabel(h.validTill)}. Tap when renewed.", onSwipe = null, onClick = { sheet(SheetKind.Renew(h.id)) })
            else -> {}
        }

        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Tile(Modifier.weight(1f).height(168.dp), onClick = { open(2) }) {
                T("Spent this month", size = 14.sp, color = p.muted, lines = 1)
                Spacer(Modifier.weight(1f))
                Num(compactRupees(monthSpend.sumOf { it.amountPaise }), 46.sp, fit = true)
                Gap(4)
                T(TrackMath.breakdown(t.entries, thisMonth, t.cards).firstOrNull()?.let { "most on ${it.first}" } ?: "nothing yet",
                    size = 14.sp, color = p.muted, lines = 1)
            }
            val metro = t.cards.filterIsInstance<BalanceCard>().firstOrNull()
            if (metro != null) {
                val left = TrackMath.ridesLeft(metro, t.entries)
                Tile(Modifier.weight(1f).height(168.dp), onClick = { open(2) }) {
                    T(metro.name, size = 14.sp, color = p.muted, lines = 1)
                    Spacer(Modifier.weight(1f))
                    Num(compactRupees(TrackMath.balance(metro, t.entries)), 46.sp, fit = true)
                    Gap(4)
                    val low = TrackMath.isLow(metro, t.entries)
                    T(left?.let { "about $it ride" + if (it == 1) "" else "s" } ?: "balance", size = 14.sp, color = if (low) p.red else p.muted, lines = 1)
                }
            } else {
                val last = loans.maxByOrNull { it.endMonth }
                Tile(Modifier.weight(1f).height(168.dp), onClick = { open(2) }) {
                    T("Loans end", size = 14.sp, color = p.muted)
                    Spacer(Modifier.weight(1f))
                    Num(last?.endMonth?.year?.toString() ?: "--", 46.sp)
                    Gap(4)
                    T(last?.let { "${it.lender} is last" } ?: "nothing owed", size = 14.sp, color = p.muted, lines = 1)
                }
            }
        }

        val recent = data.logins.sortedByDescending { maxOf(it.lastUsed, it.updated) }.distinctBy(::groupKey).take(4)
        Tile(Modifier.fillMaxWidth(), onClick = { open(1) }) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Row {
                    recent.forEachIndexed { i, l ->
                        Logo(l.apps.map { it.pkg } + l.urls + l.title, l.title, 42.dp,
                            Modifier.offset(x = (-10 * i).dp).clip(RoundedCornerShape(13.dp)).background(p.tile).padding(2.dp))
                    }
                    if (recent.isEmpty()) T("Your logins appear here", size = 14.sp, color = p.muted)
                }
                Spacer(Modifier.weight(1f))
                Column(horizontalAlignment = Alignment.End) {
                    Num("${data.logins.size}", 34.sp)
                    T(if (data.logins.size == 1) "login" else "logins", size = 14.sp, color = p.muted)
                }
            }
        }

        if (t.cards.any { it.notify }) NotificationsTile()
        BackupTile(onClick = { open(3) })
    }
}

/** The big top tile: the next thing due. With [onSwipe] it swipes right to settle; otherwise a tap acts. */
@Composable
private fun Hero(key: Any, keys: List<String>, title: String, due: LocalDate, today: LocalDate, big: String, line: String, onSwipe: (() -> Unit)?, onClick: () -> Unit) {
    val p = LocalP.current
    val m = Modifier.fillMaxWidth().height(236.dp)
    val body: @Composable (Modifier) -> Unit = { swipe ->
        Tile(Modifier.fillMaxSize().then(swipe), onClick = onClick) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Logo(keys, title, 38.dp)
                Spacer(Modifier.width(12.dp))
                T(title, Modifier.weight(1f), weight = 600, lines = 1)
                if (ChronoUnit.DAYS.between(today, due) <= 3) Pulse(relDays(due, today))
            }
            Spacer(Modifier.weight(1f))
            Num(big, 64.sp, fit = true)
            Gap(8)
            T(line, size = 14.sp, color = p.muted)
        }
    }
    if (onSwipe != null) SwipeToConfirm(key, onSwipe, m) { body(it) } else Box(m) { body(Modifier) }
}

@Composable
private fun Pulse(text: String) {
    val p = LocalP.current
    val a by rememberInfiniteTransition(label = "pulse").animateFloat(1f, 0.25f, infiniteRepeatable(tween(1000), RepeatMode.Reverse), label = "a")
    Row(verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(8.dp).alpha(a).clip(CircleShape).background(p.red))
        Spacer(Modifier.width(6.dp))
        T(text, size = 14.sp, color = p.red, weight = 600)
    }
}

/** Reminders silently do nothing without notification permission (e.g. after a restore): say so and fix it in one tap. */
@Composable
private fun NotificationsTile() {
    val ctx = LocalContext.current
    val p = LocalP.current
    var allowed by remember { mutableStateOf(notificationsAllowed(ctx)) }
    val ask = androidx.activity.compose.rememberLauncherForActivityResult(androidx.activity.result.contract.ActivityResultContracts.RequestPermission()) { ok ->
        allowed = ok
        // Denied before: Android no longer shows the prompt, so open the app's notification settings instead.
        if (!ok) ctx.startActivity(android.content.Intent(android.provider.Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(android.provider.Settings.EXTRA_APP_PACKAGE, ctx.packageName))
    }
    androidx.lifecycle.compose.LifecycleResumeEffect(Unit) { allowed = notificationsAllowed(ctx); onPauseOrDispose { } }
    if (allowed) return
    Tile(Modifier.fillMaxWidth(), onClick = {
        if (android.os.Build.VERSION.SDK_INT >= 33) ask.launch(android.Manifest.permission.POST_NOTIFICATIONS)
        else ctx.startActivity(android.content.Intent(android.provider.Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(android.provider.Settings.EXTRA_APP_PACKAGE, ctx.packageName))
    }) {
        T("Reminders are off", weight = 600, color = p.red)
        Gap(4)
        T("Tap to allow notifications, or EMI reminders cannot reach you.", size = 14.sp, color = p.muted)
    }
}

fun notificationsAllowed(ctx: android.content.Context) =
    ctx.getSystemService(android.app.NotificationManager::class.java).areNotificationsEnabled()

@Composable
private fun BackupTile(onClick: () -> Unit) {
    val repo = LocalContext.current.repo
    val p = LocalP.current
    val m = repo.meta
    @Suppress("UNUSED_EXPRESSION") dev.local.vault.backup.Backup.version // re-read after each backup
    val last = m.getLong("lastBackup", 0)
    val error = m.getString("backupError", null)
    val set = m.getString("backupUri", null) != null
    val stale = last > 0 && System.currentTimeMillis() - last > 7 * 86_400_000L
    Tile(Modifier.fillMaxWidth(), onClick = onClick) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                T("Backup", size = 14.sp, color = p.muted)
                Gap(4)
                val (text, bad) = when {
                    !set -> "Not set up yet" to true
                    error != null -> "Needs attention" to true
                    last == 0L -> "Waiting for first backup" to false
                    stale -> "Last backup over a week ago" to true
                    else -> "Backed up ${ago(last)}" to false
                }
                T(text, weight = 600, color = if (bad) p.red else p.fg)
            }
        }
    }
}

fun ago(t: Long): String {
    val m = (System.currentTimeMillis() - t) / 60_000
    return when {
        m < 1 -> "just now"
        m < 60 -> "$m min ago"
        m < 1440 -> "${m / 60} h ago"
        else -> "${m / 1440} d ago"
    }
}
