package dev.local.vault.crypto

import java.security.MessageDigest

/** BIP39-style encoding of 32 bytes: 256 bits plus an 8-bit SHA-256 checksum, as 24 words of 11 bits. */
object RecoveryCode {
    fun encode(entropy32: ByteArray, words: List<String>): List<String> {
        require(entropy32.size == 32 && words.size == 2048)
        val bits = toBits(entropy32 + MessageDigest.getInstance("SHA-256").digest(entropy32)[0])
        return (0 until 24).map { w -> words[(0 until 11).fold(0) { acc, b -> acc shl 1 or bits[w * 11 + b] }] }
    }

    /** Accepts any case and whitespace. Throws [IllegalArgumentException] on an unknown word or a bad checksum. */
    fun decode(phrase: String, words: List<String>): ByteArray {
        val parts = phrase.trim().lowercase().split(Regex("\\s+"))
        require(parts.size == 24) { "Recovery code must be 24 words" }
        val index = words.withIndex().associate { it.value to it.index }
        val bits = parts.flatMap { w ->
            val i = requireNotNull(index[w]) { "Unknown word: $w" }
            (10 downTo 0).map { i shr it and 1 }
        }
        val bytes = ByteArray(33) { b -> (0 until 8).fold(0) { acc, k -> acc shl 1 or bits[b * 8 + k] }.toByte() }
        val entropy = bytes.copyOf(32)
        require(MessageDigest.getInstance("SHA-256").digest(entropy)[0] == bytes[32]) { "Recovery code checksum does not match" }
        return entropy
    }

    private fun toBits(b: ByteArray) = b.flatMap { byte -> (7 downTo 0).map { byte.toInt() shr it and 1 } }
}
