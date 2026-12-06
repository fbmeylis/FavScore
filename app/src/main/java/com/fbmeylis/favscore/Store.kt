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
            if (b != null) b.copy(team = t) else Board(t, null, null, null)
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
}
