package dev.local.vault.data

import org.junit.Assert.assertEquals
import org.junit.Test

class NiceTitleTest {
    @Test
    fun urlsAndPackagesBecomeNames() {
        assertEquals("Google", niceTitle("https://accounts.google.com/", emptyList()))
        assertEquals("Amazon", niceTitle("https://www.amazon.co.uk/", emptyList()))
        assertEquals("Digitallocker", niceTitle("https://accounts.digitallocker.gov.in/", emptyList()))
        assertEquals("Crunchyroll", niceTitle("crunchyroid.crunchyroll.com", emptyList()))
        assertEquals("Hoyolab", niceTitle("com.mihoyo.hoyolab", listOf(AppLink("com.mihoyo.hoyolab", emptySet()))))
        assertEquals("192.168.1.1", niceTitle("http://192.168.1.1", emptyList()))
    }

    @Test
    fun realNamesPassThrough() {
        assertEquals("Genshin Impact", niceTitle("Genshin Impact", emptyList()))
        assertEquals("myntra", niceTitle("myntra", emptyList()))
        assertEquals("Mr. Das bank", niceTitle("Mr. Das bank", emptyList()))
    }
}
