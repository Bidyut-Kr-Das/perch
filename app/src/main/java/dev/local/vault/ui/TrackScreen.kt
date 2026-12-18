package dev.local.vault.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateIntAsState
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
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
import dev.local.vault.data.EntryKind
import dev.local.vault.data.LoanCard
import dev.local.vault.data.PassCard
import dev.local.vault.data.PayCard
import dev.local.vault.data.TrackData
import dev.local.vault.loans.LoanMath
import dev.local.vault.repo
import dev.local.vault.track.TrackMath
import dev.local.vault.track.TrackOps
import java.time.LocalDate
import java.time.YearMonth
import java.time.format.TextStyle
import java.time.temporal.ChronoUnit
import java.util.Locale
import kotlinx.coroutines.launch

/** "Dec 20". */
fun shortDate(d: LocalDate) = "${d.month.getDisplayName(TextStyle.SHORT, Locale.ENGLISH)} ${d.dayOfMonth}"

fun monthName(m: YearMonth) = m.month.getDisplayName(TextStyle.FULL, Locale.ENGLISH)

/** Whole rupees, grouped the Indian way, without the sign: the sign is drawn smaller beside the number. */
fun rupeesOnly(paise: Long) = groupIndian(paise / 100)

/** A one-time pass that ran out, or a one-time payment that is settled. */
fun isDone(c: Card, today: LocalDate) = (c is PayCard && c.done) || (c is PassCard && !c.repeats && c.validTill.isBefore(today))

@Composable
fun TrackScreen(sheet: (SheetKind) -> Unit, say: (String, Pair<String, () -> Unit>?) -> Unit) {
    val repo = LocalContext.current.repo
    val p = LocalP.current
    val t = repo.track
    val today = LocalDate.now()
    val thisMonth = YearMonth.from(today)

    // Loans and pays sort by their next date; those due within 3 days (or overdue) go first.
    val dated = remember(t, today) {
        t.cards.filterNot { isDone(it, today) }.mapNotNull { c ->
            when (c) {
                is LoanCard -> c to LoanMath.nextDue(TrackMath.loanOf(c, t.entries), today)
                is PayCard -> c to c.due
                else -> null
            }
        }.sortedBy { it.second ?: LocalDate.MAX }
    }
    val urgent = dated.filter { (_, d) -> d != null && !d.isAfter(today.plusDays(3)) }.map { it.first }
    val rest = dated.map { it.first } - urgent.toSet()
    val grid = t.cards.filter { (it is BalanceCard || it is PassCard) && !isDone(it, today) }
    val done = t.cards.filter { isDone(it, today) }

    fun undoable(text: String, change: (TrackData) -> TrackData) {
        val before = repo.track
        repo.editTrack(change)
        say(text, "Undo" to { repo.editTrack { before } })
    }

    Column(
        Modifier.fillMaxSize().statusBarsPadding().verticalScroll(rememberScrollState()).padding(horizontal = 14.dp).padding(top = 10.dp, bottom = 110.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 6.dp), verticalAlignment = Alignment.Bottom) {
            T("Track", size = 30.sp, weight = 700)
            Spacer(Modifier.weight(1f))
            T(monthName(thisMonth).take(3), size = 15.sp, color = p.muted)
        }

        MonthTile(t, thisMonth, open = { sheet(SheetKind.Month(it)) })

        if (t.cards.isEmpty()) {
            Tile(Modifier.fillMaxWidth(), onClick = { sheet(SheetKind.NewCard) }) {
                T("Add your Metro card, a pass, or someone to pay. Tap +", color = p.muted)
            }
        }

        @Composable
        fun Dated(c: Card) = when (c) {
            is LoanCard -> LoanTile(TrackMath.loanOf(c, t.entries), today) { sheet(SheetKind.LoanLine(TrackMath.loanOf(c, t.entries))) }
            is PayCard -> PayTile(c, today, open = { sheet(SheetKind.CardForm("pay", c.id)) }) {
                undoable(if (c.repeats) "Paid ${c.name}. Next ${shortDate(TrackMath.nextPayDue(c.due))}" else "Paid ${c.name}") {
                    TrackOps.settlePay(it, c.id, LocalDate.now())
                }
            }
            else -> {}
        }

        urgent.forEach { Dated(it) }

        grid.chunked(2).forEach { pair ->
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                pair.forEach { c ->
                    val m = Modifier.weight(1f)
                    when (c) {
                        is BalanceCard -> BalanceTile(c, t, thisMonth, m,
                            open = { sheet(SheetKind.CardForm("balance", c.id)) },
                            plus = { sheet(SheetKind.BalanceAction(c.id)) },
                            ride = { fare ->
                                undoable("${formatRupees(fare)} ride logged") { TrackOps.logRide(it, c.id, fare, LocalDate.now()) }
                            })
                        is PassCard -> PassTile(c, today, m,
                            open = { sheet(SheetKind.CardForm("pass", c.id)) },
                            renew = { sheet(SheetKind.Renew(c.id)) })
                        else -> {}
                    }
                }
                if (pair.size == 1) Spacer(Modifier.weight(1f))
            }
        }

        rest.forEach { Dated(it) }

        if (done.isNotEmpty()) DoneGroup(done, delete = { c -> undoable("Deleted ${c.name}") { TrackOps.deleteCard(it, c.id) } })
    }
}

