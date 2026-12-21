package dev.local.vault.net

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.LruCache
import java.io.ByteArrayOutputStream
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest

/** Cover pictures: a small memory cache, then at most [MAX_DISK] on disk, then the web. The longest unused files go first. */
object Covers {
    private const val MAX_DISK = 100L * 1024 * 1024
    private const val MAX_FILE = 5 * 1024 * 1024
    private val memory = object : LruCache<String, Bitmap>(24 * 1024 * 1024) {
        override fun sizeOf(key: String, value: Bitmap) = value.byteCount
    }

    fun cached(url: String, width: Int): Bitmap? = memory.get("$width $url")

    /** Blocking. Null when there is no cover, or no connection and it was never seen before. */
    fun load(ctx: Context, url: String, width: Int): Bitmap? = cached(url, width) ?: runCatching { read(ctx, url, width) }.getOrNull()

    private fun read(ctx: Context, url: String, width: Int): Bitmap? {
        val dir = File(ctx.cacheDir, "covers").apply { mkdirs() }
        val name = MessageDigest.getInstance("SHA-256").digest(url.toByteArray()).take(16).joinToString("") { "%02x".format(it) }
        val file = File(dir, name)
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
        val opts = BitmapFactory.Options().apply { inSampleSize = Integer.highestOneBit((size.outWidth / width.coerceAtLeast(1)).coerceAtLeast(1)) }
        return BitmapFactory.decodeFile(file.path, opts)?.also { memory.put("$width $url", it) }
    }

    private fun fetch(url: String): ByteArray? {
        if (!url.startsWith("https://")) return null
        val c = URL(url).openConnection() as HttpURLConnection
        try {
            c.connectTimeout = 6_000
            c.readTimeout = 15_000
            if (c.responseCode != 200) return null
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
        } finally {
            c.disconnect()
        }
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
