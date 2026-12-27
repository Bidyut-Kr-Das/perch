package dev.local.vault

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The app has internet access for the Library. Passwords must never get near it, and this test is what enforces that:
 * only the net package may open a connection, and nothing that handles vault data may use the net package.
 */
class VaultOfflineTest {
    private val root = File("src/main/java/dev/local/vault")
    private val sources = root.walk().filter { it.extension == "kt" }.associate { it.relativeTo(root).invariantSeparatorsPath to it.readText() }
    private fun library(path: String) = path.startsWith("library/") || path.startsWith("ui/Library") || path.startsWith("ui/Scan") || path in setOf("ui/Bookcase.kt", "ui/BookPage.kt", "ui/BookView.kt", "ui/SeriesScreens.kt")

    // Ways to reach the network from an Android app. java.net.URI only parses text, so it is fine.
    private val network = Regex(
        """java\.net\.(URL\b|URLConnection|HttpURLConnection|Socket\b|ServerSocket|Datagram|\*)|javax\.net|java\.nio\.channels|android\.net\.http|okhttp|retrofit|ktor""" +
            """|WebView|DownloadManager|openConnection\(|openStream\(""",
    )

    @Test
    fun onlyTheNetPackageOpensConnections() {
        assertTrue(sources.size > 30)
        val users = sources.filter { (_, text) -> network.containsMatchIn(text) }.keys
        assertEquals(emptyList<String>(), users.filterNot { it.startsWith("net/") })
        assertTrue(users.isNotEmpty()) // the pattern still recognises the real thing
    }

    @Test
    fun onlyTheLibraryUsesTheNetPackage() {
        val users = sources.filter { (path, text) -> !path.startsWith("net/") && "dev.local.vault.net" in text }.keys
        assertEquals(emptyList<String>(), users.filterNot(::library))
        // Nor may another screen hand something to the Library to send. These two only create it and give it its key.
        val callers = sources.filter { (path, text) -> !path.startsWith("net/") && !library(path) && Regex("""vault\.library|LibraryRepo|\.library\b""").containsMatchIn(text) }.keys
        assertEquals(setOf("VaultApp.kt", "data/VaultRepo.kt"), callers)
    }

    @Test
    fun networkCodeNeverSeesTheVault() {
        val vault = Regex("""dev\.local\.vault\.(data|crypto|autofill|backup)|VaultRepo|\bLogin\b""")
        assertEquals(emptyList<String>(), sources.filter { (path, text) -> path.startsWith("net/") && vault.containsMatchIn(text) }.keys.toList())
        // The Library asks the vault for one thing, its own key. It never reads logins.
        val logins = Regex("""\.logins\b|\bLogin\b|\bVaultData\b|\bunlocked\b|\.track\b|backupBytes|\.password\b""")
        assertEquals(emptyList<String>(), sources.filter { (path, text) -> library(path) && logins.containsMatchIn(text) }.keys.toList())
    }
}
