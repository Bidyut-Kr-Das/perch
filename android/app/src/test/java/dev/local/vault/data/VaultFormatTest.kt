package dev.local.vault.data

import dev.local.vault.crypto.Argon2Params
import dev.local.vault.crypto.Kdf
import java.time.LocalDate
import java.time.YearMonth
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class VaultFormatTest {
    private val fast = Argon2Params(memKiB = 1024, iterations = 1, parallelism = 1)
    private val data = VaultData(
        logins = listOf(
            Login(
                id = "a", title = "Netflix", username = "me@x.com", password = "p\"ä,\n",
                urls = listOf("https://netflix.com"), apps = listOf(AppLink("com.netflix.mediaclient", setOf("AB:CD"))),
                note = "n", created = 1, updated = 2, lastUsed = 3,
            ),
        ),
        track = TrackData(
            cards = listOf(LoanCard(Loan("l1", "Axis Bank", LoanKind.CAR, 1_245_000, 5, YearMonth.of(2029, 3), emptySet(), 9))),
            entries = listOf(Entry("e1", 1_245_000, LocalDate.of(2026, 12, 5), EntryKind.SPEND, "l1", "Axis Bank", YearMonth.of(2026, 12), "EMI")),
        ),
    )
    private val loans = listOf(Loan("l1", "Axis Bank", LoanKind.CAR, 1_245_000, 5, YearMonth.of(2029, 3), setOf(YearMonth.of(2026, 12)), 9))

    private fun newVault(pw: String = "correct horse") = VaultFormat.create(pw.toCharArray(), Kdf.random(32).also { rec = it }, fast)
    private lateinit var rec: ByteArray

    @Test
    fun jsonRoundTripAllFields() {
        assertEquals(data, Json.decode(Json.encode(data)))
        assertEquals(loans, Json.decodeLoans(Json.encodeLoans(loans)))
    }

    @Test
    fun roundTripPassword() {
        val (h, vk) = newVault()
        val file = VaultFormat.write(h, vk, data, changedAt = 42)
        val h2 = VaultFormat.readHeader(file)
        val vk2 = VaultFormat.unwrapWithPassword(h2, "correct horse".toCharArray())
        assertArrayEquals(vk, vk2)
        assertEquals(data to 42L, VaultFormat.readBody(file, vk2))
        assertEquals(42L, VaultFormat.changedAt(file))
    }

    @Test
    fun roundTripRecovery() {
        val (h, vk) = newVault()
        val file = VaultFormat.write(h, vk, data, 1)
        assertArrayEquals(vk, VaultFormat.unwrapWithRecovery(VaultFormat.readHeader(file), rec))
    }

    @Test
    fun wrongPasswordThrows() {
        val (h, _) = newVault()
        assertThrows(VaultFormatException::class.java) { VaultFormat.unwrapWithPassword(h, "wrong".toCharArray()) }
        assertThrows(VaultFormatException::class.java) { VaultFormat.unwrapWithRecovery(h, Kdf.random(32)) }
    }

    @Test
    fun tamperAnywhereFails() {
        val (h, vk) = newVault()
        val file = VaultFormat.write(h, vk, data, 1)
        val positions = (0 until 10).map { it * (file.size - 1) / 9 } + listOf(5, 9, 13, 20, 40)
        for (pos in positions) {
            val bad = file.copyOf().also { it[pos] = (it[pos].toInt() xor 0x10).toByte() }
            assertThrows("flip at $pos", VaultFormatException::class.java) {
                val hh = VaultFormat.readHeader(bad)
                VaultFormat.readBody(bad, VaultFormat.unwrapWithPassword(hh, "correct horse".toCharArray()))
            }
        }
        assertThrows(VaultFormatException::class.java) { VaultFormat.readHeader(file.copyOf(10)) }
    }

    @Test
    fun rejectsAbsurdParams() {
        val (h, vk) = newVault()
        val file = VaultFormat.write(Header(Argon2Params(Int.MAX_VALUE, 1, 1), h.salt, h.pwWrap, h.recWrap), vk, data, 1)
        assertThrows(VaultFormatException::class.java) { VaultFormat.readHeader(file) }
    }

    @Test
    fun rewrapKeepsRecovery() {
        val (h, vk) = newVault("old password")
        val h2 = VaultFormat.rewrapPassword(h, vk, "new password".toCharArray())
        assertArrayEquals(vk, VaultFormat.unwrapWithPassword(h2, "new password".toCharArray()))
        assertArrayEquals(vk, VaultFormat.unwrapWithRecovery(h2, rec))
        assertThrows(VaultFormatException::class.java) { VaultFormat.unwrapWithPassword(h2, "old password".toCharArray()) }
    }
}
