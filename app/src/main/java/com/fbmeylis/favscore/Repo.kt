package com.fbmeylis.favscore

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.LruCache
import java.io.File
import java.io.FileOutputStream
import java.util.concurrent.Callable
import java.util.concurrent.Executors

/** Team crests, downloaded once, shrunk and kept on disk. */
object Logos {
    private val mem = LruCache<String, Bitmap>(80)

    private fun file(ctx: Context, id: String): File {
        val dir = File(ctx.filesDir, "logos")
        if (!dir.exists()) dir.mkdirs()
        return File(dir, "$id.png")
    }

    fun get(ctx: Context, id: String): Bitmap? {
        if (id.isBlank()) return null
        mem.get(id)?.let { return it }
        val f = file(ctx, id)
        if (!f.exists() || f.length() == 0L) return null
        val b = BitmapFactory.decodeFile(f.path) ?: return null
        mem.put(id, b)
        return b
    }

    fun ensure(ctx: Context, id: String, url: String) {
        if (id.isBlank()) return
        val f = file(ctx, id)
        if (f.exists() && f.length() > 0L) return
        val src = url.ifBlank { "https://a.espncdn.com/i/teamlogos/soccer/500/$id.png" }
        try {
            val raw = Espn.bytes(src)
            val full = BitmapFactory.decodeByteArray(raw, 0, raw.size) ?: return
            val w = 96
            val h = (96f * full.height / full.width).toInt().coerceIn(1, 192)
            val small = Bitmap.createScaledBitmap(full, w, h, true)
            FileOutputStream(f).use { small.compress(Bitmap.CompressFormat.PNG, 100, it) }
        } catch (e: Exception) {
            // no crest: the row simply shows without one
        }
    }
}

object Repo {
    private val lock = Any()

    /**
     * Fetches fresh data and updates the widget.
     * With hotOnly = true only teams that are playing (or about to) are re-fetched.
     */
    fun refresh(ctx: Context, hotOnly: Boolean = false): List<Board> = synchronized(lock) {
        val app = ctx.applicationContext
        val old = Store.boards(app)
        val now = System.currentTimeMillis()
        val pool = Executors.newFixedThreadPool(4)
        var anyOk = false
        val fresh = try {
            val jobs = old.map { b ->
                pool.submit(Callable {
                    if (hotOnly && !b.isHot(now)) b to true
                    else try {
                        build(b.team) to true
                    } catch (e: Exception) {
                        b to false
                    }
                })
            }
            jobs.map {
                val (b, ok) = it.get()
                if (ok) anyOk = true
                b
            }
        } finally {
            pool.shutdown()
        }

        // Teams may have been edited while we were fetching: keep only current favourites.
        val current = Store.teams(app)
        val byId = fresh.associateBy { it.team.id }
        val merged = current.map { t -> byId[t.id] ?: Board(t, null, null, null) }
        val known = merged.associate { it.team.id to it.team }
        if (current.any { known[it.id] != it }) Store.saveTeams(app, merged.map { it.team })
        Store.saveBoards(app, merged, stamp = anyOk)

        val pool2 = Executors.newFixedThreadPool(4)
        try {
            val wanted = LinkedHashMap<String, String>()
            for (b in merged) {
                wanted[b.team.id] = b.team.logo
                for (m in listOfNotNull(b.live, b.last, b.next)) {
                    if (!wanted.containsKey(m.home.id)) wanted[m.home.id] = m.home.logo
                    if (!wanted.containsKey(m.away.id)) wanted[m.away.id] = m.away.logo
                }
            }
            wanted.map { (id, url) -> pool2.submit { Logos.ensure(app, id, url) } }.forEach {
                try {
                    it.get()
                } catch (e: Exception) {
                }
            }
        } finally {
            pool2.shutdown()
        }

        ScoreWidget.updateAll(app)
        merged
    }

    private fun build(team: Team): Board {
        var t = team
        if (t.logo.isBlank() || t.abbr.isBlank()) {
            try {
                Espn.teamInfo(t.id)?.let { t = it }
            } catch (e: Exception) {
            }
        }
        var failures = 0
        val results = try {
            Espn.schedule(t.id, false)
        } catch (e: Exception) {
            failures++
            emptyList()
        }
        val fixtures = try {
            Espn.schedule(t.id, true)
        } catch (e: Exception) {
            failures++
            emptyList()
        }
        if (failures == 2) throw java.io.IOException("no data for ${t.id}")

        val now = System.currentTimeMillis()
        val all = (results + fixtures).distinctBy { it.id }.map { m ->
            val maybeLive = m.state == "in" ||
                (m.state == "pre" && m.timeValid && m.time - now < 2 * 60_000L && now - m.time < 3 * 3600_000L)
            if (maybeLive) Espn.fresh(m) else m
        }
        val live = all.firstOrNull { it.state == "in" }
        val last = all.filter { it.state == "post" && it.time <= now + 3600_000L }.maxByOrNull { it.time }
        val next = all.filter { it.state == "pre" && it.detail.isBlank() && it.time > now - 3 * 3600_000L }
            .minByOrNull { it.time }
        return Board(t, last, live, next)
    }
}
