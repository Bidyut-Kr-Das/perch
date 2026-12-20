package dev.local.vault.backup

import android.content.Context
import android.net.Uri
import android.os.Handler
import android.os.Looper
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import dev.local.vault.repo

/**
 * The backup file lives wherever the user picked with the system file picker (their Google Drive).
 * The Drive app uploads it, so this app needs no network access.
 */
object Backup {
    private val main = Handler(Looper.getMainLooper())
    private const val DAY = 24 * 60 * 60 * 1000L
    private var pending: Runnable? = null

    /** Bumped after every backup attempt so the UI re-reads the status. */
    var version by mutableIntStateOf(0)
        private set

    /** Write about 10 s after the last change, or when the last backup is more than a day old. */
    fun schedule(ctx: Context) {
        pending?.let(main::removeCallbacks)
        pending = Runnable { Thread { runAuto(ctx.applicationContext) }.start() }.also { main.postDelayed(it, 10_000) }
    }

    private fun runAuto(ctx: Context) {
        val m = ctx.repo.meta
        val uri = m.getString("backupUri", null)?.let(Uri::parse) ?: return
        // Locked (e.g. the screen went off): stay dirty and try again after the next unlock, without an error.
        if (ctx.repo.unlocked == null) return
        val stale = System.currentTimeMillis() - m.getLong("lastBackup", 0) > DAY
        if (m.getBoolean("backupDirty", false) || stale) backupNow(ctx, uri)
    }

    /** Returns false while locked or when the location cannot be written (for example, permission was revoked). */
    fun backupNow(ctx: Context, uri: Uri): Boolean {
        val bytes = ctx.repo.backupBytes() ?: return false
        // shortcut: "wt" truncates before writing, so a failure midway can damage the previous backup.
        // The read-back below at least reports it; keeping two rotating files needs folder access (upgrade then).
        val ok = try {
            ctx.contentResolver.openOutputStream(uri, "wt")?.use { it.write(bytes) } != null &&
                read(ctx, uri)?.contentEquals(bytes) == true
        } catch (e: Exception) {
            false
        }
        ctx.repo.meta.edit().apply {
            if (ok) putLong("lastBackup", System.currentTimeMillis()).putBoolean("backupDirty", false).remove("backupError")
            else putString("backupError", "Could not write the backup file. Choose the location again.")
        }.apply()
        main.post { version++ }
        return ok
    }

    /** Null if unreadable or implausibly large (a vault of a few thousand logins is well under 2 MB). */
    fun read(ctx: Context, uri: Uri): ByteArray? = try {
        ctx.contentResolver.openInputStream(uri)?.use { s ->
            val out = java.io.ByteArrayOutputStream()
            val buf = ByteArray(64 * 1024)
            while (true) {
                val n = s.read(buf)
                if (n < 0) break
                out.write(buf, 0, n)
                if (out.size() > MAX) return null
            }
            out.toByteArray()
        }
    } catch (e: Exception) {
        null
    }

    private const val MAX = 20 * 1024 * 1024
}
