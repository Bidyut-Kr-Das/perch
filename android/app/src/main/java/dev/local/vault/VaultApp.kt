package dev.local.vault

import android.app.Activity
import android.app.Application
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import dev.local.vault.backup.Backup
import dev.local.vault.data.VaultRepo
import dev.local.vault.library.LibraryRepo
import dev.local.vault.reminders.Reminders

/** Holds the one [VaultRepo] shared by the app, the autofill service and the reminder receiver, and auto-locks it. */
class VaultApp : Application() {
    val repo by lazy { VaultRepo(this) }
    val library by lazy { LibraryRepo(this) }
    private val main = Handler(Looper.getMainLooper())
    private val lockNow = Runnable { repo.lock() }
    private var started = 0

    override fun onCreate() {
        super.onCreate()
        repo.onChanged = { Backup.schedule(this) }
        Reminders.schedule(this)

        // Lock as soon as the screen turns off.
        registerReceiver(object : BroadcastReceiver() {
            override fun onReceive(c: Context, i: Intent) = repo.lock()
        }, IntentFilter(Intent.ACTION_SCREEN_OFF))

        // Lock after the configured time with no app screen in the foreground (default 60 s).
        registerActivityLifecycleCallbacks(object : ActivityLifecycleCallbacks {
            override fun onActivityStarted(a: Activity) { started++; main.removeCallbacks(lockNow) }
            override fun onActivityStopped(a: Activity) {
                if (--started == 0) main.postDelayed(lockNow, autoLockMs())
            }
            override fun onActivityCreated(a: Activity, b: Bundle?) {}
            override fun onActivityResumed(a: Activity) {}
            override fun onActivityPaused(a: Activity) {}
            override fun onActivitySaveInstanceState(a: Activity, b: Bundle) {}
            override fun onActivityDestroyed(a: Activity) {}
        })
    }

    fun autoLockMs() = repo.meta.getInt("autoLockSec", 60) * 1000L

    /** The autofill service unlocks without an activity in front for long, so it re-arms the timer itself. */
    fun scheduleLock() {
        if (started == 0) { main.removeCallbacks(lockNow); main.postDelayed(lockNow, autoLockMs()) }
    }
}

val Context.library get() = (applicationContext as VaultApp).library
val Context.repo get() = (applicationContext as VaultApp).repo
