package dev.local.vault.net

import dev.local.vault.library.Block
import dev.local.vault.library.Item
import dev.local.vault.library.LibraryJson
import dev.local.vault.library.Match
import dev.local.vault.library.Status
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import org.json.JSONArray
import org.json.JSONObject

/** The server answered, but not with success. Anything else that goes wrong is a plain [IOException]: no connection. */
class Refused(val code: Int) : Exception("HTTP $code")

/** The Library's server. Blocking: call it off the main thread. */
class Api(private val base: String, private val key: String, private val code: String) {
    fun register() { call("POST", "/v1/devices", JSONObject().put("secret", key)) }

    /** Ties this Library to the Google account the token is for, or joins the one it already has. Gives back its email address. */
    fun google(idToken: String): String = JSONObject(call("POST", "/v1/google", JSONObject().put("idToken", idToken))).getString("email")

    fun library(): List<Item> = LibraryJson.shelf(call("GET", "/v1/library"))

    fun identify(barcode: String?, blocks: List<Block>): Match =
        LibraryJson.match(JSONObject(call("POST", "/v1/identify", JSONObject().put("barcode", barcode.orEmpty()).put("blocks", LibraryJson.blocks(blocks)))))

    /** The slowest call: somebody has to look at the picture. */
    fun identifyPhoto(jpeg: ByteArray): Match = LibraryJson.match(JSONObject(call("POST", "/v1/identify/photo", jpeg, "image/jpeg")))

    /** Addresses of the pictures to choose a cover from. */
    fun covers(bookId: Long): List<String> = JSONArray(call("GET", "/v1/books/$bookId/covers")).let { a -> (0 until a.length()).map(a::getString) }

    /** Empty when no edition is known to be sold. */
    fun amazon(bookId: Long): String = JSONObject(call("GET", "/v1/books/$bookId/amazon")).getString("url")

    /** Returns the entry as the server has it now. A book that was already there comes back unchanged. */
    fun add(bookId: Long, status: Status): Item =
        LibraryJson.shelfItem(call("POST", "/v1/library", JSONObject().put("bookId", bookId).put("status", status.wire)))

    fun update(id: Long, i: Item) { call("POST", "/v1/library/$id", LibraryJson.personal(i)) }

    fun delete(id: Long) { call("DELETE", "/v1/library/$id") }

    private fun call(method: String, path: String, body: JSONObject) = call(method, path, body.toString().toByteArray())

    private fun call(method: String, path: String, body: ByteArray? = null, type: String = "application/json"): String {
        if (base.isEmpty()) throw IOException("no server in this build")
        val c = URL(base + path).openConnection() as HttpURLConnection
        try {
            c.requestMethod = method
            c.connectTimeout = 4_000
            c.readTimeout = 30_000
            c.setRequestProperty("Authorization", "Bearer $key")
            c.setRequestProperty("X-Perch-Code", code)
            if (body != null) {
                c.doOutput = true
                c.setRequestProperty("Content-Type", type)
                c.outputStream.use { it.write(body) }
            }
            if (c.responseCode !in 200..299) throw Refused(c.responseCode)
            return c.inputStream.use { it.readBytes().decodeToString() }
        } finally {
            c.disconnect()
        }
    }
}
