package com.fbmeylis.favscore

import android.content.Context
import android.content.SharedPreferences
import org.json.JSONArray

/** Favourite teams and the last fetched scoreboard, kept in SharedPreferences. */
object Store {
    private fun prefs(ctx: Context): SharedPreferences =
        ctx.applicationContext.getSharedPreferences("favscore", Context.MODE_PRIVATE)

    fun teams(ctx: Context): List<Team> {
        val raw = prefs(ctx).getString("teams", null) ?: return Defaults.teams
        return try {
            val arr = JSONArray(raw)
            (0 until arr.length()).map { Team.fromJson(arr.getJSONObject(it)) }
        } catch (e: Exception) {
            Defaults.teams
        }
    }

    fun saveTeams(ctx: Context, teams: List<Team>) {
        val arr = JSONArray()
        teams.forEach { arr.put(it.toJson()) }
        prefs(ctx).edit().putString("teams", arr.toString()).apply()
    }

    /** One board per favourite team, in favourites order; teams not fetched yet get an empty board. */
    fun boards(ctx: Context): List<Board> {
        val saved = HashMap<String, Board>()
        try {
            val raw = prefs(ctx).getString("boards", null)
            if (raw != null) {
                val arr = JSONArray(raw)
                for (i in 0 until arr.length()) {
                    val b = Board.fromJson(arr.getJSONObject(i))
                    if (b != null) saved[b.team.id] = b
                }
            }
        } catch (e: Exception) {
            // corrupt cache: fall through with what we have
        }
        return teams(ctx).map { t ->
            val b = saved[t.id]
            if (b != null) b.copy(team = t) else Board.empty(t)
        }
    }

    fun saveBoards(ctx: Context, boards: List<Board>, stamp: Boolean) {
        val arr = JSONArray()
        boards.forEach { arr.put(it.toJson()) }
        val e = prefs(ctx).edit().putString("boards", arr.toString())
        if (stamp) e.putLong("updated", System.currentTimeMillis())
        e.apply()
    }

    fun updated(ctx: Context): Long = prefs(ctx).getLong("updated", 0L)

    /** Which team a given widget shows: a team id, or "all" for the overview. */
    fun selection(ctx: Context, widgetId: Int): String =
        prefs(ctx).getString("sel_$widgetId", null) ?: ALL

    fun setSelection(ctx: Context, widgetId: Int, sel: String) {
        prefs(ctx).edit().putString("sel_$widgetId", sel).apply()
    }

    fun clearSelection(ctx: Context, widgetId: Int) {
        prefs(ctx).edit().remove("sel_$widgetId").apply()
    }

    /** The team shown when the app itself is opened. */
    fun appSelection(ctx: Context): String = prefs(ctx).getString("app_sel", null) ?: ALL

    fun setAppSelection(ctx: Context, sel: String) {
        prefs(ctx).edit().putString("app_sel", sel).apply()
    }

    const val ALL = "all"
}
