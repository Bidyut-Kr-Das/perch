package dev.local.vault.crypto

import java.security.SecureRandom

object PasswordGen {
    private const val LOWER = "abcdefghijkmnopqrstuvwxyz"
    private const val UPPER = "ABCDEFGHJKLMNPQRSTUVWXYZ"
    private const val DIGITS = "23456789"
    const val SYMBOLS = "!@#\$%^&*-_=+?"
    private val rng = SecureRandom()

    /** One of each class, the rest from all classes, then shuffled. Look-alike characters (l, I, O, 0, 1) are left out. */
    fun generate(length: Int = 20): String {
        require(length >= 8)
        val all = LOWER + UPPER + DIGITS + SYMBOLS
        val chars = mutableListOf(pick(LOWER), pick(UPPER), pick(DIGITS), pick(SYMBOLS))
        repeat(length - 4) { chars += pick(all) }
        chars.shuffle(rng)
        return chars.joinToString("")
    }

    private fun pick(s: String) = s[rng.nextInt(s.length)]
}
