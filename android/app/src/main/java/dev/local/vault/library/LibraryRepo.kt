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
import java.net.SocketTimeoutException
import java.security.MessageDigest
import java.util.concurrent.Callable
import java.util.concurrent.ConcurrentHashMap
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
    private val finders = Executors.newFixedThreadPool(3)
    private val finding = ConcurrentHashMap.newKeySet<String>()

    var data by mutableStateOf(read())
        private set

    /** False after the server could not be reached. */
    var online by mutableStateOf(true)
        private set

    /** The server no longer knows this Library's key. Nothing is sent or replaced until it does; the books here stay. */
    var unknown by mutableStateOf(false)
        private set

    /** The server wants an access code, or did not accept the one it got. */
    var needsCode by mutableStateOf(false)
        private set

    fun useCode(typed: String) {
        needsCode = false
        edit { it.withCode(typed) }
    }

    init {
        ctx.getSystemService(ConnectivityManager::class.java).registerDefaultNetworkCallback(object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) = sync()
        })
    }

    // The server holds the list, but changes and scans it has not seen are only in this file: set it aside, never overwrite it.
    private fun read() = try {
        Files.read(file)?.let { LibraryJson.decode(Keystore.openLoans(it)) }
    } catch (e: Exception) {
        file.renameTo(File(ctx.filesDir, "library.bin.bad"))
        null
    } ?: LibraryData()

    fun edit(f: (LibraryData) -> LibraryData) {
        change(f)
        sync()
    }

    private fun change(f: (LibraryData) -> LibraryData) {
        synchronized(this) { data = f(data) }
        // A full disk must not crash the app; the next change saves everything again.
        disk.execute {
            runCatching { Files.writeAtomic(file, Keystore.sealLoans(LibraryJson.encode(data))) }
            // A photo goes when its scan does.
            val needed = synchronized(this) { data.scans }.map { photoFile(it.id) }
            ctx.filesDir.listFiles { f -> f.name.startsWith("scan.") && f !in needed }?.forEach { it.delete() }
        }
    }

    private fun photoFile(scanId: String) = File(ctx.filesDir, "scan.$scanId.bin")

    /** Keeps a scan until the server has looked it up and the reader has dealt with it. */
    fun queue(s: Scan, jpeg: ByteArray) {
        // Together, or a save by another thread in between would take the photo for a leftover.
        synchronized(this) {
            disk.execute { runCatching { Files.writeAtomic(photoFile(s.id), Keystore.sealLoans(jpeg)) } }
            change { it.copy(scans = it.scans + s) }
        }
        // At once, not behind the rest of a sync. When that fails, the sync finds out why and tries again.
        finders.execute { if (!find(s.id)) sync() }
    }

    /** False when it has to be tried again later. */
    private fun find(scanId: String): Boolean {
        if (!finding.add(scanId)) return true // somebody is on it
        try {
            val s = data.scans.firstOrNull { it.id == scanId && it.match == null } ?: return true
            val m = identify(s.barcode, s.blocks) { photo(scanId) }
            change { d -> d.copy(scans = d.scans.map { if (it.id == scanId) it.copy(match = m) else it }) }
            return true
        } catch (e: IOException) {
            return false
        } finally {
            finding.remove(scanId)
        }
    }

    /** Blocking, and on the disk thread: a photo that is still being saved is waited for. */
    fun photo(scanId: String): ByteArray? =
        disk.submit(Callable { runCatching { Files.read(photoFile(scanId))?.let(Keystore::openLoans) }.getOrNull() }).get()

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
                if (e.code == 403) needsCode = true
                true // reached, but it failed there; the next change or opening tries again
            }
        }
    }

    /** Looks a cover up right now. Throws [IOException] when that is not possible. Blocking. */
    fun identify(barcode: String?, blocks: List<Block>, photo: () -> ByteArray? = { null }): Match = try {
        val api = api() ?: throw IOException("locked")
        withAccount(api) { lookUp({ api.identify(barcode, blocks) }, photo, api::identifyPhoto) }
    } catch (e: Refused) {
        if (hopeless(e)) NOTHING else throw IOException(e)
    } catch (e: JSONException) {
        throw IOException(e)
    }

    /** Throws [IOException] when that is not possible. Blocking. */
    fun <T> ask(question: (Api) -> T): T = try {
        val api = api() ?: throw IOException("locked")
        withAccount(api) { question(api) }
    } catch (e: Refused) {
        throw IOException(e)
    } catch (e: JSONException) {
        throw IOException(e)
    }

    /** Goes into Google's sign-in token, which the server then takes only together with this Library's key. */
    fun signInNonce(): String? = ctx.repo.libraryKey()?.let { key -> MessageDigest.getInstance("SHA-256").digest(key.toByteArray()).joinToString("") { "%02x".format(it) } }

    /** Throws [IOException], [Refused] or [JSONException] when it did not work. Blocking. */
    fun signIn(idToken: String) {
        val api = api() ?: throw IOException("locked")
        val email = withAccount(api) { api.google(idToken) }
        edit { it.copy(google = email) } // and fetches the books that are on the account
    }

    /** The request itself is wrong, so asking again will not help. */
    private fun hopeless(e: Refused) = e.code in 400..499 && e.code !in setOf(401, 403, 429)

    /** Null while locked: the key lives in the vault, which is also how it gets into the backup. */
    private fun api(): Api? {
        val key = ctx.repo.libraryKey() ?: return null
        val owner = MessageDigest.getInstance("SHA-256").digest(key.toByteArray()).take(8).joinToString("") { "%02x".format(it) }
        // A restored backup can bring another key, and with it another Library.
        if (data.owner != owner) {
            // What was not sent yet belongs to the other Library: keep its file.
            if (data.owner.isNotEmpty()) runCatching { Files.writeAtomic(File(ctx.filesDir, "library.${data.owner}.bin"), Keystore.sealLoans(LibraryJson.encode(data))) }
            change { if (it.owner.isEmpty()) it.copy(owner = owner) else it.emptyFor(owner) }
        }
        return Api(BuildConfig.LIBRARY_API, key, data.code)
    }

    /** A new key is registered on first use. A key that had books there is not: the empty list it would get would wipe this one. */
    private fun <T> withAccount(api: Api, f: () -> T): T = try {
        f()
    } catch (e: Refused) {
        if (e.code != 401) throw e
        unknown = data.items.any { it.id != null }
        if (unknown) throw e
        api.register()
        f()
    }

    private fun exchange(api: Api) {
        withAccount(api) { api.library() }
        unknown = false
        needsCode = false
        // Each entry on its own: one the server chokes on must not hold up the others.
        for (id in data.deleted) each {
            if (id !in data.deleted) return@each // undone meanwhile
            try { api.delete(id) } catch (e: Refused) { if (e.code != 404) throw e }
            change { it.copy(deleted = it.deleted - id) }
        }
        for (i in data.items.filter { it.dirty }) each { send(api, i) }
        val server = api.library()
        change { it.merge(server) }
        // One at a time, oldest first. A scan stays until the reader confirms or removes it.
        for (s in data.scans.filter { it.match == null }.sortedBy { it.at }) find(s.id)
    }

    private fun each(f: () -> Unit) {
        try { f() } catch (e: Refused) { if (e.code == 401 || e.code == 403) throw e } catch (e: SocketTimeoutException) { }
    }

    private fun send(api: Api, local: Item) {
        var i = local
        val id = i.id ?: api.add(i.book.id, i.status).let { there ->
            // It can be there already, say after a restore: do not blank out what only the server knew.
            i = i.fill(there)
            change { d -> d.update(i.book.id) { it.fill(there) } }
            there.id!!
        }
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
        private val NOTHING = Match(-1, emptyList(), null, null)

        fun newKey(): String = Base64.encodeToString(Kdf.random(32), Base64.URL_SAFE or Base64.NO_PADDING or Base64.NO_WRAP)
    }
}
