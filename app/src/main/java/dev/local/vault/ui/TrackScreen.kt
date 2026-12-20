package dev.local.vault.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateIntAsState
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.background
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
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

/** Settled: a paid one-time card or a loan with no EMIs left. It leaves the grid; its payments stay in Paid for a while. */
fun isDone(c: Card, t: TrackData) = (c is PayCard && c.done) || (c is LoanCard && LoanMath.emisLeft(TrackMath.loanOf(c, t.entries)) == 0)

/**
 * The bento: the month on top, passes as thin strips, everything else as squares two to a row.
 * An odd square out gets a Spent shortcut beside it, so the grid is always filled. Cards that come
 * or go animate into place.
 */
@Composable
fun TrackScreen(sheet: (SheetKind) -> Unit, say: (String, Pair<String, () -> Unit>?) -> Unit) {
    val repo = LocalContext.current.repo
    val p = LocalP.current
    val t = repo.track
    val today = LocalDate.now()
    val thisMonth = YearMonth.from(today)
    val live = remember(t) { t.cards.filterNot { isDone(it, t) } }
    val passes = live.filterIsInstance<PassCard>().sortedBy { it.validTill }
    val squares = live.filterIsInstance<BalanceCard>() +
        live.filterIsInstance<LoanCard>().sortedBy { LoanMath.nextDue(TrackMath.loanOf(it, t.entries), today) ?: LocalDate.MAX } +
        live.filterIsInstance<PayCard>().sortedBy { it.due }
    val paidCount = remember(t, today) { TrackMath.paidLog(t, today).size }
    val view = "View" to { sheet(SheetKind.Paid) }

    fun undoable(text: String, change: (TrackData) -> TrackData) {
        val before = repo.track
        repo.editTrack(change)
        say(text, "Undo" to { repo.editTrack { before } })
    }

    LazyVerticalGrid(
        GridCells.Fixed(2),
        Modifier.fillMaxSize().statusBarsPadding(),
        contentPadding = PaddingValues(start = 14.dp, end = 14.dp, top = 10.dp, bottom = 110.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        item("head", span = { GridItemSpan(2) }) {
            Row(Modifier.fillMaxWidth().padding(start = 8.dp, top = 6.dp, bottom = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                T("Track", size = 30.sp, weight = 700)
                Spacer(Modifier.weight(1f))
                Row(Modifier.clip(RoundedCornerShape(10.dp)).press({ sheet(SheetKind.Paid) }).background(p.raised).padding(start = 14.dp, end = 7.dp).height(36.dp),
                    verticalAlignment = Alignment.CenterVertically) {
                    T("Paid", size = 15.sp, weight = 600)
                    Spacer(Modifier.width(8.dp))
                    Box(Modifier.clip(RoundedCornerShape(6.dp)).background(p.fg).padding(horizontal = 6.dp), contentAlignment = Alignment.Center) {
                        Num("$paidCount", 15.sp, color = p.onFg)
                    }
                }
            }
        }
        item("month", span = { GridItemSpan(2) }) { MonthTile(t, thisMonth, open = { sheet(SheetKind.Month(it)) }) }
        if (t.cards.isEmpty()) item("empty", span = { GridItemSpan(2) }) {
            Tile(Modifier.fillMaxWidth(), onClick = { sheet(SheetKind.Add) }) {
                T("Add your Metro card, a pass, or someone to pay. Tap +", color = p.muted)
            }
        }
        items(passes.size, key = { passes[it].id }, span = { GridItemSpan(2) }) { i ->
            val c = passes[i]
            PassStrip(c, today, Modifier.animateItem(), open = { sheet(SheetKind.CardForm("pass", c.id)) }, renew = { sheet(SheetKind.Renew(c.id)) })
        }
        items(squares.size, key = { squares[it].id }) { i ->
            val m = Modifier.animateItem().aspectRatio(1f)
            when (val c = squares[i]) {
                is BalanceCard -> BalanceSquare(c, t, thisMonth, m,
                    open = { sheet(SheetKind.CardForm("balance", c.id)) },
                    plus = { sheet(SheetKind.BalanceAction(c.id)) },
                    short = { say("Not enough balance. Recharge first", null); sheet(SheetKind.BalanceAction(c.id)) },
                    ride = { fare -> undoable("${formatRupees(fare)} ride logged") { TrackOps.logRide(it, c.id, fare, LocalDate.now()) } })
                is LoanCard -> {
                    val l = TrackMath.loanOf(c, t.entries)
                    LoanSquare(l, today, m, open = { sheet(SheetKind.LoanLine(l)) }) {
                        val month = LoanMath.nextDueMonth(l) ?: return@LoanSquare
                        repo.editTrack { TrackOps.markLoanPaid(it, c.id, month, LocalDate.now()) }
                        val next = LoanMath.nextDue(TrackMath.loanOf(c, repo.track.entries), today)
                        say(if (next == null) "Last EMI paid. ${l.lender} loan done" else "${l.lender} EMI paid. Next ${shortDate(next)}", view)
                    }
                }
                is PayCard -> PaySquare(c, today, m, open = { sheet(SheetKind.CardForm("pay", c.id)) }) {
                    repo.editTrack { TrackOps.settlePay(it, c.id, LocalDate.now()) }
                    say(if (c.repeats) "Paid ${c.name}. Next ${shortDate(TrackMath.nextPayDue(c.due))}" else "Paid ${c.name}", view)
                }
                else -> {}
            }
        }
        if (squares.size % 2 == 1) item("slot") {
            AddSlot(Modifier.animateItem().aspectRatio(1f)) { sheet(SheetKind.Add) }
        }
    }
}

/**
 * The month's spending. Days: big total, one bar per day, breakdown; swipe to step months, tap for the entries.
 * Months: one bar per month for the last six, with the average; tap a bar to open that month's days.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun MonthTile(t: TrackData, thisMonth: YearMonth, open: (YearMonth) -> Unit) {
    val p = LocalP.current
    val scope = rememberCoroutineScope()
    var ym by remember { mutableStateOf(thisMonth) }
    var months by remember { mutableStateOf(false) }
    val x = remember { Animatable(0f) }
    var width by remember { mutableFloatStateOf(1f) }
    val spends = remember(t.entries, ym) { TrackMath.monthSpend(t.entries, ym) }
    val perDay = remember(spends, ym) { LongArray(ym.lengthOfMonth()).also { a -> spends.forEach { a[it.date.dayOfMonth - 1] += it.amountPaise } } }
    val by = remember(t, ym) { TrackMath.breakdown(t.entries, ym, t.cards) }
    val six = remember(t.entries, thisMonth) { (5 downTo 0).map { thisMonth.minusMonths(it.toLong()) } }
    val sixTotals = remember(t.entries, six) { six.map { m -> TrackMath.monthSpend(t.entries, m).sumOf { it.amountPaise } } }
    val shownTotal = if (months) sixTotals.sum() / 6 else spends.sumOf { it.amountPaise }
    val total by animateIntAsState((shownTotal / 100).toInt(), calm(), label = "total")
    val todayIndex = if (ym == thisMonth) LocalDate.now().dayOfMonth - 1 else -1

    Tile(
        Modifier.fillMaxWidth().onSizeChanged { width = it.width.toFloat() }.graphicsLayer { translationX = x.value }
            .pointerInput(thisMonth, months) {
                if (months) return@pointerInput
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
        onClick = { if (!months) open(ym) },
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            T(when {
                months -> "Last 6 months"
                ym == thisMonth -> "Spent this month"
                else -> "Spent in ${monthName(ym)} ${ym.year}"
            }, Modifier.weight(1f), size = 14.sp, color = p.muted, lines = 1)
            Row(Modifier.clip(RoundedCornerShape(9.dp)).background(p.raised).padding(3.dp)) {
                listOf("Days" to false, "Months" to true).forEach { (label, m) ->
                    T(label, Modifier.clip(RoundedCornerShape(7.dp)).background(if (months == m) p.fg else p.raised)
                        .press({ months = m }, shrink = false).padding(horizontal = 10.dp, vertical = 4.dp),
                        size = 13.sp, weight = 600, color = if (months == m) p.onFg else p.muted)
                }
            }
        }
        Gap(10)
        Row(verticalAlignment = Alignment.Bottom) {
            T("₹", Modifier.padding(bottom = 8.dp), size = 24.sp, color = p.muted)
            Spacer(Modifier.width(4.dp))
            Num(groupIndian(total.toLong()), 58.sp, fit = true)
        }
        Gap(12)
        val muted = p.muted.copy(alpha = 0.45f)
        val fg = p.fg
        if (!months) {
            val max = perDay.maxOrNull()?.coerceAtLeast(1) ?: 1
            Canvas(Modifier.fillMaxWidth().height(48.dp)) {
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
            Row(verticalAlignment = Alignment.CenterVertically) {
                FlowRow(Modifier.weight(1f), horizontalArrangement = Arrangement.spacedBy(14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    if (by.isEmpty()) T("Nothing spent", size = 14.sp, color = p.muted)
                    by.forEach { (label, amount) ->
                        Row {
                            T(label, size = 14.sp, color = p.muted, lines = 1)
                            Spacer(Modifier.width(5.dp))
                            T(rupeesOnly(amount), size = 14.sp, weight = 600)
                        }
                    }
                }
                // Where this month sits among the last six.
                val back = ChronoUnit.MONTHS.between(ym, thisMonth).toInt()
                if (back in 0..5) Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    (5 downTo 0).forEach { k -> Box(Modifier.size(5.dp).clip(RoundedCornerShape(3.dp)).background(if (k == back) fg else p.raised)) }
                }
            }
        } else {
            val max = sixTotals.maxOrNull()?.coerceAtLeast(1) ?: 1
            Canvas(Modifier.fillMaxWidth().height(48.dp).pointerInput(six) {
                detectTapGestures { pos -> ym = six[(pos.x / (size.width / 6f)).toInt().coerceIn(0, 5)]; months = false }
            }) {
                val slot = size.width / 6
                val gap = 6.dp.toPx()
                val minH = 3.dp.toPx()
                sixTotals.forEachIndexed { i, v ->
                    val h = if (v == 0L) minH else (v.toFloat() / max * size.height).coerceAtLeast(minH)
                    drawRoundRect(if (six[i] == ym) fg else muted, Offset(i * slot + gap / 2, size.height - h), Size(slot - gap, h), CornerRadius(4.dp.toPx()))
                }
            }
            Gap(6)
            Row {
                six.forEach { m ->
                    Box(Modifier.weight(1f), contentAlignment = Alignment.Center) {
                        T(m.month.getDisplayName(TextStyle.SHORT, Locale.ENGLISH), size = 11.sp, color = if (m == ym) p.fg else p.muted, weight = if (m == ym) 600 else 400)
                    }
                }
            }
            Gap(8)
            T("A month on average. Tap a bar to see its days.", size = 13.sp, color = p.muted)
        }
    }
}

/** The small bar on a card's leading edge that says it can be swiped. */
@Composable
private fun SwipeHint(m: Modifier) = Box(m.padding(start = 5.dp).width(4.dp).height(24.dp).clip(RoundedCornerShape(2.dp)).background(LocalP.current.raised))

@Composable
private fun BalanceSquare(c: BalanceCard, t: TrackData, thisMonth: YearMonth, modifier: Modifier, open: () -> Unit, plus: () -> Unit, short: () -> Unit, ride: (Long) -> Unit) {
    val p = LocalP.current
    val haptic = LocalHapticFeedback.current
    val balance = TrackMath.balance(c, t.entries)
    val left = TrackMath.ridesLeft(c, t.entries)
    val low = TrackMath.isLow(c, t.entries)
    val shown by animateIntAsState((balance / 100).toInt(), calm(), label = "balance")
    val spent = t.entries.filter { it.cardId == c.id && it.kind == EntryKind.SPEND && YearMonth.from(it.date) == thisMonth }.sumOf { it.amountPaise }
    Tile(modifier, onClick = open, padding = 14.dp) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Badge(Kind.METRO)
            Spacer(Modifier.width(10.dp))
            T(c.name, size = 15.sp, weight = 600, lines = 1)
        }
        Spacer(Modifier.weight(1f))
        Row(verticalAlignment = Alignment.Bottom) {
            T("₹", Modifier.padding(bottom = 4.dp), size = 16.sp, color = p.muted)
            Spacer(Modifier.width(3.dp))
            Num(groupIndian(shown.toLong()), 32.sp, color = if (low) p.red else p.fg, fit = true)
        }
        Gap(4)
        val rides = left?.let { "${if (low) "Low · " else ""}$it ride${if (it == 1) "" else "s"} · " } ?: ""
        T("$rides₹${rupeesOnly(spent)} in ${monthName(thisMonth).take(3)}", size = 13.sp, color = if (low) p.red else p.muted, lines = 1)
        Gap(8)
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            c.faresPaise.take(2).forEach { fare ->
                val can = balance >= fare
                Chip(rupeesOnly(fare), Modifier.weight(1f).graphicsLayer { alpha = if (can) 1f else 0.4f }, filled = can) {
                    if (!can) short() else {
                        haptic.performHapticFeedback(HapticFeedbackType.Confirm)
                        ride(fare)
                    }
                }
            }
            Chip("+", filled = false, onClick = plus)
        }
    }
}

