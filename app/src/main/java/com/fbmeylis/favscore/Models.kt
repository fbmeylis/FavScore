package com.fbmeylis.favscore

import org.json.JSONArray
import org.json.JSONObject

data class Team(val id: String, val name: String, val abbr: String, val logo: String) {
    fun toJson(): JSONObject = JSONObject()
        .put("id", id).put("name", name).put("abbr", abbr).put("logo", logo)

    companion object {
        fun fromJson(o: JSONObject) = Team(
            o.optString("id"), o.optString("name"), o.optString("abbr"), o.optString("logo")
        )
    }
}

data class Side(
    val id: String,
    val name: String,
    val abbr: String,
    val logo: String,
    val score: String,
    val pens: String
) {
    fun toJson(): JSONObject = JSONObject()
        .put("id", id).put("name", name).put("abbr", abbr)
        .put("logo", logo).put("score", score).put("pens", pens)

    companion object {
        fun fromJson(o: JSONObject) = Side(
            o.optString("id"), o.optString("name"), o.optString("abbr"),
            o.optString("logo"), o.optString("score"), o.optString("pens")
        )
    }
}

/** state is "pre", "in" or "post". */
data class Match(
    val id: String,
    val time: Long,
    val timeValid: Boolean,
    val league: String,
    val state: String,
    val detail: String,
    val home: Side,
    val away: Side
) {
    fun toJson(): JSONObject = JSONObject()
        .put("id", id).put("time", time).put("timeValid", timeValid)
        .put("league", league).put("state", state).put("detail", detail)
        .put("home", home.toJson()).put("away", away.toJson())

    companion object {
        fun fromJson(o: JSONObject?): Match? {
            if (o == null) return null
            val h = o.optJSONObject("home") ?: return null
            val a = o.optJSONObject("away") ?: return null
            return Match(
                o.optString("id"), o.optLong("time"), o.optBoolean("timeValid", true),
                o.optString("league"), o.optString("state"), o.optString("detail"),
                Side.fromJson(h), Side.fromJson(a)
            )
        }
    }
}

data class Board(
    val team: Team,
    /** Finished matches, newest first. */
    val results: List<Match>,
    val live: Match?,
    /** Upcoming matches, soonest first. */
    val fixtures: List<Match>
) {
    val last: Match?
        get() = results.firstOrNull { it.home.score.isNotBlank() && it.detail != "PPD" && it.detail != "CANC" }
    val next: Match?
        get() = fixtures.firstOrNull()

    fun toJson(): JSONObject {
        val o = JSONObject().put("team", team.toJson())
        val r = JSONArray()
        results.forEach { r.put(it.toJson()) }
        val f = JSONArray()
        fixtures.forEach { f.put(it.toJson()) }
        o.put("results", r).put("fixtures", f)
        if (live != null) o.put("live", live.toJson())
        return o
    }

    /** True when this team is playing now or is about to kick off. */
    fun isHot(now: Long): Boolean {
        if (live != null) return true
        val n = next ?: return false
        return n.timeValid && n.time - now < 5 * 60_000L && now - n.time < 3 * 3600_000L
    }

    companion object {
        fun empty(team: Team) = Board(team, emptyList(), null, emptyList())

        private fun list(arr: JSONArray?): List<Match> {
            if (arr == null) return emptyList()
            val out = ArrayList<Match>()
            for (i in 0 until arr.length()) Match.fromJson(arr.optJSONObject(i))?.let { out.add(it) }
            return out
        }

        fun fromJson(o: JSONObject): Board? {
            val t = o.optJSONObject("team") ?: return null
            return Board(
                Team.fromJson(t),
                list(o.optJSONArray("results")),
                Match.fromJson(o.optJSONObject("live")),
                list(o.optJSONArray("fixtures"))
            )
        }

        /** Live first, then the soonest upcoming match, then the most recent result. */
        fun sorted(list: List<Board>): List<Board> = list.sortedWith(
            compareBy<Board>(
                { if (it.live != null) 0 else if (it.next != null) 1 else 2 },
                { it.next?.time ?: Long.MAX_VALUE },
                { -(it.last?.time ?: 0L) },
                { it.team.name }
            )
        )
    }
}

object Defaults {
    private fun club(id: String, name: String, abbr: String) =
        Team(id, name, abbr, "https://a.espncdn.com/i/teamlogos/soccer/500/$id.png")

    private fun nation(id: String, name: String, abbr: String) =
        Team(id, name, abbr, "https://a.espncdn.com/i/teamlogos/countries/500/${abbr.lowercase()}.png")

    /** The teams followed in the owner's Google account when the app was built. */
    val teams: List<Team> = listOf(
        club("83", "Barcelona", "BAR"),
        club("436", "Fenerbahce", "FEN"),
        club("382", "Manchester City", "MNC"),
        club("103", "AC Milan", "MIL"),
        club("124", "Borussia Dortmund", "DOR"),
        club("160", "Paris Saint-Germain", "PSG"),
        nation("465", "Türkiye", "TUR"),
        Team("7507", "Turkmenistan", "", ""),
        nation("471", "Poland", "POL"),
        nation("202", "Argentina", "ARG"),
        nation("448", "England", "ENG"),
        nation("478", "France", "FRA"),
        nation("481", "Germany", "GER"),
        nation("164", "Spain", "ESP")
    )
}
