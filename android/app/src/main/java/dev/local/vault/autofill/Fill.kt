package dev.local.vault.autofill

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.service.autofill.Dataset
import android.service.autofill.FillResponse
import android.service.autofill.SaveInfo
import android.view.autofill.AutofillId
import android.view.autofill.AutofillValue
import android.widget.RemoteViews
import dev.local.vault.R
import dev.local.vault.crypto.PasswordGen
import dev.local.vault.data.AppLink
import dev.local.vault.data.Login
import java.security.MessageDigest
import java.util.UUID

/** Builds autofill responses. Shared by the service and the unlock/pick screen. */
object Fill {
    const val EXTRA_MODE = "mode"
    const val MODE_UNLOCK = "unlock"
    const val MODE_PICK = "pick"
    const val MODE_SAVE = "save"

    const val EXTRA_REQ = "req"

    /** Requests waiting on the unlock or pick screen, by fill-request id. In memory only, never in an Intent. */
    private val pending = java.util.concurrent.ConcurrentHashMap<Int, Parsed>()

    fun pendingRequest(id: Int): Parsed? = pending[id]

    private fun remember(id: Int, p: Parsed) {
        if (pending.size > 16) pending.clear()
        pending[id] = p
    }
    /** A login waiting to be saved while the vault was locked. In memory only. */
    @Volatile var pendingSave: Parsed? = null

    /**
     * Browsers fill many sites, so a browser is never linked to a login as an app. Without a web domain from the
     * browser we fail closed: no automatic suggestion, and a manual pick fills once without remembering anything.
     */
    private val BROWSERS = setOf(
        "com.android.chrome", "com.chrome.beta", "com.chrome.dev", "com.chrome.canary", "org.mozilla.firefox", "org.mozilla.firefox_beta",
        "org.mozilla.focus", "com.brave.browser", "com.microsoft.emmx", "com.opera.browser", "com.opera.mini.native",
        "com.sec.android.app.sbrowser", "com.duckduckgo.mobile.android", "com.vivaldi.browser", "com.kiwibrowser.browser",
        "org.chromium.chrome", "com.UCMobile.intl", "com.mi.globalbrowser", "org.mozilla.fenix",
    )

    fun isBrowser(pkg: String) = pkg in BROWSERS

    /** SHA-256 of each certificate that signed [pkg], as uppercase hex. Empty if the app is not installed. */
    fun certsOf(ctx: Context, pkg: String): Set<String> = try {
        val info = ctx.packageManager.getPackageInfo(pkg, PackageManager.GET_SIGNING_CERTIFICATES)
        val s = info.signingInfo ?: return emptySet()
        val certs = if (s.hasMultipleSigners()) s.apkContentsSigners else s.signingCertificateHistory
        certs.map { MessageDigest.getInstance("SHA-256").digest(it.toByteArray()).joinToString("") { b -> "%02X".format(b) } }.toSet()
    } catch (e: PackageManager.NameNotFoundException) {
        emptySet()
    }

    /**
     * Anti-phishing: websites match on registrable domain; apps match on package AND a signing certificate
     * recorded when the user linked the app. A look-alike app with the same package name but another key gets nothing.
     */
    fun matches(ctx: Context, l: Login, p: Parsed, certs: Set<String>? = null): Boolean {
        if (p.insecure) return false
        p.webDomain?.let { return Domains.matches(l, it) }
        if (isBrowser(p.pkg)) return false
        val c = certs ?: certsOf(ctx, p.pkg)
        return c.isNotEmpty() && l.apps.any { it.pkg == p.pkg && it.certs.any(c::contains) }
    }

    fun ids(p: Parsed): Array<AutofillId> = listOfNotNull(p.username, p.password).toTypedArray()

    private fun view(ctx: Context, title: String, sub: String) = RemoteViews(ctx.packageName, R.layout.autofill_item).apply {
        setTextViewText(R.id.title, title)
        setTextViewText(R.id.sub, sub)
    }

    fun dataset(ctx: Context, l: Login, p: Parsed): Dataset {
        val b = Dataset.Builder(view(ctx, l.title, l.username.ifEmpty { "No username" }))
        p.username?.let { b.setValue(it, AutofillValue.forText(l.username)) }
        p.password?.let { b.setValue(it, AutofillValue.forText(l.password)) }
        return b.build()
    }

