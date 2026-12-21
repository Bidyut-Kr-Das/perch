package dev.local.vault.ui

import android.Manifest
import android.app.DatePickerDialog
import android.app.TimePickerDialog
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import dev.local.vault.data.LoanCard
import dev.local.vault.loans.LoanMath
import dev.local.vault.track.TrackMath
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import dev.local.vault.data.BalanceCard
import dev.local.vault.data.Card
import dev.local.vault.data.Entry
import dev.local.vault.data.EntryKind
import dev.local.vault.data.Json
import dev.local.vault.data.PassCard
import dev.local.vault.data.PayCard
import dev.local.vault.data.TrackData
import dev.local.vault.reminders.Reminders
import dev.local.vault.repo
import dev.local.vault.track.TrackOps
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.LocalTime
import java.time.YearMonth
import java.time.format.TextStyle as DateStyle
import java.util.Locale
import java.util.UUID

/** Shows a toast, with an optional action such as Undo. */
typealias Say = (String, Pair<String, () -> Unit>?) -> Unit

/** "450" or "45.5" to paise; null for anything that is not a positive amount. */
fun paiseOf(text: String): Long? = text.trim().replace(",", "").toBigDecimalOrNull()
    ?.takeIf { it.signum() > 0 }?.movePointRight(2)?.toLong()

private fun amountText(paise: Long): String = if (paise < 0) "-" + amountText(-paise) else if (paise % 100 == 0L) "${paise / 100}" else "%d.%02d".format(paise / 100, paise % 100)

private fun tfv(s: String) = TextFieldValue(s, TextRange(s.length))

/** Captures the state before a change so the toast can put it back exactly. */
private fun undoable(repo: dev.local.vault.data.VaultRepo, say: Say, text: String, change: (TrackData) -> TrackData) {
    val before = repo.track
    repo.editTrack(change)
    say(text, "Undo" to { repo.editTrack { before } })
}

/** The "i" that shows or hides an explanation. */
@Composable
fun InfoDot(open: Boolean, label: String, toggle: () -> Unit) {
    val p = LocalP.current
    Box(Modifier.press(toggle).size(26.dp).clip(RoundedCornerShape(13.dp)).background(if (open) p.fg else p.raised).semantics { contentDescription = label },
        contentAlignment = Alignment.Center) { T("i", size = 14.sp, weight = 700, color = if (open) p.onFg else p.muted) }
}

/** A sheet title with an "i" beside it; the explanation shows only when asked for. */
@Composable
private fun InfoTitle(text: String, info: String) {
    val p = LocalP.current
    var open by remember { mutableStateOf(false) }
    Row(verticalAlignment = Alignment.CenterVertically) {
        T(text, size = 24.sp, weight = 700)
        Spacer(Modifier.width(10.dp))
        InfoDot(open, "About $text") { open = !open }
    }
    if (open) { Gap(8); T(info, size = 14.sp, color = p.muted) }
    Gap(16)
}

@Composable
private fun Title(text: String, sub: String? = null) {
    val p = LocalP.current
    T(text, size = 24.sp, weight = 700)
    if (sub != null) { Gap(4); T(sub, size = 14.sp, color = p.muted) }
    Gap(16)
}

/** The big dot-matrix amount with the number keyboard. */
@Composable
private fun AmountField(value: TextFieldValue, onValue: (TextFieldValue) -> Unit, focus: FocusRequester? = null, signed: Boolean = false) {
    val p = LocalP.current
    Row(verticalAlignment = Alignment.Bottom) {
        T("₹", Modifier.padding(bottom = 10.dp), size = 28.sp, color = p.muted)
        Spacer(Modifier.width(6.dp))
        BasicTextField(
            value, { v ->
                val ok = v.text.withIndex().all { (i, ch) -> ch.isDigit() || ch == '.' || (signed && ch == '-' && i == 0) }
                if (v.text.length <= 9 && ok) onValue(v)
            },
            Modifier.weight(1f).then(if (focus != null) Modifier.focusRequester(focus) else Modifier),
            singleLine = true,
            textStyle = TextStyle(fontFamily = Doto, fontSize = 64.sp, color = p.fg, letterSpacing = (-0.02).em),
            cursorBrush = SolidColor(p.fg),
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal, autoCorrectEnabled = false),
            decorationBox = { inner ->
                if (value.text.isEmpty()) Num("0", 64.sp, color = p.muted.copy(alpha = 0.4f))
                inner()
            },
        )
    }
}