@Composable
private fun LoanSquare(l: dev.local.vault.data.Loan, today: LocalDate, modifier: Modifier, open: () -> Unit, paid: () -> Unit) {
    val p = LocalP.current
    val next = LoanMath.nextDue(l, today)
    val soon = next != null && !next.isAfter(today.plusDays(3))
    SwipeToConfirm(l.id to LoanMath.nextDueMonth(l), onConfirm = paid, modifier) { swipe ->
        Box(Modifier.fillMaxSize().then(swipe)) {
        Tile(Modifier.fillMaxSize(), onClick = open, padding = 14.dp) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Logo(lenderKeys(l.lender), l.lender, 36.dp, noLogo = { Badge(Kind.LOAN) })
                Spacer(Modifier.weight(1f))
                T("${LoanMath.emisLeft(l)} of ${LoanMath.emisTotal(l)} left", size = 13.sp, color = p.muted, lines = 1)
            }
            Spacer(Modifier.weight(1f))
            Num(compactRupees(l.emiPaise), 32.sp, fit = true)
            Gap(4)
            T("${l.lender}${next?.let { " · ${shortDate(it)}" } ?: ""}", size = 13.sp, color = if (soon) p.red else p.muted, lines = 1)
        }
        SwipeHint(Modifier.align(Alignment.CenterStart))
        }
    }
}

