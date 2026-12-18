package dev.local.vault.ui

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.local.vault.data.Loan
import dev.local.vault.data.LoanKind
import dev.local.vault.loans.Draft
import dev.local.vault.loans.Lenders
import dev.local.vault.loans.LoanMath
import dev.local.vault.loans.LoanParser
import dev.local.vault.loans.Slot
import dev.local.vault.repo
import java.time.LocalDate
import java.time.YearMonth
import java.util.UUID

fun ordinal(n: Int) = "$n" + when { n in 11..13 -> "th"; n % 10 == 1 -> "st"; n % 10 == 2 -> "nd"; n % 10 == 3 -> "rd"; else -> "th" }

@Composable
fun LoansScreen(sheet: (SheetKind) -> Unit) {
    val repo = LocalContext.current.repo
    val p = LocalP.current
    val today = LocalDate.now()
    val loans = dev.local.vault.track.TrackMath.loans(repo.track).sortedBy { LoanMath.nextDue(it, today) ?: LocalDate.MAX }
    Column(
        Modifier.fillMaxSize().statusBarsPadding().verticalScroll(rememberScrollState()).padding(horizontal = 14.dp).padding(top = 10.dp, bottom = 110.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 6.dp), verticalAlignment = Alignment.Bottom) {
            T("Loans", size = 30.sp, weight = 700)
            Spacer(Modifier.weight(1f))
            T("${loans.size} active", size = 15.sp, color = p.muted)
        }
        if (loans.isEmpty()) {
            Tile(Modifier.fillMaxWidth(), onClick = { sheet(SheetKind.LoanLine(null)) }) {
                T("No loans yet. Tap here or + and type one line.", color = p.muted)
            }
        }
        loans.forEach { l -> LoanTile(l, today) { sheet(SheetKind.LoanLine(l)) } }
    }
}

@Composable
private fun LoanTile(l: Loan, today: LocalDate, onClick: () -> Unit) {
    val p = LocalP.current
    val month = LoanMath.nextDueMonth(l)
    val left = LoanMath.emisLeft(l)
    val total = LoanMath.emisTotal(l).coerceAtLeast(1)
    Tile(Modifier.fillMaxWidth(), onClick = onClick) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Logo(lenderKeys(l.lender), l.lender, 40.dp)
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                T("${l.lender} ${kindWord(l)}", weight = 600, lines = 1)
                T("$left of $total left, ends ${monthShort(l.endMonth)} ${l.endMonth.year}", size = 14.sp, color = p.muted, lines = 1)
            }
            Num(compactRupees(l.emiPaise), 28.sp)
        }
        Gap(14)
        // One segment per tenth of the loan, filled as it gets paid off.
        Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            val done = ((total - left) * 10f / total).toInt()
            repeat(10) { i -> Box(Modifier.weight(1f).height(6.dp).clip(RoundedCornerShape(3.dp)).background(if (i < done) p.fg else p.raised)) }
        }
        Gap(12)
        val (text, red) = when {
            month == null -> "All EMIs paid" to false
            LoanMath.isOverdue(l, today) -> "Overdue since ${dayLabel(LoanMath.dueDate(l, month))}" to true
            else -> LoanMath.dueDate(l, month).let { d -> "Next ${dayLabel(d)}, ${relDays(d, today)}" to (d.toEpochDay() - today.toEpochDay() <= 3) }
        }
        T(text, size = 14.sp, color = if (red) p.red else p.muted, weight = if (red) 600 else 400)
    }
}

