package dev.local.vault

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Shader
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import dev.local.vault.data.AppLink
import dev.local.vault.data.Login
import dev.local.vault.data.TrackData
import dev.local.vault.data.VaultData
import dev.local.vault.library.Book
import dev.local.vault.library.Item
import dev.local.vault.library.LibraryData
import dev.local.vault.library.Status
import dev.local.vault.net.Covers
import dev.local.vault.ui.Bookcase
import dev.local.vault.ui.LocalP
import dev.local.vault.ui.LocalWood
import dev.local.vault.ui.ImportSheet
import dev.local.vault.ui.LogoData
import dev.local.vault.ui.NavPill
import dev.local.vault.ui.PrivacySheet
import dev.local.vault.ui.SettingsScreen
import dev.local.vault.ui.Sheet
import dev.local.vault.ui.SheetKind
import dev.local.vault.ui.UiPrefs
import dev.local.vault.ui.VaultScreen
import dev.local.vault.ui.VaultTheme
import dev.local.vault.ui.Wood
import dev.local.vault.ui.launcherApps
import java.time.LocalDate
import kotlin.random.Random

/**
 * Real screens with made-up data, to measure scrolling. Only in builds made with -Pspeed.
 * adb shell am start -n dev.local.perch.test/dev.local.vault.SpeedActivity --es kind books --ei n 2000 --es wood OAK
 * kind: books, settings (with the real preferences of this app), or for the Vault apps, brands, letters or mix. Then: adb shell dumpsys gfxinfo dev.local.perch.test
 */
class SpeedActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        fullRate()
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        val kind = intent.getStringExtra("kind") ?: "mix"
        val n = intent.getIntExtra("n", 400)
        if (kind == "settings") settings() else if (kind == "books") books(n, Wood.valueOf(intent.getStringExtra("wood") ?: "WALNUT")) else vault(kind, n)
    }

    private fun books(n: Int, wood: Wood) {
        // 300 pictures as large and as detailed as Amazon's, put where the app keeps those it fetched.
        for (i in 0 until 300) Covers.file(this, url(i)).takeIf { !it.exists() }?.outputStream()?.use { cover(i).compress(Bitmap.CompressFormat.JPEG, 82, it) }
        val today = LocalDate.now()
        var data by mutableStateOf(LibraryData(
            List(n) { i ->
                val s = when { i < 3 -> Status.READING; i % 3 == 0 -> Status.READ; i % 11 == 0 -> Status.ON_HOLD; i % 17 == 0 -> Status.DROPPED; else -> Status.WANT }
                // The first series has 17 books, every other tenth place one of 5.
                val series = if (i in 4..20) "The Long One" else if (i % 50 in 10..14) "Series ${i / 50}" else null
                Item(
                    // Not above 0: the page of such a book does not ask the server for anything.
                    Book(-1L - i, "Made-up book number $i", authors = listOf("Author ${i % 40}"), pages = 120 + i * 37 % 800, coverUrl = if (i % 25 == 24) "" else url(i % 300), published = "20${10 + i % 15}", description = "A story about number $i, and what came after it. ".repeat(4)),
                    null, s, page = if (s == Status.READING) 40 + i * 30 else null, started = if (s == Status.WANT) null else today.minusDays(9), finished = if (s == Status.READ) today else null,
                    series = series, seriesNumber = if (series == null) null else "${if (i in 4..20) i - 3 else i % 50 - 9}",
                )
            }, days = (1L..90L).filter { it % 7 != 3L }.associate { today.minusDays(it) to (it * 13 % 60).toInt() + 1 },
        ))
        setContent { VaultTheme(true) { CompositionLocalProvider(LocalWood provides wood, LocalP provides wood.palette) { Bookcase(data, { f -> data = f(data) }, {}, { _, _ -> }) } } }
    }

    /** --es backup ok or bad shows that state; without it the made-up backup is taken away again. A real one is left alone. */
    private fun settings() {
        val m = repo.meta; val state = intent.getStringExtra("backup"); val made = "content://made.up"
        if (m.getString("backupUri", made) == made) m.edit().apply {
            if (state == null) remove("backupUri").remove("lastBackup") else putString("backupUri", made).putLong("lastBackup", System.currentTimeMillis() - 8_000_000)
            if (state == "bad") putString("backupError", "Could not write the backup file. Choose the location again.") else remove("backupError")
        }.apply()
        showSettings()
    }

    private fun showSettings() = setContent {
        LaunchedEffect(Unit) { UiPrefs.theme = repo.meta.getString("theme", "dark")!!; UiPrefs.wood = Wood.valueOf(repo.meta.getString("wood", "WALNUT")!!) }
        VaultTheme(UiPrefs.theme != "light") {
            Box(Modifier.fillMaxSize().background(LocalP.current.bg)) {
                var tab by remember { mutableIntStateOf(4) }
                var sheet by remember { mutableStateOf<SheetKind?>(null) }
                if (tab == 4) SettingsScreen({ sheet = it }) { android.util.Log.i("speed", it) }
                NavPill(tab, Modifier.align(Alignment.BottomCenter), { tab = it }) { }
                when (sheet) { SheetKind.Import -> Sheet({ sheet = null }) { ImportSheet() }; SheetKind.Privacy -> Sheet({ sheet = null }) { PrivacySheet() }; else -> {} }
            }
        }
    }

    private fun url(i: Int) = "https://example.invalid/$i.jpg"

    private fun cover(i: Int): Bitmap = Bitmap.createBitmap(533, 780 + i % 5 * 25, Bitmap.Config.ARGB_8888).also { b ->
        val r = Random(i); val c = Canvas(b); val p = Paint()
        p.shader = LinearGradient(0f, 0f, 533f, 800f, r.nextInt() or (255 shl 24), r.nextInt() or (255 shl 24), Shader.TileMode.CLAMP); c.drawPaint(p); p.shader = null
        repeat(260) { p.color = r.nextInt(); c.drawCircle(r.nextFloat() * 533, r.nextFloat() * 880, r.nextFloat() * 34, p) }
        p.color = -1; p.textSize = 90f; c.drawText("Book $i", 60f, 200f, p)
    }

    private fun vault(kind: String, n: Int) {
        val apps = launcherApps(this).map { it.second }
        val brands = LogoData.ICONS.keys.filter { it.contains('.') && !it.startsWith("com.") }.toList()
        val logins = List(n) { i ->
            val k = if (kind == "mix") listOf("apps", "brands", "letters")[i % 3] else kind
            Login(
                "$i", "Login number $i", "someone$i@example.com", "x",
                if (k == "brands") listOf("https://${brands[i % brands.size]}/$i") else if (k == "letters") listOf("https://nothing$i.example") else emptyList(),
                if (k == "apps") listOf(AppLink(apps[i % apps.size], emptySet())) else emptyList(), "", 0, 0, (n - i).toLong(),
            )
        }
        val data = VaultData(logins, TrackData.EMPTY)
        setContent { VaultTheme(true) { Box(Modifier.fillMaxSize().background(LocalP.current.bg)) { VaultScreen(data) {} } } }
    }
}
