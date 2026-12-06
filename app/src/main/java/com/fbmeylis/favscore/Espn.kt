package com.fbmeylis.favscore

import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.time.OffsetDateTime

/** Thin client for ESPN's public (keyless) soccer JSON endpoints. */
object Espn {
    private const val BASE = "https://site.api.espn.com/apis/site/v2/sports/soccer/all"
    private const val SEARCH = "https://site.web.api.espn.com/apis/search/v2"

    class Found(val id: String, val name: String, val subtitle: String)

    fun bytes(url: String): ByteArray {
        val c = URL(url).openConnection() as HttpURLConnection
        try {
            c.connectTimeout = 12_000
            c.readTimeout = 15_000
            c.setRequestProperty("User-Agent", "FavScore/1.0 (Android)")
            c.setRequestProperty("Accept", "*/*")
            val code = c.responseCode
            if (code !in 200..299) throw java.io.IOException("HTTP $code")
            val out = ByteArrayOutputStream()
            c.inputStream.use { it.copyTo(out) }
            return out.toByteArray()
        } finally {
            c.disconnect()
        }
    }

    private fun json(url: String): JSONObject = JSONObject(String(bytes(url), Charsets.UTF_8))

    fun teamInfo(id: String): Team? {
        val t = json("$BASE/teams/$id").optJSONObject("team") ?: return null
        val name = t.optString("displayName").ifBlank { t.optString("name") }
        if (name.isBlank()) return null
        val abbr = t.optString("abbreviation").ifBlank { name.take(3).uppercase() }
        return Team(id, name, abbr, firstLogo(t))
    }

    /** Past results (newest first) or, with fixtures = true, upcoming matches (soonest first). */
    fun schedule(teamId: String, fixtures: Boolean): List<Match> {
        val url = "$BASE/teams/$teamId/schedule" + if (fixtures) "?fixture=true" else ""
        val events = json(url).optJSONArray("events") ?: return emptyList()
        val out = ArrayList<Match>()
        for (i in 0 until events.length()) {
            val m = parseEvent(events.optJSONObject(i) ?: continue)
            if (m != null) out.add(m)
        }
        return out
    }

    /** Re-reads one match from the live summary feed; returns the input unchanged on any problem. */
    fun fresh(m: Match): Match {
        return try {
            val header = json("$BASE/summary?event=${m.id}").optJSONObject("header") ?: return m
            val comp = header.optJSONArray("competitions")?.optJSONObject(0) ?: return m
            val type = comp.optJSONObject("status")?.optJSONObject("type") ?: return m
            val state = type.optString("state")
            if (state != "pre" && state != "in" && state != "post") return m
            var home = m.home
            var away = m.away
            val cs = comp.optJSONArray("competitors") ?: return m
            for (i in 0 until cs.length()) {
                val c = cs.optJSONObject(i) ?: continue
                val score = scoreOf(c)
                val pens = pensOf(c)
                if (c.optString("homeAway") == "home") {
                    home = home.copy(score = score, pens = pens)
                } else {
                    away = away.copy(score = score, pens = pens)
                }
            }
            m.copy(state = state, detail = detailOf(comp.optJSONObject("status"), state), home = home, away = away)
        } catch (e: Exception) {
            m
        }
    }

    fun search(query: String): List<Found> {
        val q = URLEncoder.encode(query.trim(), "UTF-8")
        val results = json("$SEARCH?query=$q&limit=25&type=team").optJSONArray("results")
            ?: return emptyList()
        val out = ArrayList<Found>()
        for (i in 0 until results.length()) {
            val group = results.optJSONObject(i) ?: continue
            if (group.optString("type") != "team") continue
            val contents = group.optJSONArray("contents") ?: continue
            for (k in 0 until contents.length()) {
                val c = contents.optJSONObject(k) ?: continue
                val uid = c.optString("uid")
                // uid looks like "s:600~t:83"; sport 600 is soccer
                if (!uid.startsWith("s:600~")) continue
                val id = uid.substringAfter("~t:", "").substringBefore("~")
                if (id.isBlank() || !id.all { it.isDigit() }) continue
                out.add(Found(id, c.optString("displayName"), c.optString("subtitle")))
            }
        }
        return out
    }

    private fun parseEvent(e: JSONObject): Match? {
        val comp = e.optJSONArray("competitions")?.optJSONObject(0) ?: return null
        val cs = comp.optJSONArray("competitors") ?: return null
        var home: Side? = null
        var away: Side? = null
        for (i in 0 until cs.length()) {
            val c = cs.optJSONObject(i) ?: continue
            val t = c.optJSONObject("team") ?: continue
            val id = t.optString("id").ifBlank { c.optString("id") }
            val name = t.optString("displayName").ifBlank { t.optString("name") }
            val abbr = t.optString("abbreviation").ifBlank { name.take(3).uppercase() }
            val side = Side(id, name, abbr, firstLogo(t), scoreOf(c), pensOf(c))
            if (c.optString("homeAway") == "home") home = side else away = side
        }
        if (home == null || away == null) return null
        val status = comp.optJSONObject("status") ?: e.optJSONObject("status")
        val state = status?.optJSONObject("type")?.optString("state").orEmpty().ifBlank { "pre" }
        val league = e.optJSONObject("league")
        val leagueName = league?.optString("name").orEmpty()
            .ifBlank { league?.optString("abbreviation").orEmpty() }
        return Match(
            id = e.optString("id"),
            time = parseTime(e.optString("date")),
            timeValid = e.optBoolean("timeValid", true),
            league = leagueName,
            state = state,
            detail = detailOf(status, state),
            home = home,
            away = away
        )
    }

    private fun detailOf(status: JSONObject?, state: String): String {
        val type = status?.optJSONObject("type")
        val name = type?.optString("name").orEmpty()
        val short = type?.optString("shortDetail").orEmpty()
        return when (state) {
            "in" -> when {
                name.contains("HALF") -> "HT"
                else -> status?.optString("displayClock").orEmpty().ifBlank { short.ifBlank { "LIVE" } }
            }
            "post" -> when {
                name.contains("PEN") -> "PEN"
                name.contains("EXTRA") || name.contains("AET") -> "AET"
                name.contains("POSTPONED") -> "PPD"
                name.contains("CANCEL") -> "CANC"
                name.contains("ABANDON") -> "ABD"
                else -> "FT"
            }
            else -> when {
                name.contains("POSTPONED") -> "PPD"
                name.contains("CANCEL") -> "CANC"
                else -> ""
            }
        }
    }

    /** The score is a plain string in some feeds and an object in others. */
    private fun scoreOf(c: JSONObject): String {
        val o = c.optJSONObject("score")
        if (o != null) {
            val d = o.optString("displayValue")
            if (d.isNotBlank()) return d
            return if (o.has("value")) o.optDouble("value").toInt().toString() else ""
        }
        val s = c.optString("score")
        return if (s == "null") "" else s
    }

    private fun pensOf(c: JSONObject): String {
        val o = c.optJSONObject("score")
        if (o != null && o.has("shootoutScore")) return o.optInt("shootoutScore").toString()
        if (c.has("shootoutScore")) return c.optInt("shootoutScore").toString()
        return ""
    }

    private fun firstLogo(team: JSONObject): String {
        val direct = team.optString("logo")
        if (direct.startsWith("http")) return direct
        return team.optJSONArray("logos")?.optJSONObject(0)?.optString("href").orEmpty()
    }

    private fun parseTime(s: String): Long = try {
        OffsetDateTime.parse(s).toInstant().toEpochMilli()
    } catch (e: Exception) {
        0L
    }
}
