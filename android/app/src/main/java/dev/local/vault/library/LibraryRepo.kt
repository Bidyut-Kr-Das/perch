package dev.local.vault.library

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.util.Base64
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import dev.local.vault.BuildConfig
import dev.local.vault.crypto.Kdf
import dev.local.vault.crypto.Keystore
import dev.local.vault.data.Files
import dev.local.vault.net.Api
import dev.local.vault.net.Refused
import dev.local.vault.repo
import java.io.File
import java.io.IOException
import java.security.MessageDigest
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import org.json.JSONException

/**
 * The Library on this phone. Every change is applied and saved here first and shown at once; [sync] brings the
 * server up to date afterwards, in the background, and tries again until it worked.
 */
class LibraryRepo(private val ctx: Context) {
    private val file = File(ctx.filesDir, "library.bin")
    // Saving has its own thread, so a slow server never holds up a save.
    private val disk = Executors.newSingleThreadExecutor()
    private val net = Executors.newSingleThreadExecutor()
    private val syncQueued = AtomicBoolean()

    var data by mutableStateOf(read())
        private set

    /** False after the server could not be reached. */
    var online by mutableStateOf(true)
        private set

    init {
        ctx.getSystemService(ConnectivityManager::class.java).registerDefaultNetworkCallback(object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) = sync()
        })
    }

    // The server holds the real list, so an unreadable file only costs a reload.
    private fun read() = runCatching { Files.read(file)?.let { LibraryJson.decode(Keystore.openLoans(it)) } }.getOrNull() ?: LibraryData()

    fun edit(f: (LibraryData) -> LibraryData) {
        change(f)
        sync()
    }

    private fun change(f: (LibraryData) -> LibraryData) {
        synchronized(this) { data = f(data) }
        disk.execute { Files.writeAtomic(file, Keystore.sealLoans(LibraryJson.encode(data))) }
    }

    fun sync() {
        if (!syncQueued.compareAndSet(false, true)) return
        net.execute {
            syncQueued.set(false)
            online = try {
                api()?.let(::exchange)
                true
            } catch (e: IOException) {
                false
            } catch (e: JSONException) {
                false // some other server answered, like a Wi-Fi login page
            } catch (e: Refused) {
                true // reached, but it failed there; the next change or opening tries again
            }
        }
    }

    /** Looks a cover up right now. Throws [IOException] when that is not possible. Blocking. */
    fun identify(barcode: String?, blocks: List<Block>): Match = try {
        val api = api() ?: throw IOException("locked")
        withAccount(api) { api.identify(barcode, blocks) }
    } catch (e: Refused) {
        throw IOException(e)
    } catch (e: JSONException) {
        throw IOException(e)
    }

    /** Null while locked: the key lives in the vault, which is also how it gets into the backup. */
    private fun api(): Api? {
        val key = ctx.repo.libraryKey() ?: return null
        val owner = MessageDigest.getInstance("SHA-256").digest(key.toByteArray()).take(8).joinToString("") { "%02x".format(it) }
        // A restored backup can bring another key, and with it another Library.
        if (data.owner != owner) change { if (it.owner.isEmpty()) it.copy(owner = owner) else LibraryData(owner = owner) }
        return Api(BuildConfig.LIBRARY_API, key)
    }

    /** An unknown key is registered on the spot, on first use and also if the server ever starts over. */
    private fun <T> withAccount(api: Api, f: () -> T): T = try {
        f()
    } catch (e: Refused) {
        if (e.code != 401) throw e
        api.register()
        f()
    }

    private fun exchange(api: Api) {
        withAccount(api) { api.library() }
        for (id in data.deleted) {
            try { api.delete(id) } catch (e: Refused) { if (e.code != 404) throw e }
            change { it.copy(deleted = it.deleted - id) }
        }
        for (i in data.items.filter { it.dirty }) send(api, i)
        val server = api.library()
        change { it.merge(server) }
        // One at a time, oldest first. A scan stays until the reader confirms or removes it.
        for (s in data.scans.filter { it.match == null }.sortedBy { it.at }) {
            val m = api.identify(s.barcode, s.blocks)
            change { d -> d.copy(scans = d.scans.map { if (it.id == s.id) it.copy(match = m) else it }) }
        }
    }

    private fun send(api: Api, i: Item) {
        val id = i.id ?: api.add(i.book.id, i.status)
        try {
            api.update(id, i)
            change { it.sent(i, id) }
        } catch (e: Refused) {
            when (e.code) {
                404 -> change { d -> d.update(i.book.id) { it.copy(id = null) } } // deleted there; the next round adds it again
                400 -> change { it.sent(i, id) } // it will never be accepted, so do not send it forever
                else -> throw e
            }
        }
    }

    companion object {
        fun newKey(): String = Base64.encodeToString(Kdf.random(32), Base64.URL_SAFE or Base64.NO_PADDING or Base64.NO_WRAP)
    }
}
