package dev.local.vault.data

import dev.local.vault.crypto.Aead
import dev.local.vault.crypto.Argon2Params
import dev.local.vault.crypto.Kdf
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.nio.CharBuffer

class VaultFormatException(msg: String) : Exception(msg)

/** Everything needed to turn a password or recovery code into the vault key. Stored unencrypted. */
class Header(val params: Argon2Params, val salt: ByteArray, val pwWrap: ByteArray, val recWrap: ByteArray)

/**
 * File layout (all integers big-endian):
 * "VLT1" | version u8 | memKiB i32 | iterations i32 | parallelism i32 | salt 16B |
 * pwWrap len i32 + bytes | recWrap len i32 + bytes | changedAt i64 | body.
 * body = AES-GCM(vault key, JSON, aad = every byte before it), so any change to the header breaks the body too.
 */
object VaultFormat {
    private val MAGIC = "VLT1".toByteArray()
    private const val VERSION = 1
    private val PW_AAD = "vault-pw-v1".toByteArray()
    private val REC_AAD = "vault-rec-v1".toByteArray()

    fun create(pw: CharArray, recoveryEntropy: ByteArray, params: Argon2Params): Pair<Header, ByteArray> {
        val vk = Kdf.random(32)
        val salt = Kdf.random(16)
        val h = Header(params, salt, Aead.seal(pwKek(pw, salt, params), vk, PW_AAD), Aead.seal(recKek(recoveryEntropy), vk, REC_AAD))
        return h to vk
    }

    fun rewrapPassword(h: Header, vk: ByteArray, newPw: CharArray): Header {
        val salt = Kdf.random(16)
        return Header(h.params, salt, Aead.seal(pwKek(newPw, salt, h.params), vk, PW_AAD), h.recWrap)
    }

    /** A fresh recovery code for an existing vault; the old code stops working. */
    fun rewrapRecovery(h: Header, vk: ByteArray, entropy: ByteArray): Header =
        Header(h.params, h.salt, h.pwWrap, Aead.seal(recKek(entropy), vk, REC_AAD))

    /** True if [pw] opens this header. */
    fun checkPassword(h: Header, pw: CharArray): Boolean = unwrap { Aead.open(pwKek(pw, h.salt, h.params), h.pwWrap, PW_AAD) } != null

    fun unwrapWithPassword(h: Header, pw: CharArray): ByteArray =
        unwrap { Aead.open(pwKek(pw, h.salt, h.params), h.pwWrap, PW_AAD) } ?: throw VaultFormatException("Wrong password")

    fun unwrapWithRecovery(h: Header, entropy: ByteArray): ByteArray =
        unwrap { Aead.open(recKek(entropy), h.recWrap, REC_AAD) } ?: throw VaultFormatException("Wrong recovery code")

    fun write(h: Header, vk: ByteArray, data: VaultData, changedAt: Long): ByteArray {
        val head = headerBytes(h, changedAt)
        return head + Aead.seal(vk, Json.encode(data), head)
    }

    fun readHeader(file: ByteArray): Header = parse(file).first

    fun changedAt(file: ByteArray): Long = parse(file).third

    fun readBody(file: ByteArray, vk: ByteArray): Pair<VaultData, Long> {
        val (_, bodyAt, changedAt) = parse(file)
        val head = file.copyOf(bodyAt)
        val json = unwrap { Aead.open(vk, file.copyOfRange(bodyAt, file.size), head) }
            ?: throw VaultFormatException("Vault file is damaged or was changed")
        return try {
            Json.decode(json) to changedAt
        } catch (e: Exception) {
            throw VaultFormatException("Vault contents are unreadable")
        }
    }

    private fun headerBytes(h: Header, changedAt: Long): ByteArray {
        val bo = ByteArrayOutputStream()
        DataOutputStream(bo).apply {
            write(MAGIC); writeByte(VERSION)
            writeInt(h.params.memKiB); writeInt(h.params.iterations); writeInt(h.params.parallelism)
            write(h.salt)
            writeInt(h.pwWrap.size); write(h.pwWrap)
            writeInt(h.recWrap.size); write(h.recWrap)
            writeLong(changedAt)
        }
        return bo.toByteArray()
    }

    /** Returns the header, the offset where the body starts, and changedAt. */
    private fun parse(file: ByteArray): Triple<Header, Int, Long> = try {
        val inp = DataInputStream(file.inputStream())
        val magic = ByteArray(4).also(inp::readFully)
        if (!magic.contentEquals(MAGIC)) throw VaultFormatException("Not a vault file")
        if (inp.readUnsignedByte() != VERSION) throw VaultFormatException("Unsupported vault version")
        val p = Argon2Params(inp.readInt(), inp.readInt(), inp.readInt())
        // Reject parameters an attacker could plant to make unlocking hang or run out of memory.
        if (p.memKiB !in 8..262_144 || p.iterations !in 1..64 || p.parallelism !in 1..8) {
            throw VaultFormatException("Vault file has invalid key parameters")
        }
        val salt = ByteArray(16).also(inp::readFully)
        val pw = ByteArray(boundedLen(inp.readInt(), file.size)).also(inp::readFully)
        val rec = ByteArray(boundedLen(inp.readInt(), file.size)).also(inp::readFully)
        val changedAt = inp.readLong()
        val bodyAt = file.size - inp.available()
        Triple(Header(p, salt, pw, rec), bodyAt, changedAt)
    } catch (e: VaultFormatException) {
        throw e
    } catch (e: Exception) {
        throw VaultFormatException("Vault file is damaged")
    }

    private fun boundedLen(n: Int, max: Int): Int = if (n in 0..max) n else throw VaultFormatException("Vault file is damaged")

    private fun pwKek(pw: CharArray, salt: ByteArray, p: Argon2Params): ByteArray {
        val buf = Charsets.UTF_8.encode(CharBuffer.wrap(pw))
        val bytes = ByteArray(buf.remaining()).also(buf::get)
        buf.array().fill(0)
        return try { Kdf.argon2id(bytes, salt, p) } finally { bytes.fill(0) }
    }

    private fun recKek(entropy: ByteArray) = Kdf.hkdfSha256(entropy, "vault-recovery-v1")

    private inline fun unwrap(f: () -> ByteArray): ByteArray? = try { f() } catch (e: javax.crypto.AEADBadTagException) { null }
}
