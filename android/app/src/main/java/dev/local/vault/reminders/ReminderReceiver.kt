package dev.local.vault.reminders

import android.app.NotificationManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import dev.local.vault.data.BalanceCard
import dev.local.vault.repo
import dev.local.vault.track.TrackMath
import dev.local.vault.track.TrackOps
import java.time.LocalDate
import java.time.LocalTime
import java.time.YearMonth

/**
 * The single alarm, re-arming after boot, update or clock changes, and the notification buttons.
 * Track data is readable while locked, so every button works without unlocking.
 */
class ReminderReceiver : BroadcastReceiver() {
    override fun onReceive(ctx: Context, intent: Intent) {
        val repo = ctx.repo
        val nm = ctx.getSystemService(NotificationManager::class.java)
        when (intent.action) {
            Reminders.ACTION_PAID -> {
                val id = intent.getStringExtra("id") ?: return
                val month = intent.getStringExtra("month")?.let(YearMonth::parse) ?: return
                repo.editTrack { TrackOps.markLoanPaid(it, id, month, LocalDate.now()) }
                nm.cancel((id + month).hashCode())
            }
            Reminders.ACTION_SETTLE -> {
                val id = intent.getStringExtra("id") ?: return
                val due = intent.getStringExtra("due")?.let(LocalDate::parse)
                repo.editTrack { TrackOps.settlePay(it, id, LocalDate.now(), expectedDue = due) }
                nm.cancel(id.hashCode())
            }
            Reminders.ACTION_RIDE -> {
                val id = intent.getStringExtra("id") ?: return
                val amount = intent.getLongExtra("amount", 0)
                if (amount <= 0) { nm.cancel(Reminders.askId(id)); return }
                val card = repo.track.cards.firstOrNull { it.id == id } as? BalanceCard
                val short = card != null && TrackMath.balance(card, repo.track.entries) < amount
                repo.editTrack { TrackOps.logRide(it, id, amount, LocalDate.now()) }
                card?.let { Reminders.confirmRide(ctx, it, amount, repo.track, short) }
            }
            else -> {
                // The tick, or boot / update / clock change. Re-arm first, so a failure below can never stop the next one.
                Reminders.schedule(ctx)
                val today = LocalDate.now()
                if (LocalTime.now().hour >= 9 && repo.meta.getString("lastReminderDay", null) != today.toString()) Reminders.runDaily(ctx, repo.track, today)
                Reminders.postAsks(ctx, repo.track)
                Reminders.schedule(ctx)
            }
        }
    }
}
