package dev.local.vault.reminders

import android.Manifest
import android.app.AlarmManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import dev.local.vault.MainActivity
import dev.local.vault.R
import dev.local.vault.data.BalanceCard
import dev.local.vault.data.LoanCard
import dev.local.vault.data.PassCard
import dev.local.vault.data.PayCard
import dev.local.vault.data.TrackData
import dev.local.vault.loans.LoanMath
import dev.local.vault.repo
import dev.local.vault.track.TrackMath
import dev.local.vault.ui.formatRupees
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.YearMonth
import java.time.ZoneId
import java.time.temporal.ChronoUnit

object Reminders {
    private const val CHANNEL = "emi"
    private const val ASK_CHANNEL = "ask"
    private val NINE: LocalTime = LocalTime.of(9, 0)
    const val ACTION_TICK = "dev.local.vault.TICK"
    const val ACTION_PAID = "dev.local.vault.PAID"
    const val ACTION_SETTLE = "dev.local.vault.SETTLE"
    const val ACTION_RIDE = "dev.local.vault.RIDE"
    /** Not a broadcast: a pass needs a new date, so its notification opens the app. */
    const val ACTION_OPEN = "open"

    /** [text] holds the name and amount, so it only ever shows in the private version. */
    data class Notice(val cardId: String, val title: String, val text: String, val action: String, val month: YearMonth?) {
        val notifyId get() = (cardId + (month ?: "")).hashCode()
    }

    /**
     * Reminders due today: loans and pays 3 days before and on the day, repeating passes [PassCard.remindDays] before and on the day.
     * Every unpaid loan month counts, so one forgotten "Mark paid" never silences the following months.
     */
    fun dueNotices(t: TrackData, today: LocalDate): List<Notice> = t.cards.filter { it.notify }.flatMap { c ->
        when (c) {
            is LoanCard -> {
                val l = TrackMath.loanOf(c, t.entries)
                LoanMath.unpaidMonths(l)
                    .takeWhile { !LoanMath.dueDate(l, it).isAfter(today.plusDays(3)) }
                    .mapNotNull { m ->
                        val due = LoanMath.dueDate(l, m)
                        when (ChronoUnit.DAYS.between(today, due)) {
                            0L -> "EMI due today"
                            3L -> "EMI due in 3 days"
                            else -> null
                        }?.let { Notice(c.id, it, "${l.lender} · ${formatRupees(l.emiPaise)} on ${day(due)}", ACTION_PAID, m) }
                    }.toList()
            }
            is PayCard -> listOfNotNull(
                if (c.done) null else when (ChronoUnit.DAYS.between(today, c.due)) {
                    0L -> "Payment due today"
                    3L -> "Payment due in 3 days"
                    else -> null
                }?.let { Notice(c.id, it, "${c.name} · ${formatRupees(c.amountPaise)} by ${day(c.due)}", ACTION_SETTLE, null) },
            )
            is PassCard -> listOfNotNull(
                if (!c.repeats) null else when (val d = ChronoUnit.DAYS.between(today, c.validTill)) {
                    0L -> "Pass ends today"
                    c.remindDays.toLong() -> "Pass ends in $d day" + if (d == 1L) "" else "s"
                    else -> null
                }?.let { Notice(c.id, it, "${c.name} · valid till ${day(c.validTill)}", ACTION_OPEN, null) },
            )
            is BalanceCard -> emptyList()
        }
    }

    private fun day(d: LocalDate) = "${d.dayOfMonth} ${d.month.name.take(3).lowercase().replaceFirstChar(Char::uppercase)}"

    private fun asks(t: TrackData) = t.cards.filterIsInstance<BalanceCard>().filter { it.notify && it.faresPaise.isNotEmpty() && it.askDays.isNotEmpty() }

    /** Balance cards whose ask time today has passed and that were not asked yet today. */
    fun asksDue(t: TrackData, now: LocalDateTime, lastAsk: (String) -> LocalDate?): List<BalanceCard> = asks(t).filter {
        now.dayOfWeek in it.askDays && !now.toLocalTime().isBefore(it.askAt) && lastAsk(it.id) != now.toLocalDate()
    }

    /** The earliest of the next 09:00 and every notifying Balance card's next ask. */
    fun nextAlarm(t: TrackData, now: LocalDateTime, lastAsk: (String) -> LocalDate?): LocalDateTime {
        val today = now.toLocalDate()
        val nine = today.atTime(NINE).let { if (it.isAfter(now)) it else it.plusDays(1) }
        val askTimes = asks(t).mapNotNull { c ->
            (0L..7L).asSequence().map { today.plusDays(it) }
                .filter { it.dayOfWeek in c.askDays && !(it == today && lastAsk(c.id) == today) }
                .map { it.atTime(c.askAt) }
                .firstOrNull { it.isAfter(now) }
        }
        return (askTimes + nine).min()
    }

    /** One inexact alarm; each firing handles everything due and arms the next one. */
    fun schedule(ctx: Context) {
        val at = nextAlarm(ctx.repo.track, LocalDateTime.now()) { lastAsk(ctx, it) }
        val pi = PendingIntent.getBroadcast(
            ctx, 0, Intent(ctx, ReminderReceiver::class.java).setAction(ACTION_TICK), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        ctx.getSystemService(AlarmManager::class.java)
            .setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at.atZone(ZoneId.systemDefault()).toInstant().toEpochMilli(), pi)
    }

    private fun meta(ctx: Context) = ctx.getSharedPreferences("meta", Context.MODE_PRIVATE)
    fun lastAsk(ctx: Context, id: String): LocalDate? = meta(ctx).getString("lastAsk_$id", null)?.let(LocalDate::parse)

