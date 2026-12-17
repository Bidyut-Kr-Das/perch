package dev.local.vault.data

import java.time.YearMonth
import org.json.JSONArray
import org.json.JSONObject

/** Plain org.json (part of Android), so the app needs no serialization library. */
object Json {
    fun encode(v: VaultData): ByteArray = JSONObject()
        .put("logins", JSONArray(v.logins.map(::login)))
        .put("loans", JSONArray(v.loans.map(::loan)))
        .toString().toByteArray()

    fun decode(b: ByteArray): VaultData {
        val o = JSONObject(String(b))
        return VaultData(o.getJSONArray("logins").objects().map(::login), o.getJSONArray("loans").objects().map(::loan))
    }

    fun encodeLoans(l: List<Loan>): ByteArray = JSONArray(l.map(::loan)).toString().toByteArray()
    fun decodeLoans(b: ByteArray): List<Loan> = JSONArray(String(b)).objects().map(::loan)

    private fun login(l: Login) = JSONObject()
        .put("id", l.id).put("title", l.title).put("username", l.username).put("password", l.password)
        .put("urls", JSONArray(l.urls))
        .put("apps", JSONArray(l.apps.map { JSONObject().put("pkg", it.pkg).put("certs", JSONArray(it.certs.toList())) }))
        .put("note", l.note).put("created", l.created).put("updated", l.updated).put("lastUsed", l.lastUsed)

    private fun login(o: JSONObject) = Login(
        id = o.getString("id"), title = o.getString("title"), username = o.getString("username"),
        password = o.getString("password"), urls = o.getJSONArray("urls").strings(),
        apps = o.getJSONArray("apps").objects().map { AppLink(it.getString("pkg"), it.getJSONArray("certs").strings().toSet()) },
        note = o.getString("note"), created = o.getLong("created"), updated = o.getLong("updated"), lastUsed = o.getLong("lastUsed"),
    ).let { it.copy(title = niceTitle(it.title, it.apps)) } // also tidies logins imported before niceTitle existed

    private fun loan(l: Loan) = JSONObject()
        .put("id", l.id).put("lender", l.lender).put("kind", l.kind.name).put("emiPaise", l.emiPaise)
        .put("dueDay", l.dueDay).put("endMonth", l.endMonth.toString())
        .put("paid", JSONArray(l.paid.map { it.toString() }.sorted())).put("created", l.created)

    private fun loan(o: JSONObject) = Loan(
        id = o.getString("id"), lender = o.getString("lender"), kind = LoanKind.valueOf(o.getString("kind")),
        emiPaise = o.getLong("emiPaise"), dueDay = o.getInt("dueDay"), endMonth = YearMonth.parse(o.getString("endMonth")),
        paid = o.getJSONArray("paid").strings().map(YearMonth::parse).toSet(), created = o.getLong("created"),
    )

    private fun JSONArray.objects() = (0 until length()).map { getJSONObject(it) }
    private fun JSONArray.strings() = (0 until length()).map { getString(it) }
}
