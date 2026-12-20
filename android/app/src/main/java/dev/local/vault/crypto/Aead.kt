package dev.local.vault.crypto

import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

/** AES-256-GCM. Wire format: 12-byte random nonce, then ciphertext with the 16-byte tag appended. */
object Aead {
    private const val NONCE = 12
    private const val TAG_BITS = 128
    val EMPTY = ByteArray(0)

    fun seal(key: ByteArray, plain: ByteArray, aad: ByteArray = EMPTY): ByteArray {
        val nonce = Kdf.random(NONCE)
        val c = Cipher.getInstance("AES/GCM/NoPadding")
        c.init(Cipher.ENCRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(TAG_BITS, nonce))
        c.updateAAD(aad)
        return nonce + c.doFinal(plain)
    }

    /** Throws [javax.crypto.AEADBadTagException] if the key, data or aad do not match. */
    fun open(key: ByteArray, sealed: ByteArray, aad: ByteArray = EMPTY): ByteArray {
        if (sealed.size < NONCE + TAG_BITS / 8) throw javax.crypto.AEADBadTagException("too short")
        val c = Cipher.getInstance("AES/GCM/NoPadding")
        c.init(Cipher.DECRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(TAG_BITS, sealed, 0, NONCE))
        c.updateAAD(aad)
        return c.doFinal(sealed, NONCE, sealed.size - NONCE)
    }
}