    private fun allowed(ctx: Context) =
        Build.VERSION.SDK_INT < 33 || ctx.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED

    private fun manager(ctx: Context) = ctx.getSystemService(NotificationManager::class.java).apply {
        createNotificationChannel(NotificationChannel(CHANNEL, "Reminders", NotificationManager.IMPORTANCE_DEFAULT))
        createNotificationChannel(NotificationChannel(ASK_CHANNEL, "Daily fare questions", NotificationManager.IMPORTANCE_DEFAULT))
    }

    private fun broadcast(ctx: Context, code: Int, action: String, extras: Intent.() -> Unit) = PendingIntent.getBroadcast(
        ctx, code, Intent(ctx, ReminderReceiver::class.java).setAction(action).apply(extras),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )

    private fun openApp(ctx: Context) = PendingIntent.getActivity(ctx, 0, Intent(ctx, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)

    /** The lock screen only ever sees this: no name, no amount. */
    private fun public(ctx: Context, channel: String, title: String) =
        Notification.Builder(ctx, channel).setSmallIcon(R.drawable.ic_notify).setContentTitle(title).build()

    /** The 09:00 reminders, once a day. */
    fun runDaily(ctx: Context, t: TrackData, today: LocalDate = LocalDate.now(ZoneId.systemDefault())) {
        if (!allowed(ctx)) return
        val nm = manager(ctx)
        meta(ctx).edit().putString("lastReminderDay", today.toString()).apply()
        for (n in dueNotices(t, today)) {
            val action = when (n.action) {
                ACTION_PAID -> Notification.Action.Builder(null, "Mark paid", broadcast(ctx, n.notifyId, ACTION_PAID) {
                    putExtra("id", n.cardId); putExtra("month", n.month.toString())
                }).build()
                ACTION_SETTLE -> Notification.Action.Builder(null, "Mark paid", broadcast(ctx, n.notifyId, ACTION_SETTLE) {
                    putExtra("id", n.cardId)
                    (t.cards.firstOrNull { it.id == n.cardId } as? PayCard)?.let { putExtra("due", it.due.toString()) }
                }).build()
                else -> Notification.Action.Builder(null, "Renew", openApp(ctx)).build()
            }
            nm.notify(n.notifyId, Notification.Builder(ctx, CHANNEL)
                .setSmallIcon(R.drawable.ic_notify)
                .setContentTitle(n.title)
                .setContentText(n.text)
                .setVisibility(Notification.VISIBILITY_PRIVATE)
                .setPublicVersion(public(ctx, CHANNEL, n.title))
                .setContentIntent(openApp(ctx))
                .setAutoCancel(true)
                .addAction(action)
                .build())
        }
    }

    fun askId(cardId: String) = ("ask$cardId").hashCode()

    /** "Metro today?" with one button per fare plus "No ride". Android shows at most 3 buttons, so at most 2 fares. */
    fun postAsks(ctx: Context, t: TrackData, now: LocalDateTime = LocalDateTime.now()) {
        val due = asksDue(t, now) { lastAsk(ctx, it) }
        if (due.isEmpty()) return
        val edit = meta(ctx).edit()
        due.forEach { edit.putString("lastAsk_${it.id}", now.toLocalDate().toString()) }
        edit.apply()
        if (!allowed(ctx)) return
        val nm = manager(ctx)
        for (c in due) {
            val left = TrackMath.ridesLeft(c, t.entries)
            val balance = TrackMath.balance(c, t.entries)
            val b = Notification.Builder(ctx, ASK_CHANNEL)
                .setSmallIcon(R.drawable.ic_notify)
                .setContentTitle("${c.name} today?")
                .setContentText(formatRupees(balance) + " left" + if (left != null && TrackMath.isLow(c, t.entries)) ". Low: about $left ride" + (if (left == 1) "" else "s") + " left" else "")
                .setVisibility(Notification.VISIBILITY_PRIVATE)
                .setPublicVersion(public(ctx, ASK_CHANNEL, "A quick question"))
                .setContentIntent(openApp(ctx))
            c.faresPaise.take(2).forEachIndexed { i, fare ->
                b.addAction(Notification.Action.Builder(null, formatRupees(fare), broadcast(ctx, askId(c.id) + i + 1, ACTION_RIDE) {
                    putExtra("id", c.id); putExtra("amount", fare)
                }).build())
            }
            b.addAction(Notification.Action.Builder(null, "No ride", broadcast(ctx, askId(c.id), ACTION_RIDE) {
                putExtra("id", c.id); putExtra("amount", 0L)
            }).build())
            nm.notify(askId(c.id), b.build())
        }
    }

    /** Replaces the ask with a short confirmation that clears itself. */
    fun confirmRide(ctx: Context, c: BalanceCard, fare: Long, t: TrackData, short: Boolean = false) {
        if (!allowed(ctx)) return
        val left = formatRupees(TrackMath.balance(c, t.entries))
        val text = if (short) "Not enough balance for ${formatRupees(fare)}: $left left. Recharge first" else "${formatRupees(fare)} logged, $left left"
        manager(ctx).notify(askId(c.id), Notification.Builder(ctx, ASK_CHANNEL)
            .setSmallIcon(R.drawable.ic_notify)
            .setContentTitle(c.name)
            .setContentText(text)
            .setVisibility(Notification.VISIBILITY_PRIVATE)
            .setPublicVersion(public(ctx, ASK_CHANNEL, "Logged"))
            .setOnlyAlertOnce(true)
            .setTimeoutAfter(4000)
            .build())
    }
}
