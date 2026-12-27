package dev.local.vault.net

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ImageDecoder
import android.os.SystemClock
import android.util.LruCache
import java.io.ByteArrayOutputStream
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.io.IOException
import java.security.MessageDigest
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.abs

/** Cover pictures: a small memory cache, then at most [MAX_DISK] on disk, then the web. The longest unused files go first. */
object Covers {
    private const val MAX_DISK = 400L * 1024 * 1024 // about 4,000 covers
    private const val MAX_FILE = 5 * 1024 * 1024
    private val memory = object : LruCache<String, Bitmap>(48 * 1024 * 1024) {
        override fun sizeOf(key: String, value: Bitmap) = value.byteCount
    }

    /** [soft]: with pixels that can be read or drawn on; the others live in graphics memory, which is what makes them cheap to show. */
    fun cached(url: String, width: Int, soft: Boolean = false): Bitmap? = memory.get("$width $soft $url")

    /** Where the cover at [url] is kept once it was fetched. */
    fun file(ctx: Context, url: String) =
        File(File(ctx.cacheDir, "covers").apply { mkdirs() }, MessageDigest.getInstance("SHA-256").digest(url.toByteArray()).take(16).joinToString("") { "%02x".format(it) })

    private val answers = ConcurrentHashMap<String, Pair<Long, List<String>>>()

    /**
     * The answer to [question] from the last 30 minutes, else a new one from [ask]. Whoever asks while the first is still
     * waiting gets the same answer. A failure is thrown and not kept. shortcut: gone when the app is closed; needs a file to last longer.
     */
    fun recent(question: String, now: Long = SystemClock.elapsedRealtime(), ask: () -> List<String>): List<String> =
        answers.compute(question) { _, old -> old?.takeIf { now - it.first < 30 * 60_000 } ?: (now to ask()) }!!.second

    /** Blocking. Null when there is no cover, or no connection and it was never seen before. */
    fun load(ctx: Context, url: String, width: Int, soft: Boolean = false): Bitmap? = cached(url, width, soft) ?: runCatching { read(ctx, url, width, soft) }.getOrNull()

    private fun read(ctx: Context, url: String, width: Int, soft: Boolean): Bitmap? {
        val file = file(ctx, url)
        val dir = file.parentFile!!
        if (file.exists()) {
            file.setLastModified(System.currentTimeMillis())
        } else {
            val bytes = fetch(url) ?: return null
            // Written under another name first: a half-written file must never be taken for a cover.
            val tmp = File.createTempFile("new", null, dir)
            tmp.writeBytes(bytes)
            tmp.renameTo(file)
            trim(dir)
        }
        val size = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.path, size)
        // Open Library answers a missing cover with a 1 pixel picture.
        if (size.outWidth < 20) { file.delete(); return null }
        return ImageDecoder.decodeBitmap(ImageDecoder.createSource(file)) { d, _, _ ->
            val w = width.coerceIn(1, size.outWidth)
            d.setTargetSize(w, (size.outHeight * w / size.outWidth).coerceAtLeast(1))
            if (soft) d.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
        }.also { memory.put("$width $soft $url", it) }
    }

    private fun fetch(url: String): ByteArray? {
        if (!url.startsWith("https://")) return null
        val c = URL(url).openConnection() as HttpURLConnection
        try {
            c.connectTimeout = 6_000
            c.readTimeout = 15_000
            return if (c.responseCode == 200) body(c) else null
        } finally {
            c.disconnect()
        }
    }

    private fun body(c: HttpURLConnection): ByteArray? {
        val out = ByteArrayOutputStream()
        c.inputStream.use { s ->
            val buf = ByteArray(16 * 1024)
            while (true) {
                val n = s.read(buf)
                if (n < 0) break
                out.write(buf, 0, n)
                if (out.size() > MAX_FILE) return null
            }
        }
        return out.toByteArray()
    }

    /** The cover on the Amazon page that [text] links to; null when there is none. Blocking. Throws [IOException] without a connection. */
    fun onAmazon(text: String): String? = amazonPage(text)?.let(::pictureOn)

    /** The covers Amazon's own [search] shows for the book called [title]. Blocking. Throws [IOException] without a connection. */
    fun searchAmazon(search: String, title: String): List<String> = amazonPage(search)?.let { picturesOn(it, title) }.orEmpty()

    private fun amazonPage(text: String): String? {
        var page = amazonLink(text) ?: return null
        // By hand, because short links go through plain http, and only Amazon is ever asked.
        repeat(6) {
            val c = URL(page).openConnection() as HttpURLConnection
            try {
                c.instanceFollowRedirects = false
                c.connectTimeout = 6_000
                c.readTimeout = 15_000
                when (c.responseCode) {
                    200 -> return body(c)?.decodeToString()
                    in 300..399 -> page = amazonLink(URL(URL(page), c.getHeaderField("Location") ?: return null).toString()) ?: return null
                    else -> return null
                }
            } finally {
                c.disconnect()
            }
        }
        return null
    }

    @Synchronized
    private fun trim(dir: File) {
        var total = 0L
        for (f in dir.listFiles().orEmpty().sortedByDescending { it.lastModified() }) {
            total += f.length()
            if (total > MAX_DISK) f.delete()
        }
    }
}

