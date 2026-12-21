package dev.local.vault.data

import android.content.Context
import android.os.SystemClock
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import dev.local.vault.crypto.Argon2Params
import dev.local.vault.crypto.Kdf
import dev.local.vault.crypto.Keystore
import dev.local.vault.crypto.RecoveryCode
import java.io.File
import dev.local.vault.track.TrackMath
import javax.crypto.Cipher
import kotlin.math.min

sealed interface VaultState {
    data object NotSetUp : VaultState
    data object Locked : VaultState
    data class Unlocked(val data: VaultData) : VaultState
}

/**
 * The single owner of vault and track data. Blocking calls (Argon2 takes about a second): call them off the main thread.
 * Passwords exist in memory only while unlocked; [lock] drops them and zero-fills the vault key.
 */
class VaultRepo(private val ctx: Context) {
    private val vaultFile = File(ctx.filesDir, "vault.bin")
    private val loansFile = File(ctx.filesDir, "loans.bin")
    private val trackFile = File(ctx.filesDir, "track.bin")
    private val bioFile = File(ctx.filesDir, "bio.bin")
    val meta = ctx.getSharedPreferences("meta", Context.MODE_PRIVATE)

    private var header: Header? = null
    // Declared before [track] so readTrack() can set it during construction. Read from disk, so it survives a restart:
    // a set-aside file means the vault copy must restore the data on the next unlock.
    private var trackUnreadable = badFiles().any { it.exists() }
    private var vk: ByteArray? = null

    var state: VaultState by mutableStateOf(if (vaultFile.exists()) VaultState.Locked else VaultState.NotSetUp)
        private set
    var track: TrackData by mutableStateOf(readTrack())
        private set

    /** Called after any change that the backup should pick up. Set by the app to schedule an automatic backup. */
    var onChanged: () -> Unit = {}

    val words: List<String> by lazy { ctx.assets.open("bip39-english.txt").bufferedReader().readLines() }

    fun isSetUp() = vaultFile.exists()
    fun hasBio() = bioFile.exists()
    val unlocked get() = state as? VaultState.Unlocked

    // ---------- setup and unlock ----------

    /** Creates the vault. Returns the 24 recovery words, shown once and never stored. */
    @Synchronized
    fun setUp(pw: CharArray): List<String> {
        val entropy = Kdf.random(32)
        val (h, key) = VaultFormat.create(pw, entropy, tuneParams())
        header = h; vk = key
        val data = VaultData(emptyList(), track)
        Files.writeAtomic(vaultFile, VaultFormat.write(h, key, data, System.currentTimeMillis()))
        state = VaultState.Unlocked(data)
        return RecoveryCode.encode(entropy, words).also { entropy.fill(0) }
    }

    /** Double the iterations above the floor while the doubled run would stay under about 500 ms. Memory stays at 64 MiB. */
    private fun tuneParams(): Argon2Params {
        var p = Argon2Params()
        val salt = Kdf.random(16)
        while (p.iterations < 12) {
            val t0 = SystemClock.elapsedRealtime()
            Kdf.argon2id("calibration".toByteArray(), salt, p)
            if (SystemClock.elapsedRealtime() - t0 >= 250) break
            p = p.copy(iterations = p.iterations * 2)
        }
        return p.copy(iterations = min(p.iterations, 12))
    }

    /** Replaces the recovery code (used when the first one was never seen, e.g. the app was closed on that screen). */
    @Synchronized
    fun newRecoveryCode(): List<String>? {
        val u = unlocked ?: return null
        val entropy = Kdf.random(32)
        header = VaultFormat.rewrapRecovery(header ?: return null, vk ?: return null, entropy)
        persistVault(u.data)
        return RecoveryCode.encode(entropy, words).also { entropy.fill(0) }
    }

    /** Re-authentication for sensitive changes while unlocked. Counts toward the wrong-password delay. */
    fun checkPassword(pw: CharArray): Boolean {
        if (failedAttemptsDelayMs() > 0) return false
        val h = header ?: return false
        val ok = VaultFormat.checkPassword(h, pw)
        if (!ok) meta.edit().putInt("failCount", meta.getInt("failCount", 0) + 1).putLong("failAt", System.currentTimeMillis()).apply()
        return ok
    }

    fun failedAttemptsDelayMs(): Long {
        val fails = meta.getInt("failCount", 0)
        if (fails < 5) return 0
        val wait = min(30_000L shl (fails - 5).coerceAtMost(7), 3_600_000L)
        return (meta.getLong("failAt", 0) + wait - System.currentTimeMillis()).coerceAtLeast(0)
    }