/** The month's spending: big number, one bar per day, breakdown. Swipe to step months, tap for the entries. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun MonthTile(t: TrackData, thisMonth: YearMonth, open: (YearMonth) -> Unit) {
    val p = LocalP.current
    val scope = rememberCoroutineScope()
    var ym by remember { mutableStateOf(thisMonth) }
    val x = remember { Animatable(0f) }
    var width by remember { mutableFloatStateOf(1f) }
    val spends = remember(t.entries, ym) { TrackMath.monthSpend(t.entries, ym) }
    val perDay = remember(spends, ym) { LongArray(ym.lengthOfMonth()).also { a -> spends.forEach { a[it.date.dayOfMonth - 1] += it.amountPaise } } }
    val by = remember(t, ym) { TrackMath.breakdown(t.entries, ym, t.cards) }
    val total by animateIntAsState((spends.sumOf { it.amountPaise } / 100).toInt(), calm(), label = "total")
    val todayIndex = if (ym == thisMonth) LocalDate.now().dayOfMonth - 1 else -1

    Tile(
        Modifier.fillMaxWidth().onSizeChanged { width = it.width.toFloat() }.graphicsLayer { translationX = x.value }
            .pointerInput(thisMonth) {
                val vt = VelocityTracker()
                detectHorizontalDragGestures(
                    onDragStart = { vt.resetTracking() },
                    onHorizontalDrag = { ch, d ->
                        ch.consume()
                        vt.addPosition(ch.uptimeMillis, ch.position)
                        // Resist going past the current month.
                        val nx = x.value + d
                        scope.launch { x.snapTo(if (nx < 0 && ym >= thisMonth) nx * 0.3f else nx) }
                    },
                    onDragEnd = {
                        val v = vt.calculateVelocity().x
                        val projected = x.value + v * 0.2f
                        val step = when {
                            projected > width * 0.3f -> -1L
                            projected < -width * 0.3f && ym < thisMonth -> 1L
                            else -> 0L
                        }
                        scope.launch {
                            if (step != 0L) {
                                ym = ym.plusMonths(step)
                                x.snapTo(-x.value.coerceIn(-width * 0.3f, width * 0.3f))
                            }
                            x.animateTo(0f, flick(), initialVelocity = if (step == 0L) v else 0f)
                        }
                    },
                    onDragCancel = { scope.launch { x.animateTo(0f, flick()) } },
                )
            },
        onClick = { open(ym) },
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            T(if (ym == thisMonth) "Spent this month" else "Spent in ${monthName(ym)}", Modifier.weight(1f), size = 14.sp, color = p.muted, lines = 1)
            T("${monthName(ym).take(3)} ${ym.year}", size = 14.sp, color = p.muted)
        }
        Gap(12)
        Row(verticalAlignment = Alignment.Bottom) {
            T("₹", Modifier.padding(bottom = 8.dp), size = 24.sp, color = p.muted)
            Spacer(Modifier.width(4.dp))
            Num(groupIndian(total.toLong()), 62.sp, fit = true)
        }
        Gap(12)
        val max = perDay.maxOrNull()?.coerceAtLeast(1) ?: 1
        val muted = p.muted.copy(alpha = 0.45f)
        val fg = p.fg
        Canvas(Modifier.fillMaxWidth().height(40.dp)) {
            val n = perDay.size
            val slot = size.width / n
            val bar = (slot * 0.62f).coerceAtLeast(1f)
            val minH = 3.dp.toPx()
            perDay.forEachIndexed { i, v ->
                val h = if (v == 0L) minH else (v.toFloat() / max * size.height).coerceAtLeast(minH)
                drawRoundRect(if (i == todayIndex) fg else muted, Offset(i * slot + (slot - bar) / 2, size.height - h), Size(bar, h), CornerRadius(bar / 2))
            }
        }
        Gap(12)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            if (by.isEmpty()) T("Nothing spent", size = 14.sp, color = p.muted)
            by.forEach { (label, amount) ->
                Row {
                    T(label, size = 14.sp, color = p.muted, lines = 1)
                    Spacer(Modifier.width(5.dp))
                    T(rupeesOnly(amount), size = 14.sp, weight = 600)
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun BalanceTile(c: BalanceCard, t: TrackData, thisMonth: YearMonth, modifier: Modifier, open: () -> Unit, plus: () -> Unit, ride: (Long) -> Unit) {
    val p = LocalP.current
    val haptic = LocalHapticFeedback.current
    val balance = TrackMath.balance(c, t.entries)
    val left = TrackMath.ridesLeft(c, t.entries)
    val shown by animateIntAsState((balance / 100).toInt(), calm(), label = "balance")
    val mine = t.entries.filter { it.cardId == c.id && YearMonth.from(it.date) == thisMonth }
    val rides = mine.count { it.kind == EntryKind.RIDE }
    val spent = mine.filter { it.kind == EntryKind.SPEND }.sumOf { it.amountPaise }
    Tile(modifier, onClick = open) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Logo(c.name, c.name, 32.dp)
            Spacer(Modifier.weight(1f))
            T(c.name, Modifier.padding(start = 8.dp), size = 14.sp, color = p.muted, lines = 1)
        }
        Gap(12)
        Row(verticalAlignment = Alignment.Bottom) {
            T("₹", Modifier.padding(bottom = 5.dp), size = 18.sp, color = p.muted)
            Spacer(Modifier.width(3.dp))
            Num(groupIndian(shown.toLong()), 44.sp, fit = true)
        }
        Gap(4)
        if (left != null) {
            val low = left <= c.lowRides
            T(if (low) "Low: about $left ride${if (left == 1) "" else "s"} left" else "about $left rides left", size = 14.sp,
                color = if (low) p.red else p.muted, weight = if (low) 600 else 400)
        }
        T("$rides ride${if (rides == 1) "" else "s"}, spent ₹${rupeesOnly(spent)} in ${monthName(thisMonth).take(3)}", size = 14.sp, color = p.muted)
        Gap(12)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            c.faresPaise.forEach { fare ->
                Chip(rupeesOnly(fare)) {
                    haptic.performHapticFeedback(HapticFeedbackType.Confirm)
                    ride(fare)
                }
            }
            Chip("+", filled = false, onClick = plus)
        }
    }
}

@Composable
private fun PassTile(c: PassCard, today: LocalDate, modifier: Modifier, open: () -> Unit, renew: () -> Unit) {
    val p = LocalP.current
    val days = ChronoUnit.DAYS.between(today, c.validTill)
    val red = days <= 3
    Tile(modifier, onClick = open) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Logo(c.name, c.name, 32.dp)
            Spacer(Modifier.weight(1f))
            T("Pass", Modifier.padding(start = 8.dp), size = 14.sp, color = p.muted, lines = 1)
        }
        Gap(12)
        Row(verticalAlignment = Alignment.Bottom) {
            Num("${days.coerceAtLeast(0)}", 44.sp, color = if (red) p.red else p.fg, fit = true)
            Spacer(Modifier.width(6.dp))
            T(if (days == 1L) "day left" else "days left", Modifier.padding(bottom = 5.dp), color = p.muted, lines = 1)
        }
        Gap(4)
        T(if (days < 0) "Ran out ${shortDate(c.validTill)}" else "Valid till ${shortDate(c.validTill)}", size = 14.sp, color = if (red) p.red else p.muted, lines = 1)
        T("${c.name}, ₹${rupeesOnly(c.amountPaise)}", size = 14.sp, color = p.muted, lines = 1)
        Gap(12)
        Chip("Renewed", filled = days <= 4, onClick = renew)
    }
}

@Composable
private fun PayTile(c: PayCard, today: LocalDate, open: () -> Unit, paid: () -> Unit) {
    val p = LocalP.current
    val days = ChronoUnit.DAYS.between(today, c.due)
    val when_ = when {
        days < 0 -> "Was due ${shortDate(c.due)}"
        days == 0L -> "Due today"
        else -> "By ${shortDate(c.due)}, ${relDays(c.due, today).let { if (it == "tomorrow") it else "in $it" }}"
    }
    SwipeToConfirm(c.id to c.due, onConfirm = paid, Modifier.fillMaxWidth()) { swipe ->
        Tile(Modifier.fillMaxWidth().then(swipe), onClick = open) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Logo(c.name, c.name, 40.dp)
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    T("Pay ${c.name}", weight = 600, lines = 1)
                    Gap(4)
                    T("$when_. Swipe right when paid.", size = 14.sp, color = if (days <= 3) p.red else p.muted)
                }
                Spacer(Modifier.width(8.dp))
                Num(compactRupees(c.amountPaise), 28.sp)
            }
        }
    }
}

/** Settled one-time cards, collapsed. Long press a row, then tap it again, to delete. */
@Composable
private fun DoneGroup(done: List<Card>, delete: (Card) -> Unit) {
    val p = LocalP.current
    var open by remember { mutableStateOf(false) }
    var confirm by remember { mutableStateOf<String?>(null) }
    Row(Modifier.fillMaxWidth().press({ open = !open }).padding(horizontal = 8.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
        T("Done (${done.size})", size = 15.sp, color = p.muted, weight = 500)
        Spacer(Modifier.weight(1f))
        T(if (open) "Hide" else "Show", size = 14.sp, color = p.muted)
    }
    if (open) done.forEach { c ->
        val asking = confirm == c.id
        Tile(Modifier.fillMaxWidth().graphicsLayer { alpha = if (asking) 1f else 0.6f },
            onClick = { if (asking) { confirm = null; delete(c) } else confirm = null },
            onLongClick = { confirm = c.id }) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                val label = when (c) {
                    is PayCard -> "Paid ${c.name}"
                    is PassCard -> "${c.name} ended ${shortDate(c.validTill)}"
                    else -> c.name
                }
                T(if (asking) "Delete ${c.name}? Tap to confirm" else label, Modifier.weight(1f), color = if (asking) p.red else p.fg, weight = if (asking) 600 else 400, lines = 1)
                if (!asking) T(when (c) { is PayCard -> "₹${rupeesOnly(c.amountPaise)}"; is PassCard -> "₹${rupeesOnly(c.amountPaise)}"; else -> "" }, size = 14.sp, color = p.muted)
            }
        }
    }
}
