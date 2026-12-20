package dev.local.vault.crypto

import java.io.File
import javax.crypto.AEADBadTagException
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class CryptoTest {
    private val words = File("src/main/assets/bip39-english.txt").readLines()

    private fun hex(s: String) = s.chunked(2).map { it.toInt(16).toByte() }.toByteArray()

    @Test
    fun argon2idRfc9106Vector() {
        // RFC 9106 section 5.3 (Argon2id test vector).
        val out = Kdf.argon2id(
            password = ByteArray(32) { 1 },
            salt = ByteArray(16) { 2 },
            p = Argon2Params(memKiB = 32, iterations = 3, parallelism = 4),
            secret = ByteArray(8) { 3 },
            ad = ByteArray(12) { 4 },
        )
        assertArrayEquals(hex("0d640df58d78766c08c037a34a8b53c9d01ef0452d75b65eb52520e96b01e659"), out)
    }

    @Test
    fun hkdfRfc5869Case3() {
        // RFC 5869 A.3: no salt, no info.
        val okm = Kdf.hkdfSha256(ByteArray(22) { 0x0b }, info = "", outLen = 42)
        assertArrayEquals(
            hex("8da4e775a563c18f715f802a063c5a31b8a11f5c5ee1879ec3454e5f3c738d2d9d201395faa4b61a96c8"),
            okm,
        )
    }

    @Test
    fun aeadRoundTrip() {
        val key = Kdf.random(32)
        val sealed = Aead.seal(key, "secret".toByteArray(), "ad".toByteArray())
        assertEquals("secret", String(Aead.open(key, sealed, "ad".toByteArray())))
        assertEquals(12 + 6 + 16, sealed.size)
    }

    @Test
    fun aeadTamperFails() {
        val key = Kdf.random(32)
        val sealed = Aead.seal(key, "secret".toByteArray())
        for (i in sealed.indices) {
            val bad = sealed.copyOf().also { it[i] = (it[i].toInt() xor 1).toByte() }
            assertThrows(AEADBadTagException::class.java) { Aead.open(key, bad) }
        }
    }

    @Test
    fun aeadWrongAadFails() {
        val key = Kdf.random(32)
        val sealed = Aead.seal(key, "secret".toByteArray(), "a".toByteArray())
        assertThrows(AEADBadTagException::class.java) { Aead.open(key, sealed, "b".toByteArray()) }
    }

    @Test
    fun bip39KnownVector() {
        val phrase = RecoveryCode.encode(ByteArray(32), words)
        assertEquals(List(23) { "abandon" } + "art", phrase)
    }

    @Test
    fun recoveryRoundTrip() {
        val e = Kdf.random(32)
        val phrase = RecoveryCode.encode(e, words).joinToString(" ")
        assertArrayEquals(e, RecoveryCode.decode("  ${phrase.uppercase()} \n", words))
    }

    @Test
    fun recoveryBadChecksumFails() {
        val phrase = RecoveryCode.encode(ByteArray(32), words).toMutableList()
        phrase[23] = "abandon"
        assertThrows(IllegalArgumentException::class.java) { RecoveryCode.decode(phrase.joinToString(" "), words) }
        assertThrows(IllegalArgumentException::class.java) { RecoveryCode.decode("notaword ".repeat(24), words) }
    }
}