    @Synchronized
    fun unlockWithPassword(pw: CharArray): Boolean {
        if (failedAttemptsDelayMs() > 0) return false
        val file = Files.read(vaultFile) ?: return false
        return try {
            val h = VaultFormat.readHeader(file)
            val key = VaultFormat.unwrapWithPassword(h, pw)
            open(file, h, key)
            meta.edit().putInt("failCount", 0).apply()
            true
        } catch (e: VaultFormatException) {
            meta.edit().putInt("failCount", meta.getInt("failCount", 0) + 1).putLong("failAt", System.currentTimeMillis()).apply()
            false
        }
    }

    /** A cipher to hand to BiometricPrompt, or null if fingerprint unlock is unavailable and the password is needed. */
    fun bioUnlockCipher(): Cipher? {
        val b = Files.read(bioFile) ?: return null
        return Keystore.bioCipherForDecrypt(b.copyOf(12)).also { if (it == null) bioFile.delete() }
    }

    @Synchronized
    fun unlockWithBio(authenticated: Cipher): Boolean {
        val b = Files.read(bioFile) ?: return false
        val file = Files.read(vaultFile) ?: return false
        return try {
            val key = authenticated.doFinal(b, 12, b.size - 12)
            open(file, VaultFormat.readHeader(file), key)
            true
        } catch (e: Exception) {
            false
        }
    }

    /** Wraps the vault key under a biometric-bound key. The cipher comes from [Keystore.bioCipherForEncrypt] after BiometricPrompt. */
    @Synchronized
    fun enableBio(authenticated: Cipher) {
        val key = vk ?: return
        Files.writeAtomic(bioFile, authenticated.iv + authenticated.doFinal(key))
        meta.edit().putBoolean("bioWanted", true).apply()
    }

    fun disableBio() {
        bioFile.delete(); Keystore.deleteBio()
        meta.edit().putBoolean("bioWanted", false).apply()
    }

    private fun open(file: ByteArray, h: Header, key: ByteArray) {
        val (data, _) = VaultFormat.readBody(file, key)
        header = h; vk = key
        // track.bin is the source of truth; the vault copy only matters for backups and restores.
        // If track.bin could not be read, fall back to the copy inside the vault instead of losing it.
        if (trackUnreadable && data.track != TrackData.EMPTY) {
            Files.writeAtomic(trackFile, Keystore.sealLoans(Json.encodeTrack(data.track)))
            track = data.track
            keepBadFiles()
        }
        // Logins imported before titles were tidied on import keep their URL as title: tidy and save them once.
        val logins = data.logins.map { it.copy(title = niceTitle(it.title, it.apps)) }
        val opened = data.copy(logins = logins, track = track)
        // Also refresh the vault copy with changes made while locked (notification rides, Mark paid), so it never goes stale.
        if (logins != data.logins || track != data.track) persistVault(opened)
        state = VaultState.Unlocked(opened)
        onChanged()
    }

    @Synchronized
    fun lock() {
        vk?.fill(0); vk = null; header = null
        if (isSetUp()) state = VaultState.Locked
    }

    // ---------- logins ----------

    @Synchronized
    fun upsertLogin(l: Login) = editLogins { list -> list.filterNot { it.id == l.id } + l }

    @Synchronized
    fun deleteLogin(id: String) = editLogins { list -> list.filterNot { it.id == id } }

    @Synchronized
    fun importLogins(new: List<Login>): Int {
        var added = 0
        editLogins { list ->
            val have = list.map { Triple(it.title, it.username, it.password) }.toSet()
            list + new.map { it.copy(title = niceTitle(it.title, it.apps)) }.filter { Triple(it.title, it.username, it.password) !in have }.also { added = it.size }
        }
        return added
    }

    @Synchronized
    fun touchLogin(id: String) {
        val l = unlocked?.data?.logins?.firstOrNull { it.id == id } ?: return
        upsertLogin(l.copy(lastUsed = System.currentTimeMillis()))
    }

    private fun editLogins(f: (List<Login>) -> List<Login>) {
        val u = unlocked ?: return
        val data = u.data.copy(logins = f(u.data.logins), track = track)
        persistVault(data)
        state = VaultState.Unlocked(data)
    }

    private fun persistVault(data: VaultData) {
        val h = header ?: return
        val key = vk ?: return
        Files.writeAtomic(vaultFile, VaultFormat.write(h, key, data, System.currentTimeMillis()))
        markDirty()
    }

    private fun markDirty() {
        meta.edit().putBoolean("backupDirty", true).apply()
        onChanged()
    }

    /** This person's Library key, made on first use. Null while locked. */
    @Synchronized
    fun libraryKey(): String? {
        val u = unlocked ?: return null
        u.data.libraryKey?.let { return it }
        val data = u.data.copy(libraryKey = dev.local.vault.library.LibraryRepo.newKey(), track = track)
        persistVault(data)
        state = VaultState.Unlocked(data)
        return data.libraryKey
    }

    // ---------- track (works while locked) ----------

