package dev.local.vault.autofill

import android.app.assist.AssistStructure
import android.text.InputType
import android.view.View
import android.view.autofill.AutofillId

/** What a login form looks like to us: who is asking, and which fields hold the username and password. */
data class Parsed(
    val pkg: String,
    val webDomain: String?,
    val username: AutofillId?,
    val password: AutofillId?,
    val newPassword: Boolean,
    val usernameValue: String? = null,
    val passwordValue: String? = null,
    /** The page is not https: never fill it automatically. */
    val insecure: Boolean = false,
)

object StructureParser {
    private val USER_WORDS = listOf("user", "email", "e-mail", "login", "phone", "mobile", "account", "customer id", "userid")
    private val PASS_WORDS = listOf("pass", "pwd", "secret")

    fun parse(s: AssistStructure): Parsed {
        val nodes = mutableListOf<AssistStructure.ViewNode>()
        // Each node's site is the nearest webDomain at or above it, so a field inside a cross-origin
        // iframe gets the iframe's domain, not the page's.
        val site = HashMap<AssistStructure.ViewNode, Pair<String?, String?>>()
        fun walk(n: AssistStructure.ViewNode, d: String?, scheme: String?) {
            val own = n.webDomain?.takeIf { it.isNotBlank() }
            val nd = own ?: d
            val ns = if (own != null) n.webScheme else scheme
            site[n] = nd to ns
            nodes += n
            for (i in 0 until n.childCount) walk(n.getChildAt(i), nd, ns)
        }
        for (i in 0 until s.windowNodeCount) walk(s.getWindowNodeAt(i).rootViewNode, null, null)

        val fields = nodes.filter { it.autofillId != null && it.autofillType == View.AUTOFILL_TYPE_TEXT && it.visibility == View.VISIBLE }
        val pw = fields.firstOrNull { kind(it) == Kind.NEW_PASSWORD } ?: fields.firstOrNull { kind(it) == Kind.PASSWORD }
        var user = fields.firstOrNull { kind(it) == Kind.USERNAME }
            ?: pw?.let { p -> fields.takeWhile { it !== p }.lastOrNull { kind(it) == Kind.OTHER } }
        val (web, scheme) = (pw ?: user)?.let { site[it] } ?: (null to null)
        // Username and password must come from the same site.
        if (user != null && pw != null && site[user]?.first != web) user = null
        return Parsed(
            pkg = s.activityComponent.packageName,
            webDomain = web,
            insecure = web != null && scheme != null && !scheme.equals("https", ignoreCase = true),
            username = user?.autofillId,
            password = pw?.autofillId,
            newPassword = pw != null && kind(pw) == Kind.NEW_PASSWORD,
            usernameValue = user?.autofillValue?.takeIf { it.isText }?.textValue?.toString(),
            passwordValue = pw?.autofillValue?.takeIf { it.isText }?.textValue?.toString(),
        )
    }

    private enum class Kind { USERNAME, PASSWORD, NEW_PASSWORD, OTHER }

    private fun kind(n: AssistStructure.ViewNode): Kind {
        val hints = n.autofillHints.orEmpty().map { it.lowercase() }
        if (hints.any { it == "newpassword" || it == "new-password" }) return Kind.NEW_PASSWORD
        if (hints.any { it.contains("password") }) return Kind.PASSWORD
        if (hints.any { it == "username" || it.contains("email") || it == "phone" || it.contains("phonenumber") }) return Kind.USERNAME

        val html = n.htmlInfo?.attributes.orEmpty().associate { it.first.lowercase() to it.second.orEmpty().lowercase() }
        when (html["autocomplete"]) {
            "new-password" -> return Kind.NEW_PASSWORD
            "current-password" -> return Kind.PASSWORD
            "username", "email" -> return Kind.USERNAME
        }
        when (html["type"]) {
            "password" -> return Kind.PASSWORD
            "email" -> return Kind.USERNAME
        }

        val t = n.inputType
        val cls = t and InputType.TYPE_MASK_CLASS
        val variation = t and InputType.TYPE_MASK_VARIATION
        if (cls == InputType.TYPE_CLASS_TEXT && variation in setOf(
                InputType.TYPE_TEXT_VARIATION_PASSWORD, InputType.TYPE_TEXT_VARIATION_WEB_PASSWORD, InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD,
            )
        ) return Kind.PASSWORD
        if (cls == InputType.TYPE_CLASS_NUMBER && variation == InputType.TYPE_NUMBER_VARIATION_PASSWORD) return Kind.PASSWORD
        if (cls == InputType.TYPE_CLASS_TEXT && variation in setOf(InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS, InputType.TYPE_TEXT_VARIATION_WEB_EMAIL_ADDRESS)) return Kind.USERNAME

        val text = listOfNotNull(n.idEntry, n.hint, html["name"], html["id"], html["placeholder"]).joinToString(" ").lowercase()
        if (PASS_WORDS.any { it in text }) return Kind.PASSWORD
        if (USER_WORDS.any { it in text }) return Kind.USERNAME
        return Kind.OTHER
    }
}