private val amazonAddress = Regex("""(?:[a-z0-9-]+\.)*(?:amazon\.(?:com|[a-z]{2}|com?\.[a-z]{2})|amzn\.(?:in|to|eu|asia)|a\.co)/\S+""", RegexOption.IGNORE_CASE)

/** The first Amazon address in [text], which may be all that the Amazon app shares. Anything else in it is left out. */
fun amazonLink(text: String): String? = amazonAddress.find(text)?.let { "https://" + it.value }

private val mainPicture = Regex("""<img[^>]*id="(?:main-image|landingImage)"[^>]*>""")
private val pictureId = Regex("""https://m\.media-amazon\.com/images/I/([\w+%-]+)\.""")
private fun pictureIn(tag: String) = pictureId.find(tag)?.let { "https://m.media-amazon.com/images/I/${it.groupValues[1]}._SL800_.jpg" }

/** Only the main picture's own tag counts: the page is full of other books. */
fun pictureOn(page: String): String? = mainPicture.find(page)?.let { pictureIn(it.value) }

private val foundPicture = Regex("""<img[^>]*class="s-image"[^>]*>""")
private val nameOf = Regex("""\balt="([^"]*)"""")
private val entity = Regex("&#?\\w+;")
private val otherThings = Regex("""\b(set|sets|combo|collection|complete|graphic|guide)\b|#\d""")

/** The pictures on a page of search results whose name has [title] in it. Box sets, comics and guides have other covers. */
fun picturesOn(results: String, title: String): List<String> {
    fun words(s: String) = s.lowercase().replace(Regex("[^\\p{L}\\p{M}\\p{N}]+"), " ").trim()
    val wanted = words(title.replace(Regex("\\s*[(\\[:].*$"), "")).replace(Regex("^(the|a|an) "), "")
    return foundPicture.findAll(results).filter {
        val name = nameOf.find(it.value)?.groupValues?.get(1).orEmpty().replace(entity, " ")
        " $wanted " in " ${words(name)} " && (otherThings.containsMatchIn(title.lowercase()) || !otherThings.containsMatchIn(name.lowercase()))
    }.mapNotNull { pictureIn(it.value) }.distinct().toList()
}

/** The picture Amazon has for the edition on [page], a link like https://www.amazon.in/dp/0006480098. */
fun editionCover(page: String?): String? =
    page?.substringAfter("/dp/", "")?.takeIf { it.length == 10 }?.let { "https://m.media-amazon.com/images/P/$it.01._SCLZZZZZZZ_.jpg" }

/** A picture boiled down to 8 by 12 average colours, to compare it with others. */
fun look(pixels: IntArray, width: Int, height: Int): IntArray {
    val out = IntArray(8 * 12 * 3)
    for (y in 0 until 12) for (x in 0 until 8) {
        val rows = height * y / 12 until maxOf(height * (y + 1) / 12, height * y / 12 + 1)
        val columns = width * x / 8 until maxOf(width * (x + 1) / 8, width * x / 8 + 1)
        for (c in 0..2) {
            var sum = 0L
            for (j in rows) for (i in columns) sum += pixels[j * width + i] shr (16 - 8 * c) and 255
            out[(y * 8 + x) * 3 + c] = (sum / (rows.count() * columns.count())).toInt()
        }
    }
    return out
}

fun Bitmap.look(): IntArray = look(IntArray(width * height).also { getPixels(it, 0, width, 0, 0, width, height) }, width, height)

/** The same artwork from two shops differs by up to 6, a recoloured one by 16 or more: measured on 32 covers of one book. */
fun alike(a: IntArray, b: IntArray) = a.indices.sumOf { abs(a[it] - b[it]) } < 10 * a.size
