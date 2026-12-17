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
import dev.local.vault.data.Loan
import dev.local.vault.loans.LoanMath
import dev.local.vault.ui.formatRupees
import java.time.LocalDate
import java.time.LocalTime
import java.time.YearMonth
import java.time.ZoneId
import java.time.ZonedDateTime
import java.time.temporal.ChronoUnit

object Reminders {
    private const val CHANNEL = "emi"
    const val ACTION_TICK = "dev.local.vault.TICK"
    const val ACTION_PAID = "dev.local.vault.PAID"

    /**
     * Unpaid EMIs due in exactly 3 days or today, with the month and days left. Every unpaid month counts,
     * so one forgotten "Mark paid" never silences the following months.
     */
    fun dueNotices(loans: List<Loan>, today: LocalDate): List<Triple<Loan, YearMonth, Int>> = loans.flatMap { l ->
        LoanMath.unpaidMonths(l)
            .takeWhile { !LoanMath.dueDate(l, it).isAfter(today.plusDays(3)) }
            .mapNotNull { m ->
                val days = ChronoUnit.DAYS.between(today, LoanMath.dueDate(l, m)).toInt()
                if (days == 3 || days == 0) Triple(l, m, days) else null
            }.toList()
    }

    /** One inexact alarm at 09:00 the next morning; each tick schedules the following one. */
    fun schedule(ctx: Context) {
        val now = ZonedDateTime.now()
        var at = now.with(LocalTime.of(9, 0))
        if (!at.isAfter(now)) at = at.plusDays(1)
        val pi = PendingIntent.getBroadcast(
            ctx, 0, Intent(ctx, ReminderReceiver::class.java).setAction(ACTION_TICK), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        ctx.getSystemService(AlarmManager::class.java).setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at.toInstant().toEpochMilli(), pi)
    }

    fun runDaily(ctx: Context, loans: List<Loan>, today: LocalDate = LocalDate.now(ZoneId.systemDefault())) {
        if (Build.VERSION.SDK_INT >= 33 && ctx.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) return
        val nm = ctx.getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel(CHANNEL, "EMI reminders", NotificationManager.IMPORTANCE_DEFAULT))
        ctx.getSharedPreferences("meta", Context.MODE_PRIVATE).edit().putString("lastReminderDay", today.toString()).apply()
        for ((loan, month, days) in dueNotices(loans, today)) {
            val title = if (days == 0) "EMI due today" else "EMI due in 3 days"
            val open = PendingIntent.getActivity(ctx, 0, Intent(ctx, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
            val paid = PendingIntent.getBroadcast(
                ctx, (loan.id + month).hashCode(),
                Intent(ctx, ReminderReceiver::class.java).setAction(ACTION_PAID).putExtra("id", loan.id).putExtra("month", month.toString()),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
            )
            // The lock screen only ever sees the public version: no lender, no amount.
            val public = Notification.Builder(ctx, CHANNEL).setSmallIcon(R.drawable.ic_notify).setContentTitle(title).build()
            val n = Notification.Builder(ctx, CHANNEL)
                .setSmallIcon(R.drawable.ic_notify)
                .setContentTitle(title)
                .setContentText("${loan.lender} · ${formatRupees(loan.emiPaise)} on ${LoanMath.dueDate(loan, month).dayOfMonth} ${month.month.name.take(3).lowercase().replaceFirstChar(Char::uppercase)}")
                .setVisibility(Notification.VISIBILITY_PRIVATE)
                .setPublicVersion(public)
                .setContentIntent(open)
                .setAutoCancel(true)
                .addAction(Notification.Action.Builder(null, "Mark paid", paid).build())
                .build()
            nm.notify((loan.id + month).hashCode(), n)
        }
    }
}
