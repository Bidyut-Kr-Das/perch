package dev.local.vault.crypto

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PasswordGenTest {
    @Test
    fun allClassesPresentAndLength() {
        repeat(200) {
            val p = PasswordGen.generate()
            assertEquals(20, p.length)
            assertTrue(p.any(Char::isLowerCase) && p.any(Char::isUpperCase) && p.any(Char::isDigit) && p.any { it in PasswordGen.SYMBOLS })
        }
        assertNotEquals(PasswordGen.generate(), PasswordGen.generate())
    }
}