fun pickDate(ctx: android.content.Context, start: LocalDate, set: (LocalDate) -> Unit) =
    DatePickerDialog(ctx, { _, y, m, d -> set(LocalDate.of(y, m + 1, d)) }, start.year, start.monthValue - 1, start.dayOfMonth).show()

/** Today, Yesterday, or any date from the picker. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun DateChips(date: LocalDate, set: (LocalDate) -> Unit) {
    val ctx = LocalContext.current
    val today = LocalDate.now()
    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Chip("Today", filled = date == today) { set(today) }
        Chip("Yesterday", filled = date == today.minusDays(1)) { set(today.minusDays(1)) }
        val other = date != today && date != today.minusDays(1)
        Chip(if (other) dayLabel(date) else "Pick a date", filled = other) { pickDate(ctx, date, set) }
    }
}

@Composable
fun AddSheet(sheet: (SheetKind) -> Unit) {
    val p = LocalP.current
    Title("Add")
    Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).press({ sheet(SheetKind.Spent) }).background(p.fg).padding(16.dp),
        verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(40.dp).clip(RoundedCornerShape(11.dp)).background(p.onFg.copy(alpha = 0.08f)), contentAlignment = Alignment.Center) {
            GlyphIcon(Glyph.RECEIPT, p.onFg)
        }
        Spacer(Modifier.width(12.dp))
        Column {
            T("Spent", weight = 600, color = p.onFg)
            T("A one-off expense", size = 13.sp, color = p.onFg.copy(alpha = 0.6f))
        }
    }
    Gap(10)
    val kinds = listOf(
        Triple(Kind.METRO, "Metro card" to "Balance and fares", SheetKind.CardForm("balance", null)),
        Triple(Kind.PASS, "Pass" to "Ends on a date", SheetKind.CardForm("pass", null)),
        Triple(Kind.PAY, "Pay someone" to "By a date", SheetKind.CardForm("pay", null)),
        Triple(Kind.LOAN, "Loan" to "Monthly EMI", SheetKind.LoanLine(null)),
    )
    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(p.raised)) {
        kinds.forEachIndexed { i, (k, words, go) ->
            if (i > 0) Box(Modifier.fillMaxWidth().height(1.dp).background(p.tile))
            Row(Modifier.fillMaxWidth().press({ sheet(go) }).padding(horizontal = 16.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                Badge(k)
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    T(words.first, weight = 600)
                    T(words.second, size = 13.sp, color = p.muted)
                }
                T("›", size = 22.sp, color = p.muted)
            }
        }
    }
}

/** Payments from the last month, and a running loan's EMIs. Swipe one left to undo it; nothing else here changes the money. */
@Composable
fun PaidSheet(say: Say) {
    val repo = LocalContext.current.repo
    val p = LocalP.current
    val t = repo.track
    val log = TrackMath.paidLog(t, LocalDate.now())
    InfoTitle("Paid", "Swipe an entry left to undo it. A payment stays here for a month; a loan's EMIs stay until a month after its last EMI. Your monthly totals keep them after they leave.")
    if (log.isEmpty()) T("Nothing paid yet", color = p.muted)
    LazyColumn(Modifier.heightIn(max = 520.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        items(log, key = { it.id }) { e ->
            val card = t.cards.firstOrNull { it.id == e.cardId }
            val loan = card as? LoanCard
            val title = if (loan != null && e.settles != null) "${e.cardName} EMI · ${shortDate(LoanMath.dueDate(loan.loan, e.settles))}"
                else "${e.cardName} · ${shortDate(e.date)}"
            SwipeToConfirm(e.id, label = "Undo", dir = -1, modifier = Modifier.animateItem(), onConfirm = {
                if (TrackOps.undoPaid(repo.track, e.id) == repo.track) say("Undo the newer ${e.cardName} payment first", null)
                else {
                    repo.editTrack { TrackOps.undoPaid(it, e.id) }
                    val back = loan?.let { TrackMath.loanOf(it, repo.track.entries) }
                    say(if (back != null) "Undone. ${e.cardName} back to ${LoanMath.emisLeft(back)} of ${LoanMath.emisTotal(back)} left" else "Undone. ${e.cardName} is back", null)
                }
            }) { swipe ->
                Row(Modifier.fillMaxWidth().then(swipe).clip(RoundedCornerShape(14.dp)).background(p.raised).padding(horizontal = 14.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically) {
                    Badge(if (loan != null) Kind.LOAN else Kind.PAY)
                    Spacer(Modifier.width(12.dp))
                    T(title, Modifier.weight(1f), size = 15.sp, weight = 600, lines = 1)
                    Spacer(Modifier.width(8.dp))
                    Num(compactRupees(e.amountPaise), 20.sp)
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SpentSheet(close: () -> Unit, say: Say) {
    val repo = LocalContext.current.repo
    var amount by remember { mutableStateOf(TextFieldValue("")) }
    var note by remember { mutableStateOf(TextFieldValue("")) }
    var date by remember { mutableStateOf(LocalDate.now()) }
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { runCatching { focus.requestFocus() } }
    val recent = remember(repo.track.entries) {
        repo.track.entries.filter { it.cardId == null && it.note.isNotBlank() }.sortedByDescending { it.date }.map { it.note }.distinct().take(4)
    }
    val paise = paiseOf(amount.text)
    Title("Spent", "Counts toward this month.")
    AmountField(amount, { amount = it }, focus)
    Gap(12)
    Field(note, { note = it }, "What for? (optional)")
    if (recent.isNotEmpty()) {
        Gap(8)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            recent.forEach { n -> Chip(n, filled = note.text == n) { note = tfv(n) } }
        }
    }
    Gap(12)
    DateChips(date) { date = it }
    Gap(16)
    Button("Save", Modifier.fillMaxWidth(), enabled = paise != null) {
        val e = Entry(UUID.randomUUID().toString(), paise!!, date, EntryKind.SPEND, null, "", null, note.text.trim())
        undoable(repo, say, "${formatRupees(e.amountPaise)} spent saved") { TrackOps.addEntry(it, e) }
        close()
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun BalanceActionSheet(c: BalanceCard, close: () -> Unit, say: Say) {
    val repo = LocalContext.current.repo
    var recharge by remember { mutableStateOf(true) }
    var amount by remember { mutableStateOf(TextFieldValue("")) }
    var date by remember { mutableStateOf(LocalDate.now()) }
    val paise = paiseOf(amount.text)
    Title(c.name, if (recharge) "Recharging counts as spending. Rides only use the card's balance." else "For a day the fare was different.")
    Row2 {
        Chip("Recharge", filled = recharge) { recharge = true }
        Chip("Ride, other fare", filled = !recharge) { recharge = false }
        Spacer(Modifier.weight(1f))
    }
    Gap(12)
    AmountField(amount, { amount = it })
    if (recharge) {
        Gap(8)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            listOf(200, 500, 1000).forEach { r -> Chip("$r", filled = amount.text == "$r") { amount = tfv("$r") } }
        }
    }
    Gap(12)
    DateChips(date) { date = it }
    Gap(16)
    Button(if (recharge) "Recharge" else "Log ride", Modifier.fillMaxWidth(), enabled = paise != null) {
        val a = paise!!
        if (recharge) undoable(repo, say, "Recharged ${formatRupees(a)}") { TrackOps.recharge(it, c.id, a, date) }
        else if (TrackMath.balance(c, repo.track.entries) < a) { say("Not enough balance for ${formatRupees(a)}. Recharge first", null); return@Button }
        else undoable(repo, say, "${formatRupees(a)} ride logged") { TrackOps.logRide(it, c.id, a, date) }
        close()
    }
    // This month's rides and recharges, so a wrong tap (also one from the notification) can be removed.
    val p = LocalP.current
    val recent = repo.track.entries.filter { it.cardId == c.id && YearMonth.from(it.date) == YearMonth.now() }.sortedByDescending { it.date }.take(10)
    if (recent.isNotEmpty()) {
        Gap(16)
        T("This month", size = 14.sp, color = p.muted)
        Column(Modifier.heightIn(max = 240.dp).verticalScroll(rememberScrollState())) {
            recent.forEach { e ->
                Row(Modifier.fillMaxWidth().padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                    T("${if (e.kind == EntryKind.RIDE) "Ride" else "Recharge"}, ${shortDate(e.date)}", Modifier.weight(1f), lines = 1)
                    T(formatRupees(e.amountPaise), weight = 600)
                    Spacer(Modifier.width(10.dp))
                    Chip("×", filled = false) {
                        undoable(repo, say, "Deleted ${formatRupees(e.amountPaise)}") { TrackOps.deleteEntry(it, e.id) }
                    }
                }
            }
        }
    }
}

@Composable
fun RenewSheet(c: PassCard, close: () -> Unit, say: Say) {
    val ctx = LocalContext.current
    val repo = ctx.repo
    var till by remember { mutableStateOf(LocalDate.now().plusMonths(1)) }
    var amount by remember { mutableStateOf(tfv(amountText(c.amountPaise))) }
    val paise = paiseOf(amount.text)
    Title("Renewed ${c.name}", "Pick the new valid-till date.")
    T("Valid till", size = 14.sp, color = LocalP.current.muted)
    Gap(6)
    Chip(dayLabel(till)) { pickDate(ctx, till) { till = it } }
    Gap(16)
    T("Paid", size = 14.sp, color = LocalP.current.muted)
    AmountField(amount, { amount = it })
    Gap(16)
    Button("Save", Modifier.fillMaxWidth(), enabled = paise != null) {
        undoable(repo, say, "Renewed till ${shortDate(till)}") { TrackOps.renewPass(it, c.id, till, paise!!, LocalDate.now()) }
        Reminders.schedule(ctx)
        close()
    }
}

@Composable
fun MonthSheet(ym: YearMonth, say: Say) {
    val repo = LocalContext.current.repo
    val p = LocalP.current
    val t = repo.track
    val spends = dev.local.vault.track.TrackMath.monthSpend(t.entries, ym).sortedByDescending { it.date }
    Title("${monthName(ym)} ${ym.year}", "${spends.size} entr${if (spends.size == 1) "y" else "ies"}. Rides are on the Metro card, not here.")
    Column(Modifier.heightIn(max = 520.dp).verticalScroll(rememberScrollState())) {
        if (spends.isEmpty()) T("Nothing spent this month.", color = p.muted)
        spends.groupBy { it.date }.forEach { (day, list) ->
            T(dayLabel(day), size = 13.sp, color = p.muted, weight = 500)
            Gap(4)
            list.forEach { e ->
                Row(Modifier.fillMaxWidth().padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        T(e.note.ifBlank { e.cardName.ifBlank { "Spent" } }, weight = 500, lines = 1)
                        if (e.cardName.isNotBlank() && e.note.isNotBlank()) T(e.cardName, size = 13.sp, color = p.muted, lines = 1)
                    }
                    T(formatRupees(e.amountPaise), weight = 600)
                    Spacer(Modifier.width(10.dp))
                    Chip("×", filled = false) {
                        undoable(repo, say, "Deleted ${formatRupees(e.amountPaise)}") { TrackOps.deleteEntry(it, e.id) }
                    }
                }
            }
            Gap(10)
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun CardFormSheet(kind: String, edit: Card?, close: () -> Unit, say: (String) -> Unit) {
    val ctx = LocalContext.current
    val repo = ctx.repo
    val p = LocalP.current
    val notifyAsk = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { }
    val bal = edit as? BalanceCard
    val pass = edit as? PassCard
    val pay = edit as? PayCard
    val today = LocalDate.now()

    var name by remember { mutableStateOf(tfv(edit?.name ?: if (kind == "balance") "Metro" else "")) }
    // Balance: editing shows the balance now; saving shifts the opening amount so the log stays untouched.
    val current = bal?.let { dev.local.vault.track.TrackMath.balance(it, repo.track.entries) }
    var amount by remember {
        mutableStateOf(tfv((current ?: pass?.amountPaise ?: pay?.amountPaise)?.let(::amountText) ?: ""))
    }
    var fares by remember { mutableStateOf(bal?.faresPaise ?: listOf(4000L, 6000L)) }
    var fare by remember { mutableStateOf(TextFieldValue("")) }
    var askAt by remember { mutableStateOf(bal?.askAt ?: LocalTime.of(21, 0)) }
    var askDays by remember { mutableStateOf(bal?.askDays ?: Json.WEEKDAYS) }
    var notify by remember { mutableStateOf(edit?.notify ?: true) }
    var date by remember { mutableStateOf(pass?.validTill ?: pay?.due ?: today.plusMonths(1)) }
    var repeats by remember { mutableStateOf(pass?.repeats ?: pay?.repeats ?: (kind == "pass")) }
    var confirmDelete by remember { mutableStateOf(false) }

    // A Balance card may sit at zero or below (rides logged before a recharge).
    val paise = if (kind == "balance") amount.text.trim().let { if (it.isEmpty()) 0L else it.toBigDecimalOrNull()?.movePointRight(2)?.toLong() }
    else paiseOf(amount.text)
    val ok = name.text.isNotBlank() && paise != null && (kind != "balance" || fares.isNotEmpty())

    Title(
        when (kind) { "balance" -> if (edit == null) "Balance card" else name.text; "pass" -> "Pass"; else -> "Pay" },
        when (kind) { "balance" -> "Asks your fare once a day."; "pass" -> "Ends on a date, renewed when you pay."; else -> "Someone or a bill, by a date." },
    )
    Column(Modifier.heightIn(max = 560.dp).verticalScroll(rememberScrollState())) {
        Field(name, { name = it }, if (kind == "pay") "Who or what" else "Name")
        Gap(12)
        T(when (kind) { "balance" -> "Balance now"; "pass" -> "Costs"; else -> "Amount" }, size = 14.sp, color = p.muted)
        AmountField(amount, { amount = it }, signed = kind == "balance")
        Gap(12)
        when (kind) {
            "balance" -> {
                T("Fare buttons in the daily ask (up to 2)", size = 14.sp, color = p.muted)
                Gap(6)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    fares.forEach { f -> Chip("₹${amountText(f)}  ×") { fares = fares - f } }
                    if (fares.size < 2) {
                        Field(fare, { fare = it }, "Fare", Modifier.width(110.dp), numeric = true)
                        Chip("+ fare", filled = false) {
                            paiseOf(fare.text)?.let { f -> if (f !in fares) fares = (fares + f).sorted() }
                            fare = TextFieldValue("")
                        }
                    }
                }
                Gap(12)
                Row2 {
                    T("Ask at", Modifier.weight(1f), size = 14.sp, color = p.muted)
                    Chip("%02d:%02d".format(askAt.hour, askAt.minute)) {
                        TimePickerDialog(ctx, { _, h, m -> askAt = LocalTime.of(h, m) }, askAt.hour, askAt.minute, true).show()
                    }
                }
                Gap(8)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    DayOfWeek.entries.forEach { d ->
                        Chip(d.getDisplayName(DateStyle.SHORT, Locale.ENGLISH), filled = d in askDays) {
                            askDays = if (d in askDays) askDays - d else askDays + d
                        }
                    }
                }
                Gap(8)
                Row2 {
                    T("Daily ask", Modifier.weight(1f), size = 14.sp, color = p.muted)
                    Chip(if (notify) "On" else "Off", filled = notify) { notify = !notify }
                }
            }
            else -> {
                Row2 {
                    T(if (kind == "pass") "Valid till" else "Due", Modifier.weight(1f), size = 14.sp, color = p.muted)
                    Chip(dayLabel(date)) { pickDate(ctx, date) { date = it } }
                }
                Gap(8)
                Row2 {
                    T(if (kind == "pass") "Renews monthly" else "Repeats monthly", Modifier.weight(1f), size = 14.sp, color = p.muted)
                    Chip(if (repeats) "Yes" else "No", filled = repeats) { repeats = !repeats }
                }
                Gap(8)
                Row2 {
                    T("Reminders", Modifier.weight(1f), size = 14.sp, color = p.muted)
                    Chip(if (notify) "On" else "Off", filled = notify) { notify = !notify }
                }
            }
        }
    }
    Gap(16)
    Button(if (edit == null) "Add card" else "Save", Modifier.fillMaxWidth(), enabled = ok) {
        val id = edit?.id ?: UUID.randomUUID().toString()
        val created = edit?.created ?: System.currentTimeMillis()
        val n = name.text.trim()
        val a = paise!!
        val card: Card = when (kind) {
            "balance" -> BalanceCard(id, n, created, (bal?.openingPaise ?: 0L) + a - (current ?: 0L), fares, askAt, askDays, bal?.lowRides ?: 2, notify)
            "pass" -> PassCard(id, n, created, a, date, repeats, pass?.remindDays ?: 3, notify)
            else -> PayCard(id, n, created, a, date, repeats, done = pay?.done == true && date == pay.due, notify = notify)
        }
        val first = repo.track.cards.isEmpty()
        repo.editTrack { TrackOps.upsertCard(it, card) }
        Reminders.schedule(ctx)
        if (first && Build.VERSION.SDK_INT >= 33 && ctx.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            notifyAsk.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
        say(if (edit == null) "Added $n" else "Saved")
        close()
    }
    if (edit != null) {
        Gap(8)
        if (confirmDelete) {
            T("Delete ${edit.name}? Its past spending stays in your totals.", size = 14.sp, color = p.red)
            Gap(8)
        }
        Button(if (confirmDelete) "Delete" else "Delete card", Modifier.fillMaxWidth(), danger = confirmDelete, quiet = !confirmDelete) {
            if (confirmDelete) {
                repo.editTrack { TrackOps.deleteCard(it, edit.id) }
                Reminders.schedule(ctx)
                say("Deleted ${edit.name}")
                close()
            } else confirmDelete = true
        }
    }
}