/** Rebuilds a typed line from parsed parts, so a loan can be edited the same way it was entered. */
fun lineFor(d: Draft): String = listOfNotNull(
    d.lender,
    d.kind?.name?.lowercase(),
    d.dueDay?.let { "on ${ordinal(it)}" },
    d.emiPaise?.let { (it / 100).toString() + if (it % 100 != 0L) ".%02d".format(it % 100) else "" },
    d.endMonth?.let { "till ${monthShort(it).lowercase()} ${it.year}" },
).joinToString(" ")

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun LoanLineSheet(edit: Loan?, close: () -> Unit, say: (String) -> Unit) {
    val ctx = LocalContext.current
    val repo = ctx.repo
    val p = LocalP.current
    val today = LocalDate.now()
    val start = edit?.let { lineFor(Draft(it.lender, it.kind, it.emiPaise, it.dueDay, it.endMonth)) + " " } ?: ""
    var line by remember { mutableStateOf(TextFieldValue(start, TextRange(start.length))) }
    var confirmDelete by remember { mutableStateOf(false) }
    val focus = remember { FocusRequester() }
    val notify = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { }
    LaunchedEffect(Unit) { runCatching { focus.requestFocus() } }

    val draft = LoanParser.parse(line.text, today)
    // Keyboard and hints follow finished words only, so the keyboard never flips in the middle of typing a number.
    val committed = if (line.text.isEmpty() || line.text.endsWith(" ")) line.text else line.text.substringBeforeLast(' ', "")
    val slot = if (draft.complete) null else LoanParser.nextSlot(LoanParser.parse(committed, today))

    fun set(t: String) { line = TextFieldValue(t, TextRange(t.length)) }
    fun append(word: String) = set(line.text.trimEnd().let { if (it.isEmpty()) "$word " else "$it $word " })

    T(if (edit == null) "New loan" else "Edit loan", size = 22.sp, weight = 700)
    Gap(4)
    T("Type it the way you would say it. Tap a part to change it.", size = 14.sp, color = p.muted)
    Gap(14)
    Field(line, { line = it }, "axis car 12450 on 5th till mar 2029", numeric = slot == Slot.DUE_DAY || slot == Slot.AMOUNT, focus = focus)
    Gap(12)

    // What has been understood so far, as chips. Tapping one removes it so it can be typed again.
    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        fun without(d: Draft) = set(lineFor(d) + " ")
        draft.lender?.let { Chip(it, onClick = { without(draft.copy(lender = null)) }) } ?: Chip("lender ?", filled = false)
        draft.kind?.let { k -> Chip(k.name.lowercase().replaceFirstChar(Char::uppercase), onClick = { without(draft.copy(kind = null)) }) }
        draft.dueDay?.let { Chip("${ordinal(it)} monthly", onClick = { without(draft.copy(dueDay = null)) }) } ?: Chip("due day ?", filled = false)
        draft.emiPaise?.let { Chip(formatRupees(it), onClick = { without(draft.copy(emiPaise = null)) }) } ?: Chip("EMI ?", filled = false)
        draft.endMonth?.let { Chip("ends ${monthShort(it)} ${it.year}", onClick = { without(draft.copy(endMonth = null)) }) } ?: Chip("ends ?", filled = false)
    }
    Gap(14)

    // The next thing to type, with tappable shortcuts.
    Box(Modifier.height(40.dp)) {
        when (slot) {
            Slot.LENDER -> {
                val prefix = committed.let { line.text.removePrefix(it) }.ifBlank { line.text }
                val s = LoanParser.lenderSuggestions(prefix.trim())
                if (s.isEmpty()) T("Start with the bank, like axis or hdfc", size = 14.sp, color = p.muted)
                else Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    s.forEach { name -> Chip(name, onClick = { set(Lenders.byName(name)!!.aliases.first() + " ") }) }
                }
            }
            Slot.KIND -> Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                listOf(LoanKind.CAR, LoanKind.HOME, LoanKind.PERSONAL, LoanKind.GOLD).forEach { k ->
                    Chip(k.name.lowercase(), filled = false, onClick = { append(k.name.lowercase()) })
                }
                Chip("skip", filled = false, onClick = { append("other") })
            }
            Slot.DUE_DAY -> T("Due every month on which day? Type the number.", size = 14.sp, color = p.muted)
            Slot.AMOUNT -> T("EMI amount, like 12450 or 12.4k", size = 14.sp, color = p.muted)
            Slot.END -> T("When does it end? Like mar 2029, or 18 left", size = 14.sp, color = p.muted)
            null -> if (draft.complete) {
                val l = toLoan(draft, edit)
                val next = LoanMath.nextDue(l, today)
                T("${LoanMath.emisLeft(l)} EMIs left" + (next?.let { ", next ${dayLabel(it)}, reminder ${dayLabel(it.minusDays(3))}" } ?: ""), size = 14.sp, color = p.muted)
            }
        }
    }
    Gap(14)
    Button(if (edit == null) "Add loan" else "Save", Modifier.fillMaxWidth(), enabled = draft.complete) {
        val l = toLoan(draft, edit)
        repo.editTrack { t ->
            val notify = (t.cards.firstOrNull { it.id == l.id } as? dev.local.vault.data.LoanCard)?.notify ?: true
            dev.local.vault.track.TrackOps.upsertCard(t, dev.local.vault.data.LoanCard(l.copy(paid = emptySet()), notify))
        }
        if (edit == null && Build.VERSION.SDK_INT >= 33 && ctx.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            notify.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
        say(if (edit == null) "Added ${l.lender}. Reminder 3 days before each EMI." else "Saved")
        close()
    }
    if (edit != null) {
        Gap(8)
        Button(if (confirmDelete) "Tap again to delete" else "Delete loan", Modifier.fillMaxWidth(), danger = confirmDelete, quiet = !confirmDelete) {
            if (confirmDelete) { repo.editTrack { dev.local.vault.track.TrackOps.deleteCard(it, edit.id) }; say("Deleted"); close() } else confirmDelete = true
        }
    }
}

private fun toLoan(d: Draft, edit: Loan?) = Loan(
    id = edit?.id ?: UUID.randomUUID().toString(),
    lender = d.lender!!,
    kind = d.kind ?: LoanKind.OTHER,
    emiPaise = d.emiPaise!!,
    dueDay = d.dueDay!!,
    endMonth = d.endMonth!!,
    paid = edit?.paid ?: emptySet<YearMonth>(),
    created = edit?.created ?: System.currentTimeMillis(),
)