    private fun authIntent(ctx: Context, mode: String, req: Int) = PendingIntent.getActivity(
        ctx, req * 4 + mode.length, Intent(ctx, AutofillAuthActivity::class.java).putExtra(EXTRA_MODE, mode).putExtra(EXTRA_REQ, req),
        PendingIntent.FLAG_MUTABLE or PendingIntent.FLAG_CANCEL_CURRENT,
    ).intentSender

    private fun saveInfo(p: Parsed): SaveInfo? {
        val pw = p.password ?: return null
        val b = SaveInfo.Builder(SaveInfo.SAVE_DATA_TYPE_PASSWORD or (if (p.username != null) SaveInfo.SAVE_DATA_TYPE_USERNAME else 0), arrayOf(pw))
        p.username?.let { b.setOptionalIds(arrayOf(it)) }
        return b.build()
    }

    /** Locked: one "Unlock Vault" entry that opens the fingerprint prompt, then this same response is rebuilt unlocked. */
    fun lockedResponse(ctx: Context, p: Parsed, req: Int): FillResponse {
        remember(req, p)
        return FillResponse.Builder()
            .setAuthentication(ids(p), authIntent(ctx, MODE_UNLOCK, req), view(ctx, "Unlock Vault", "Fingerprint to see your logins"))
            .apply { saveInfo(p)?.let(::setSaveInfo) }
            .build()
    }

    /** Unlocked: matching logins (at most 5), a strong-password offer on sign-up forms, and "Search vault". */
    fun unlockedResponse(ctx: Context, p: Parsed, logins: List<Login>, req: Int): FillResponse {
        remember(req, p)
        val b = FillResponse.Builder()
        val certs = if (p.webDomain == null) certsOf(ctx, p.pkg) else emptySet()
        logins.filter { matches(ctx, it, p, certs) }.sortedByDescending { it.lastUsed }.take(5).forEach { b.addDataset(dataset(ctx, it, p)) }
        if (p.newPassword && p.password != null) {
            val gen = PasswordGen.generate()
            b.addDataset(Dataset.Builder(view(ctx, "Use strong password", "20 characters, saved when you submit"))
                .setValue(p.password, AutofillValue.forText(gen)).build())
        }
        // Offered on every login field, so it shows whichever field has focus.
        val fields = ids(p)
        if (fields.isNotEmpty()) {
            val search = Dataset.Builder(view(ctx, "Search vault", if (p.webDomain != null) "Pick a login for ${p.webDomain}" else "Pick a login for this app"))
            fields.forEach { search.setValue(it, null) }
            b.addDataset(search.setAuthentication(authIntent(ctx, MODE_PICK, req)).build())
        }
        saveInfo(p)?.let(b::setSaveInfo)
        return b.build()
    }

    /** Adds this app or site to the login, so next time it is suggested directly. */
    fun link(ctx: Context, l: Login, p: Parsed): Login {
        val domain = p.webDomain?.let { Domains.registrable(it) }
        return if (domain != null) {
            if (Domains.matches(l, domain)) l else l.copy(urls = l.urls + "https://$domain")
        } else if (isBrowser(p.pkg)) {
            l
        } else {
            val certs = certsOf(ctx, p.pkg)
            l.copy(apps = l.apps.filterNot { it.pkg == p.pkg } + AppLink(p.pkg, certs + (l.apps.firstOrNull { it.pkg == p.pkg }?.certs ?: emptySet())))
        }
    }

    /** A login from what the user just typed into a form. Updates the existing entry for the same site and username. */
    fun fromSave(ctx: Context, p: Parsed, existing: List<Login>): Login? {
        val pw = p.passwordValue?.takeIf { it.isNotEmpty() } ?: return null
        if (p.insecure || (p.webDomain == null && isBrowser(p.pkg))) return null // no trustworthy site to attach it to
        val user = p.usernameValue.orEmpty()
        val now = System.currentTimeMillis()
        val same = existing.firstOrNull { matches(ctx, it, p) && it.username == user }
        if (same != null) return same.copy(password = pw, updated = now)
        val domain = p.webDomain?.let { Domains.registrable(it) }
        val title = domain?.substringBefore('.')?.replaceFirstChar(Char::uppercase) ?: appLabel(ctx, p.pkg)
        val base = Login(UUID.randomUUID().toString(), title, user, pw, emptyList(), emptyList(), "", now, now, now)
        return link(ctx, base, p)
    }

    fun appLabel(ctx: Context, pkg: String): String = try {
        ctx.packageManager.getApplicationLabel(ctx.packageManager.getApplicationInfo(pkg, 0)).toString()
    } catch (e: PackageManager.NameNotFoundException) {
        pkg
    }
}
