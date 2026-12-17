package dev.local.vault.autofill

import dev.local.vault.data.Login
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DomainsTest {
    private fun login(vararg urls: String) = Login("i", "t", "u", "p", urls.toList(), emptyList(), "", 0, 0, 0)

    @Test
    fun registrable() {
        assertEquals("google.com", Domains.registrable("accounts.google.com"))
        assertEquals("google.com", Domains.registrable("https://www.google.com:443/x?y"))
        assertEquals("axisbank.co.in", Domains.registrable("https://www.axisbank.co.in/x"))
        assertEquals("example.co.uk", Domains.registrable("a.b.example.co.uk"))
        assertEquals("localhost", Domains.registrable("localhost"))
        assertNull(Domains.registrable(""))
        assertNull(Domains.registrable("   "))
    }

    @Test
    fun matchesSameSiteOnly() {
        val l = login("https://google.com")
        assertTrue(Domains.matches(l, "accounts.google.com"))
        assertTrue(Domains.matches(l, "google.com"))
        assertFalse(Domains.matches(l, "google.com.evil.io"))
        assertFalse(Domains.matches(l, "evilgoogle.com"))
        assertFalse(Domains.matches(l, "google.co.in"))
        assertFalse(Domains.matches(login(), "google.com"))
    }

    @Test
    fun sharedHostingTenantsAreSeparate() {
        assertEquals("alice.github.io", Domains.registrable("https://alice.github.io/login"))
        assertFalse(Domains.matches(login("https://alice.github.io"), "mallory.github.io"))
        assertFalse(Domains.matches(login("https://shop.vercel.app"), "evil.vercel.app"))
    }

    @Test
    fun ipAddressesMatchExactly() {
        assertEquals("192.168.1.1", Domains.registrable("http://192.168.1.1/admin"))
        assertFalse(Domains.matches(login("http://192.168.1.1"), "10.168.1.1"))
    }
}
