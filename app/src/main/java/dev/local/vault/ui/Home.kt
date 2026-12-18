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
import dev.local.vault.data.Loan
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
    val loans = dev.local.vault.track.TrackMath.loans(repo.track)
    val active = loans.filter { LoanMath.nextDueMonth(it) != null }.sortedBy { LoanMath.nextDue(it, today) }
    val next = active.firstOrNull()
    val thisMonth = YearMonth.from(today)
    val monthTotal = loans.filter { thisMonth >= LoanMath.firstMonth(it) && thisMonth <= it.endMonth }.sumOf { it.emiPaise }

    Column(
        Modifier.fillMaxSize().statusBarsPadding().verticalScroll(rememberScrollState()).padding(horizontal = 14.dp).padding(top = 10.dp, bottom = 110.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 6.dp), verticalAlignment = Alignment.Bottom) {
            T(today.month.getDisplayName(TextStyle.FULL, Locale.ENGLISH), size = 30.sp, weight = 700)
            Spacer(Modifier.weight(1f))
            T("Settings", Modifier.press({ open(3) }).padding(vertical = 6.dp), size = 15.sp, color = p.muted, weight = 500)
        }

        if (next == null) {
            Tile(Modifier.fillMaxWidth().height(200.dp), onClick = { sheet(SheetKind.LoanLine(null)) }) {
                T("No loans yet", weight = 600)
                Spacer(Modifier.weight(1f))
                T("Add one in a single line, like", size = 14.sp, color = p.muted)
                Gap(4)
                T("axis car 12450 on 5th till mar 2029", size = 17.sp, weight = 500)
            }
        } else {
            NextEmiTile(next, today, onPaid = { m ->
                val before = repo.track
                repo.editTrack { dev.local.vault.track.TrackOps.markLoanPaid(it, next.id, m, today) }
                say("${next.lender} marked paid", "Undo" to { repo.editTrack { before } })
            }, onOpen = { open(2) })
        }

        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Tile(Modifier.weight(1f).height(168.dp), onClick = { open(2) }) {
                T("This month", size = 14.sp, color = p.muted)
                Spacer(Modifier.weight(1f))
                Num(compactRupees(monthTotal), 46.sp)
                Gap(6)
                loans.count { thisMonth <= it.endMonth }.let { n -> T("across $n loan" + if (n == 1) "" else "s", size = 14.sp, color = p.muted) }
            }
            val last = loans.maxByOrNull { it.endMonth }
            Tile(Modifier.weight(1f).height(168.dp), onClick = { open(2) }) {
                T("Loans end", size = 14.sp, color = p.muted)
                Spacer(Modifier.weight(1f))
                Num(last?.endMonth?.year?.toString() ?: "--", 46.sp)
                Gap(6)
                T(last?.let { "${it.lender} is last" } ?: "nothing owed", size = 14.sp, color = p.muted, lines = 1)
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

        if (loans.isNotEmpty()) NotificationsTile()
        BackupTile(onClick = { open(3) })
    }
}

@Composable
private fun NextEmiTile(loan: Loan, today: LocalDate, onPaid: (YearMonth) -> Unit, onOpen: () -> Unit) {
    val p = LocalP.current
    val haptic = LocalHapticFeedback.current
    val scope = rememberCoroutineScope()
    val month = LoanMath.nextDueMonth(loan) ?: return
    val due = LoanMath.dueDate(loan, month)
    val days = ChronoUnit.DAYS.between(today, due)
    val urgent = days <= 3
    val x = remember(loan.id, month) { Animatable(0f) }
    var width by remember { mutableFloatStateOf(1f) }

    Box(Modifier.fillMaxWidth().height(236.dp).clip(RoundedCornerShape(26.dp)).background(p.fg).onSizeChanged { width = it.width.toFloat() }) {
        // Revealed under the tile while swiping.
        T("Paid", Modifier.align(Alignment.CenterStart).padding(start = 26.dp).alpha((x.value / (width * 0.4f)).coerceIn(0f, 1f)), size = 22.sp, color = p.onFg, weight = 700)
        Tile(
            Modifier.fillMaxSize().graphicsLayer { translationX = x.value }
                .pointerInput(loan.id, month) {
                    val vt = VelocityTracker()
                    detectHorizontalDragGestures(
                        onDragStart = { vt.resetTracking() },
                        onHorizontalDrag = { ch, d ->
                            ch.consume()
                            vt.addPosition(ch.uptimeMillis, ch.position)
                            val nx = x.value + d
                            // Rubber band: resists dragging left and past 60% to the right.
                            val max = width * 0.6f
                            val banded = when { nx < 0 -> nx * 0.3f; nx > max -> max + (nx - max) * 0.3f; else -> nx }
                            scope.launch { x.snapTo(banded) }
                        },
                        onDragEnd = {
                            val v = vt.calculateVelocity().x
                            val projected = x.value + v * 0.2f
                            scope.launch {
                                if (projected > width * 0.45f) {
                                    x.animateTo(width, calm(), initialVelocity = v)
                                    haptic.performHapticFeedback(HapticFeedbackType.Confirm)
                                    onPaid(month)
                                    x.snapTo(-width * 0.25f)
                                    x.animateTo(0f, flick())
                                } else {
                                    x.animateTo(0f, flick(), initialVelocity = v)
                                }
                            }
                        },
                    )
                },
            onClick = onOpen,
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Logo(lenderKeys(loan.lender), loan.lender, 38.dp)
                Spacer(Modifier.width(12.dp))
                T("${loan.lender} ${kindWord(loan)}", Modifier.weight(1f), weight = 600, lines = 1)
                if (urgent) Pulse(relDays(due, today))
            }
            Spacer(Modifier.weight(1f))
            Num(groupIndian(loan.emiPaise / 100), 64.sp)
            Gap(8)
            T("Due ${dayLabel(due)}. Swipe right when paid.", size = 14.sp, color = p.muted)
        }
    }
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
