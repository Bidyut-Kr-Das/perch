package dev.local.vault.data

import java.time.YearMonth

/** An Android app allowed to receive a login: its package plus the SHA-256 digests of its signing certificates. */
data class AppLink(val pkg: String, val certs: Set<String>)

data class Login(
    val id: String,
    val title: String,
    val username: String,
    val password: String,
    val urls: List<String>,
    val apps: List<AppLink>,
    val note: String,
    val created: Long,
    val updated: Long,
    val lastUsed: Long,
)

/**
 * Imports often name a login by its URL or app package. Show a name instead:
 * "https://accounts.google.com/" -> "Google", "com.mihoyo.hoyolab" (a linked app) -> "Hoyolab". Real names pass through.
 */
fun niceTitle(title: String, apps: List<AppLink>): String {
    val t = title.trim()
    if (apps.any { it.pkg == t }) return t.substringAfterLast('.').replaceFirstChar(Char::uppercase)
    if (!t.contains("://") && (t.contains(' ') || !t.contains('.'))) return title
    val host = dev.local.vault.autofill.Domains.registrable(t) ?: return title
    if (host.first().isDigit()) return host
    return host.substringBefore('.').replaceFirstChar(Char::uppercase)
}

enum class LoanKind { CAR, HOME, PERSONAL, EDUCATION, GOLD, OTHER }

/** One EMI loan. Amount in paise. The due day is clamped to the month's last day when the month is shorter. */
data class Loan(
    val id: String,
    val lender: String,
    val kind: LoanKind,
    val emiPaise: Long,
    val dueDay: Int,
    val endMonth: YearMonth,
    val paid: Set<YearMonth>,
    val created: Long,
)

/** [libraryKey] is this person's secret for the Library server. It lives here so that it is encrypted, and in the backup. */
data class VaultData(val logins: List<Login>, val track: TrackData, val libraryKey: String? = null)
