package dev.local.vault.crypto

import android.os.Build
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyPermanentlyInvalidatedException
import android.security.keystore.KeyProperties
import android.security.keystore.StrongBoxUnavailableException
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * Two hardware-backed keys that never leave the secure hardware:
 * - bio: needs a fresh strong-biometric match for every use, and dies when a new fingerprint is enrolled.
 *   It wraps the vault key for everyday unlock.
 * - loans: no user auth, so reminders and "Mark paid" work while locked. Loans are readable on an unlocked phone by design.
 */
object Keystore {
    private const val BIO = "vault_bio_v1"
    private const val LOANS = "vault_loans_v1"
    private const val TRANSFORM = "AES/GCM/NoPadding"

    private fun store() = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }

    private fun generate(alias: String, userAuth: Boolean): SecretKey {
        fun spec(strongBox: Boolean) = KeyGenParameterSpec.Builder(alias, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setKeySize(256)
            .setIsStrongBoxBacked(strongBox)
            .apply {
                if (userAuth) {
                    setUserAuthenticationRequired(true)
                    setInvalidatedByBiometricEnrollment(true)
                    if (Build.VERSION.SDK_INT >= 30) setUserAuthenticationParameters(0, KeyProperties.AUTH_BIOMETRIC_STRONG)
                }
            }
            .build()
        val gen = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        return try {
            gen.init(spec(strongBox = true)); gen.generateKey()
        } catch (e: StrongBoxUnavailableException) {
            gen.init(spec(strongBox = false)); gen.generateKey()
        }
    }

    /** A cipher for wrapping the vault key under a brand-new biometric key. Must be unlocked by BiometricPrompt. */
    fun bioCipherForEncrypt(): Cipher {
        deleteBio()
        return Cipher.getInstance(TRANSFORM).apply { init(Cipher.ENCRYPT_MODE, generate(BIO, userAuth = true)) }
    }

    /** Null when there is no biometric key or a new fingerprint invalidated it; the user then needs the master password. */
    fun bioCipherForDecrypt(iv: ByteArray): Cipher? {
        val key = store().getKey(BIO, null) as? SecretKey ?: return null
        return try {
            Cipher.getInstance(TRANSFORM).apply { init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(128, iv)) }
        } catch (e: KeyPermanentlyInvalidatedException) {
            deleteBio(); null
        }
    }

    fun deleteBio() {
        store().deleteEntry(BIO)
    }

    private fun loansKey(): SecretKey = store().getKey(LOANS, null) as? SecretKey ?: generate(LOANS, userAuth = false)

    /** iv(12) || ciphertext+tag, under the loans key. */
    fun sealLoans(plain: ByteArray): ByteArray {
        val c = Cipher.getInstance(TRANSFORM).apply { init(Cipher.ENCRYPT_MODE, loansKey()) }
        return c.iv + c.doFinal(plain)
    }

    fun openLoans(sealed: ByteArray): ByteArray {
        val c = Cipher.getInstance(TRANSFORM).apply { init(Cipher.DECRYPT_MODE, loansKey(), GCMParameterSpec(128, sealed, 0, 12)) }
        return c.doFinal(sealed, 12, sealed.size - 12)
    }
}