    /**
     * Never treats an unreadable file as "nothing tracked": it is kept as track.bin.bad and restored from the vault copy on unlock.
     * A first run after the update moves loans.bin into track.bin, and deletes loans.bin only once track.bin is written.
     */
    private fun readTrack(): TrackData = try {
        Files.read(trackFile)?.let { Json.decodeTrack(Keystore.openLoans(it)) }
            ?: Files.read(loansFile)?.let { old ->
                TrackMath.migrate(Json.decodeLoans(Keystore.openLoans(old))).also {
                    Files.writeAtomic(trackFile, Keystore.sealLoans(Json.encodeTrack(it)))
                    loansFile.delete()
                }
            }
            ?: TrackData.EMPTY
    } catch (e: Exception) {
        trackUnreadable = true
        if (trackFile.exists()) trackFile.renameTo(File(ctx.filesDir, "track.bin.bad"))
        else loansFile.renameTo(File(ctx.filesDir, "loans.bin.bad"))
        TrackData.EMPTY
    }

    /** Callers that offer Undo capture `val before = repo.track` first and undo with `editTrack { before }`. */
    @Synchronized
    fun editTrack(f: (TrackData) -> TrackData) {
        // track.bin was unreadable and the real data waits in the vault copy: writing now would replace it with a near-empty file.
        if (trackUnreadable && unlocked == null) return
        val new = f(track)
        Files.writeAtomic(trackFile, Keystore.sealLoans(Json.encodeTrack(new)))
        track = new
        unlocked?.let { u -> VaultState.Unlocked(u.data.copy(track = new)).also { persistVault(it.data); state = it } } ?: markDirty()
    }

    private fun badFiles() = listOf(File(ctx.filesDir, "track.bin.bad"), File(ctx.filesDir, "loans.bin.bad"))

    /** After a restore the set-aside files are kept under another name, never deleted, in case they are ever needed. */
    private fun keepBadFiles() {
        badFiles().filter { it.exists() }.forEach { it.renameTo(File(it.parentFile, it.name + ".kept-" + System.currentTimeMillis())) }
        trackUnreadable = false
    }

    // ---------- backup, restore, password ----------

    /** The full encrypted backup, or null while locked (the vault key is needed). */
    @Synchronized
    fun backupBytes(): ByteArray? {
        val u = unlocked ?: return null
        return VaultFormat.write(header ?: return null, vk ?: return null, u.data.copy(track = track), System.currentTimeMillis())
    }

    /** Replaces everything with the backup. With a recovery phrase, [newPw] becomes the master password. */
    @Synchronized
    fun restore(file: ByteArray, pw: CharArray?, recoveryPhrase: String?, newPw: CharArray?): Boolean = try {
        var h = VaultFormat.readHeader(file)
        val key = when {
            pw != null -> VaultFormat.unwrapWithPassword(h, pw)
            recoveryPhrase != null && newPw != null ->
                VaultFormat.unwrapWithRecovery(h, RecoveryCode.decode(recoveryPhrase, words)).also { h = VaultFormat.rewrapPassword(h, it, newPw) }
            else -> throw VaultFormatException("Nothing to unlock with")
        }
        // A backup from before the Library has no key: keep this phone's, or its books would be out of reach.
        val data = VaultFormat.readBody(file, key).first.let { it.copy(libraryKey = it.libraryKey ?: unlocked?.data?.libraryKey) }
        disableBio()
        Files.writeAtomic(vaultFile, VaultFormat.write(h, key, data, System.currentTimeMillis()))
        Files.writeAtomic(trackFile, Keystore.sealLoans(Json.encodeTrack(data.track)))
        loansFile.delete()
        track = data.track
        keepBadFiles()
        header = h; vk = key
        state = VaultState.Unlocked(data)
        markDirty()
        true
    } catch (e: Exception) {
        false
    }

    /** True when the fingerprint-unlocked cipher opens this vault's key: proof enough to set a new password without the old one. */
    fun checkBio(authenticated: Cipher): Boolean {
        val b = Files.read(bioFile) ?: return false
        val key = vk ?: return false
        return try {
            java.security.MessageDigest.isEqual(authenticated.doFinal(b, 12, b.size - 12), key)
        } catch (e: Exception) {
            false
        }
    }

    /** Only while unlocked, after [checkPassword]. The recovery code keeps working. */
    @Synchronized
    fun changePassword(newPw: CharArray): Boolean {
        val u = unlocked ?: return false
        header = VaultFormat.rewrapPassword(header ?: return false, vk ?: return false, newPw)
        persistVault(u.data)
        return true
    }
}

object Files {
    fun writeAtomic(f: File, bytes: ByteArray) {
        val tmp = File(f.parentFile, f.name + ".tmp")
        tmp.outputStream().use { it.write(bytes); it.fd.sync() }
        if (!tmp.renameTo(f)) {
            f.delete()
            check(tmp.renameTo(f)) { "Could not save ${f.name}" }
        }
    }

    fun read(f: File): ByteArray? = if (f.exists()) f.readBytes() else null
}