@Composable
private fun PaySquare(c: PayCard, today: LocalDate, modifier: Modifier, open: () -> Unit, paid: () -> Unit) {
    val p = LocalP.current
    val soon = !c.due.isAfter(today.plusDays(3))
    SwipeToConfirm(c.id to c.due, onConfirm = paid, modifier) { swipe ->
        Box(Modifier.fillMaxSize().then(swipe)) {
        Tile(Modifier.fillMaxSize(), onClick = open, padding = 14.dp) {
            Badge(Kind.PAY)
            Spacer(Modifier.weight(1f))
            Num(compactRupees(c.amountPaise), 32.sp, fit = true)
            Gap(4)
            T("${c.name} · ${shortDate(c.due)}", size = 13.sp, color = if (soon) p.red else p.muted, lines = 1)
        }
        SwipeHint(Modifier.align(Alignment.CenterStart))
        }
    }
}

@Composable
private fun PassStrip(c: PassCard, today: LocalDate, modifier: Modifier, open: () -> Unit, renew: () -> Unit) {
    val p = LocalP.current
    val days = ChronoUnit.DAYS.between(today, c.validTill)
    val red = days <= 3
    Tile(modifier.fillMaxWidth().height(84.dp), onClick = open, padding = 16.dp) {
        Row(Modifier.fillMaxSize(), verticalAlignment = Alignment.CenterVertically) {
            Badge(Kind.PASS, size = 40.dp)
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.Bottom) {
                    Num("${days.coerceAtLeast(0)}", 26.sp, color = if (red) p.red else p.fg)
                    Spacer(Modifier.width(5.dp))
                    T(if (days == 1L) "day" else "days", Modifier.padding(bottom = 2.dp), size = 14.sp, color = p.muted)
                }
                Gap(2)
                T(if (days < 0) "${c.name} · ran out ${shortDate(c.validTill)}" else "${c.name} · till ${shortDate(c.validTill)}",
                    size = 13.sp, color = if (red) p.red else p.muted, lines = 1)
            }
            Chip("Renew", filled = days <= 4, onClick = renew)
        }
    }
}

/** The empty half of the last row: a dashed outline that opens Add, so the grid never looks broken. */
@Composable
private fun AddSlot(modifier: Modifier, open: () -> Unit) {
    val p = LocalP.current
    val line = p.raised
    Column(
        modifier.clip(RoundedCornerShape(16.dp)).press(open, shrink = false).drawBehind {
            val w = 1.5.dp.toPx()
            drawRoundRect(line, Offset(w / 2, w / 2), Size(size.width - w, size.height - w), CornerRadius(16.dp.toPx()),
                style = Stroke(w, pathEffect = PathEffect.dashPathEffect(floatArrayOf(6.dp.toPx(), 5.dp.toPx()))))
        },
        verticalArrangement = Arrangement.Center, horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        T("+", size = 26.sp, color = p.muted)
        T("Add", size = 14.sp, color = p.muted)
    }
}
