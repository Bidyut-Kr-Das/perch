package dev.local.vault.crypto

import java.security.SecureRandom
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec
import org.bouncycastle.crypto.generators.Argon2BytesGenerator
import org.bouncycastle.crypto.params.Argon2Parameters

/** Floor from the design: 64 MiB, 3 passes, 1 lane. Setup may raise iterations, never lower anything. */
data class Argon2Params(val memKiB: Int = 65536, val iterations: Int = 3, val parallelism: Int = 1)

object Kdf {
    private val rng = SecureRandom()

    fun random(n: Int): ByteArray = ByteArray(n).also(rng::nextBytes)

    fun argon2id(
        password: ByteArray,
        salt: ByteArray,
        p: Argon2Params,
        secret: ByteArray = Aead.EMPTY,
        ad: ByteArray = Aead.EMPTY,
        outLen: Int = 32,
    ): ByteArray {
        val params = Argon2Parameters.Builder(Argon2Parameters.ARGON2_id)
            .withVersion(Argon2Parameters.ARGON2_VERSION_13)
            .withMemoryAsKB(p.memKiB)
            .withIterations(p.iterations)
            .withParallelism(p.parallelism)
            .withSalt(salt)
            .withSecret(secret)
            .withAdditional(ad)
            .build()
        return ByteArray(outLen).also { Argon2BytesGenerator().apply { init(params) }.generateBytes(password, it) }
    }

    /** HKDF-SHA256 (RFC 5869) with an empty salt. Only used on already high-entropy input (the recovery code). */
    fun hkdfSha256(ikm: ByteArray, info: String, outLen: Int = 32): ByteArray {
        val mac = Mac.getInstance("HmacSHA256")
        mac.init(SecretKeySpec(ByteArray(32), "HmacSHA256"))
        val prk = mac.doFinal(ikm)
        mac.init(SecretKeySpec(prk, "HmacSHA256"))
        val out = java.io.ByteArrayOutputStream()
        var t = ByteArray(0)
        var i = 1
        while (out.size() < outLen) {
            mac.update(t); mac.update(info.toByteArray()); mac.update(i++.toByte())
            t = mac.doFinal()
            out.write(t)
        }
        return out.toByteArray().copyOf(outLen)
    }
}
