package dev.local.vault.data

import dev.local.vault.track.TrackMath
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.LocalTime
import java.time.YearMonth
import org.json.JSONArray
import org.json.JSONObject

/** Plain org.json (part of Android), so the app needs no serialization library. */
object Json {
    fun encode(v: VaultData): ByteArray = JSONObject()
        .put("logins", JSONArray(v.logins.map(::login)))
        .put("track", track(v.track))
        .apply { v.libraryKey?.let { put("libraryKey", it) } }
        .toString().toByteArray()

    /** Vaults written before Track have "loans" instead of "track": migrate them. */
    fun decode(b: ByteArray): VaultData {
        val o = JSONObject(String(b))
        val track = o.optJSONObject("track")?.let(::track)
            ?: TrackMath.migrate(o.optJSONArray("loans")?.objects()?.map(::loan).orEmpty())
        return VaultData(o.getJSONArray("logins").objects().map(::login), track, o.optString("libraryKey").ifEmpty { null })
    }

    fun encodeTrack(t: TrackData): ByteArray = track(t).toString().toByteArray()
    fun decodeTrack(b: ByteArray): TrackData = track(JSONObject(String(b)))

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
    )

    private fun loan(l: Loan) = JSONObject()
        .put("id", l.id).put("lender", l.lender).put("kind", l.kind.name).put("emiPaise", l.emiPaise)
        .put("dueDay", l.dueDay).put("endMonth", l.endMonth.toString())
        .put("paid", JSONArray(l.paid.map { it.toString() }.sorted())).put("created", l.created)

    private fun loan(o: JSONObject) = Loan(
        id = o.getString("id"), lender = o.getString("lender"), kind = LoanKind.valueOf(o.getString("kind")),
        emiPaise = o.getLong("emiPaise"), dueDay = o.getInt("dueDay"), endMonth = YearMonth.parse(o.getString("endMonth")),
        paid = o.getJSONArray("paid").strings().map(YearMonth::parse).toSet(), created = o.getLong("created"),
    )

    private fun track(t: TrackData) = JSONObject()
        .put("cards", JSONArray(t.cards.map(::card)))
        .put("entries", JSONArray(t.entries.map(::entry)))

    private fun track(o: JSONObject) = TrackData(
        o.getJSONArray("cards").objects().map(::card),
        o.getJSONArray("entries").objects().map(::entry),
    )

    private fun card(c: Card): JSONObject = when (c) {
        is LoanCard -> loan(c.loan).put("type", "loan")
        is BalanceCard -> JSONObject().put("type", "balance").put("openingPaise", c.openingPaise)
            .put("faresPaise", JSONArray(c.faresPaise)).put("askAt", c.askAt.toString())
            .put("askDays", JSONArray(c.askDays.sorted().map { it.name })).put("lowRides", c.lowRides)
        is PassCard -> JSONObject().put("type", "pass").put("amountPaise", c.amountPaise)
            .put("validTill", c.validTill.toString()).put("repeats", c.repeats).put("remindDays", c.remindDays)
        is PayCard -> JSONObject().put("type", "pay").put("amountPaise", c.amountPaise)
            .put("due", c.due.toString()).put("repeats", c.repeats).put("done", c.done)
    }.put("id", c.id).put("name", c.name).put("created", c.created).put("notify", c.notify)

    private fun card(o: JSONObject): Card {
        val id = o.getString("id")
        val name = o.optString("name")
        val created = o.getLong("created")
        val notify = o.optBoolean("notify", true)
        return when (val type = o.getString("type")) {
            "loan" -> LoanCard(loan(o), notify)
            "balance" -> BalanceCard(
                id, name, created, o.getLong("openingPaise"),
                o.getJSONArray("faresPaise").let { a -> (0 until a.length()).map(a::getLong) },
                LocalTime.parse(o.optString("askAt", "21:00")),
                o.optJSONArray("askDays")?.strings()?.map(DayOfWeek::valueOf)?.toSet() ?: WEEKDAYS,
                o.optInt("lowRides", 2), notify,
            )
            "pass" -> PassCard(id, name, created, o.getLong("amountPaise"), LocalDate.parse(o.getString("validTill")),
                o.optBoolean("repeats", true), o.optInt("remindDays", 3), notify)
            "pay" -> PayCard(id, name, created, o.getLong("amountPaise"), LocalDate.parse(o.getString("due")),
                o.optBoolean("repeats", false), o.optBoolean("done", false), notify)
            else -> throw IllegalArgumentException("Unknown card type $type")
        }
    }

    private fun entry(e: Entry) = JSONObject()
        .put("id", e.id).put("amountPaise", e.amountPaise).put("date", e.date.toString()).put("kind", e.kind.name)
        .put("cardId", e.cardId ?: JSONObject.NULL).put("cardName", e.cardName)
        .put("settles", e.settles?.toString() ?: JSONObject.NULL).put("note", e.note)

    private fun entry(o: JSONObject) = Entry(
        id = o.getString("id"), amountPaise = o.getLong("amountPaise"), date = LocalDate.parse(o.getString("date")),
        kind = EntryKind.valueOf(o.getString("kind")),
        cardId = if (o.isNull("cardId")) null else o.getString("cardId"), cardName = o.optString("cardName"),
        settles = if (o.isNull("settles")) null else YearMonth.parse(o.getString("settles")), note = o.optString("note"),
    )

    val WEEKDAYS = setOf(DayOfWeek.MONDAY, DayOfWeek.TUESDAY, DayOfWeek.WEDNESDAY, DayOfWeek.THURSDAY, DayOfWeek.FRIDAY)

    private fun JSONArray.objects() = (0 until length()).map { getJSONObject(it) }
    private fun JSONArray.strings() = (0 until length()).map { getString(it) }
}
