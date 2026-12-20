package dev.local.vault.data

import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

/**
 * Reads the FIDO Credential Exchange Format (CXF) that Android's "import from another password manager"
 * flow hands over: header.accounts[].items[], each with a title, a scope (urls, androidApps) and credentials.
 * Only "basic-auth" credentials become logins; a "note" credential on the same item becomes the note.
 */
object CxfImport {
    fun parse(json: String, now: Long): List<Login> {
        val root = JSONObject(json)
        return root.optJSONArray("accounts").objects().flatMap { it.optJSONArray("items").objects() }.flatMap { item ->
            val creds = item.optJSONArray("credentials").objects()
            val note = creds.firstOrNull { it.optString("type") == "note" }?.let { field(it, "content") } ?: ""
            val scope = item.optJSONObject("scope")
            val rawUrls = scope?.optJSONArray("urls").strings()
            val appUrls = rawUrls.mapNotNull { CsvImport.ANDROID.matchEntire(it.trim()) }
            val apps = appUrls.map { AppLink(it.groupValues[2], CsvImport.certHex(it.groupValues[1])) } +
                scope?.optJSONArray("androidApps").objects().mapNotNull { a ->
                    val pkg = a.optString("bundleId").ifBlank { return@mapNotNull null }
                    val cert = a.optJSONObject("certificate")
                    val sha256 = cert?.optString("hashAlgorithm")?.replace("-", "")?.equals("sha256", ignoreCase = true) == true
                    AppLink(pkg, if (sha256) CsvImport.certHex(cert!!.optString("fingerprint")) else emptySet())
                }
            val urls = rawUrls.filter { u -> u.isNotBlank() && CsvImport.ANDROID.matchEntire(u.trim()) == null }
            creds.filter { it.optString("type") == "basic-auth" }.mapNotNull { c ->
                val password = field(c, "password")
                if (password.isEmpty()) return@mapNotNull null
                Login(
                    id = UUID.randomUUID().toString(),
                    title = item.optString("title").ifBlank { urls.firstOrNull() ?: apps.firstOrNull()?.pkg ?: "Imported" },
                    username = field(c, "username"),
                    password = password,
                    urls = urls,
                    apps = apps.distinctBy { it.pkg },
                    note = note,
                    created = now, updated = now, lastUsed = 0,
                )
            }
        }
    }

    /** CXF fields are {"fieldType": ..., "value": "..."}; tolerate a bare string too. */
    private fun field(o: JSONObject, key: String): String =
        o.optJSONObject(key)?.optString("value") ?: o.optString(key)

    private fun JSONArray?.objects(): List<JSONObject> = if (this == null) emptyList() else (0 until length()).mapNotNull { optJSONObject(it) }
    private fun JSONArray?.strings(): List<String> = if (this == null) emptyList() else (0 until length()).mapNotNull { optString(it).ifBlank { null } }
}
