package dev.local.vault.data

import java.util.Base64
import java.util.UUID

/** Reads a Google Password Manager / Chrome export: name,url,username,password,note in any column order. */
object CsvImport {
    fun parse(csv: String, now: Long): List<Login> {
        val rows = rows(csv.removePrefix("\uFEFF"))
        if (rows.isEmpty()) return emptyList()
        val head = rows.first().map { it.trim().lowercase() }
        val pw = head.indexOf("password")
        require(pw >= 0) { "This file has no password column. Export from Google Password Manager as CSV." }
        fun col(row: List<String>, name: String) = head.indexOf(name).let { if (it in row.indices) row[it] else "" }
        return rows.drop(1).filter { r -> r.any { it.isNotBlank() } && col(r, "password").isNotEmpty() }.map { r ->
            val url = col(r, "url").trim()
            val app = ANDROID.matchEntire(url)
            Login(
                id = UUID.randomUUID().toString(),
                title = col(r, "name").ifBlank { app?.groupValues?.get(2) ?: url },
                username = col(r, "username"),
                password = col(r, "password"),
                urls = if (app == null && url.isNotBlank()) listOf(url) else emptyList(),
                apps = listOfNotNull(app?.let { AppLink(it.groupValues[2], certHex(it.groupValues[1])) }),
                note = col(r, "note"),
                created = now, updated = now, lastUsed = 0,
            )
        }
    }

    /** Google's app logins: android://<base64 SHA-256 of the signing cert>@<package>/ */
    internal val ANDROID = Regex("""android://([A-Za-z0-9+/_=-]*)@([A-Za-z0-9_.]+)/?""")

    /** Google's cert hash as our uppercase hex. Empty if malformed: the login then fills only after you pick it once. */
    internal fun certHex(b64: String): Set<String> =
        runCatching { Base64.getDecoder().decode(b64.replace('-', '+').replace('_', '/')) }.getOrNull()
            ?.takeIf { it.size == 32 }?.let { setOf(it.joinToString("") { b -> "%02X".format(b) }) } ?: emptySet()

    /** RFC 4180: quoted fields may hold commas, doubled quotes and line breaks. */
    private fun rows(s: String): List<List<String>> {
        val out = mutableListOf<List<String>>()
        var row = mutableListOf<String>()
        val f = StringBuilder()
        var quoted = false
        var i = 0
        while (i < s.length) {
            val c = s[i]
            when {
                quoted && c == '"' && i + 1 < s.length && s[i + 1] == '"' -> { f.append('"'); i++ }
                c == '"' -> quoted = !quoted
                quoted -> f.append(c)
                c == ',' -> { row.add(f.toString()); f.clear() }
                c == '\n' || c == '\r' -> {
                    if (c == '\r' && i + 1 < s.length && s[i + 1] == '\n') i++
                    row.add(f.toString()); f.clear(); out.add(row); row = mutableListOf()
                }
                else -> f.append(c)
            }
            i++
        }
        if (f.isNotEmpty() || row.isNotEmpty()) { row.add(f.toString()); out.add(row) }
        return out
    }
}
