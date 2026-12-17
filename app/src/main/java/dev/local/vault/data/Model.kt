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

data class VaultData(val logins: List<Login>, val loans: List<Loan>)
