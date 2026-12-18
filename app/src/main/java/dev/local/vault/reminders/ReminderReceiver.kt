package dev.local.vault.reminders

import android.app.NotificationManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import dev.local.vault.repo
import dev.local.vault.track.TrackMath
import dev.local.vault.track.TrackOps
import java.time.LocalDate
import java.time.LocalTime
import java.time.YearMonth

/** Daily tick, re-arming after boot, update or clock changes, and the notification's "Mark paid" action. */
class ReminderReceiver : BroadcastReceiver() {
    override fun onReceive(ctx: Context, intent: Intent) {
        when (intent.action) {
            Reminders.ACTION_TICK -> {
                // Re-arm first, so a failure below can never stop tomorrow's reminder.
                Reminders.schedule(ctx)
                ctx.repo.reloadTrack()
                Reminders.runDaily(ctx, TrackMath.loans(ctx.repo.track))
            }
            Reminders.ACTION_PAID -> {
                val id = intent.getStringExtra("id") ?: return
                val month = intent.getStringExtra("month")?.let(YearMonth::parse) ?: return
                ctx.repo.editTrack { TrackOps.markLoanPaid(it, id, month, LocalDate.now()) }
                ctx.getSystemService(NotificationManager::class.java).cancel((id + month).hashCode())
            }
            else -> {
                Reminders.schedule(ctx)
                // Phone was off or the clock jumped past 09:00: send today's reminders now if none went out yet.
                val today = LocalDate.now()
                val sent = ctx.repo.meta.getString("lastReminderDay", null)
                if (LocalTime.now().hour >= 9 && sent != today.toString()) Reminders.runDaily(ctx, TrackMath.loans(ctx.repo.track), today)
            }
        }
    }
}
