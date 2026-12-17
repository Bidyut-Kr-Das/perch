package dev.local.vault.autofill

import dev.local.vault.data.Login

object Domains {
    // shortcut: no full public suffix list, only common two-part suffixes; add entries when a site mis-matches.
    private val MULTI = setOf(
        "co.in", "org.in", "net.in", "gov.in", "ac.in", "edu.in", "res.in", "firm.in", "gen.in", "ind.in",
        "co.uk", "org.uk", "ac.uk", "gov.uk", "com.au", "net.au", "org.au", "co.jp", "ne.jp", "com.br", "com.sg",
        "com.my", "co.nz", "co.za", "com.mx", "com.cn", "com.hk", "co.kr", "com.tr", "com.ar", "com.bd", "com.pk", "com.np", "com.lk",
        // Shared hosting: every customer subdomain is its own site.
        "github.io", "gitlab.io", "blogspot.com", "herokuapp.com", "netlify.app", "vercel.app", "pages.dev", "web.app",
        "firebaseapp.com", "appspot.com", "azurewebsites.net", "cloudfront.net", "onrender.com", "fly.dev", "glitch.me",
        "wordpress.com", "wixsite.com", "weebly.com", "carrd.co", "repl.co", "replit.app", "workers.dev", "surge.sh",
    )
    private val IPV4 = Regex("""^\d{1,3}(\.\d{1,3}){3}$""")

    /** The site a host belongs to: "accounts.google.com" -> "google.com", "www.axisbank.co.in" -> "axisbank.co.in". */
    fun registrable(hostOrUrl: String): String? {
        val host = hostOrUrl.trim().lowercase()
            .substringAfter("://")
            .substringBefore('/').substringBefore('?').substringBefore('#')
            .substringAfterLast('@').substringBefore(':')
            .trimEnd('.')
        if (host.isEmpty()) return null
        if (IPV4.matches(host)) return host
        val labels = host.split('.').filter { it.isNotEmpty() }
        if (labels.size <= 2) return labels.joinToString(".")
        val lastTwo = labels.takeLast(2).joinToString(".")
        return if (lastTwo in MULTI) labels.takeLast(3).joinToString(".") else lastTwo
    }

    /** True only when the page is on the same registrable domain as one of the login's saved URLs. */
    fun matches(login: Login, webDomain: String): Boolean {
        val site = registrable(webDomain) ?: return false
        return login.urls.any { registrable(it) == site }
    }
}
