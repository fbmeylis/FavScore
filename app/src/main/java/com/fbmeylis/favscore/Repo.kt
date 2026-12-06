package com.fbmeylis.favscore

import android.content.ContentProvider
import android.content.ContentValues
import android.content.Context
import android.database.Cursor
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.util.LruCache
import java.io.File
import java.io.FileNotFoundException
import java.io.FileOutputStream
import java.util.concurrent.Callable
import java.util.concurrent.Executors

/** Team crests, downloaded once, shrunk and kept on disk. */
object Logos {
    private const val AUTHORITY = "com.fbmeylis.favscore.logos"
    private val mem = LruCache<String, Bitmap>(120)

    fun file(ctx: Context, id: String): File {
        val dir = File(ctx.filesDir, "crests")
        if (!dir.exists()) dir.mkdirs()
        return File(dir, "$id.png")
    }

    fun has(ctx: Context, id: String): Boolean {
        if (id.isBlank()) return false
        val f = file(ctx, id)
        return f.exists() && f.length() > 0L
    }

    /** Address the home screen uses to load a crest straight from this app (see LogoProvider). */
    fun uri(id: String): Uri = Uri.parse("content://$AUTHORITY/$id.png")

    fun get(ctx: Context, id: String): Bitmap? {
        if (!has(ctx, id)) return null
        mem.get(id)?.let { return it }
        val b = BitmapFactory.decodeFile(file(ctx, id).path) ?: return null
        mem.put(id, b)
        return b
    }

    /** ESPN's image resizer keeps downloads small; falls back to the original address. */
    private fun small(url: String): String {
        val marker = "espncdn.com/i/"
        val i = url.indexOf(marker)
        if (i < 0) return url
        val path = url.substring(i + "espncdn.com".length).substringBefore("?")
        return "https://a.espncdn.com/combiner/i?img=$path&w=96&h=96"
    }

    private fun download(url: String): Bitmap? = try {
        val raw = Espn.bytes(url)
        BitmapFactory.decodeByteArray(raw, 0, raw.size)
    } catch (e: Exception) {
        null
    }

    /** Returns true when a new crest was saved. */
    fun ensure(ctx: Context, id: String, url: String): Boolean {
        if (id.isBlank() || !id.all { it.isLetterOrDigit() }) return false
        if (has(ctx, id)) return false
        val src = url.ifBlank { "https://a.espncdn.com/i/teamlogos/soccer/500/$id.png" }
        val full = download(small(src)) ?: download(src) ?: return false
        return try {
            val scale = 96f / maxOf(full.width, full.height)
            val out = if (scale < 1f) Bitmap.createScaledBitmap(
                full,
                (full.width * scale).toInt().coerceAtLeast(1),
                (full.height * scale).toInt().coerceAtLeast(1),
                true
            ) else full
            val tmp = File(file(ctx, id).path + ".tmp")
            FileOutputStream(tmp).use { out.compress(Bitmap.CompressFormat.PNG, 100, it) }
            tmp.renameTo(file(ctx, id))
        } catch (e: Exception) {
            false
        }
    }
}

/** Read-only access to the saved crests, so the widget can show them by address. */
class LogoProvider : ContentProvider() {
    override fun onCreate(): Boolean = true

    override fun getType(uri: Uri): String = "image/png"

    override fun openFile(uri: Uri, mode: String): ParcelFileDescriptor {
        val id = (uri.lastPathSegment ?: "").removeSuffix(".png")
        val ctx = context
        if (ctx == null || id.isEmpty() || !id.all { it.isLetterOrDigit() }) throw FileNotFoundException(uri.toString())
        val f = Logos.file(ctx, id)
        if (!f.exists()) throw FileNotFoundException(uri.toString())
        return ParcelFileDescriptor.open(f, ParcelFileDescriptor.MODE_READ_ONLY)
    }

    override fun query(
        uri: Uri, projection: Array<out String>?, selection: String?,
        selectionArgs: Array<out String>?, sortOrder: String?
    ): Cursor? = null

    override fun insert(uri: Uri, values: ContentValues?): Uri? = null
    override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?): Int = 0
    override fun update(
        uri: Uri, values: ContentValues?, selection: String?, selectionArgs: Array<out String>?
    ): Int = 0
}

object Repo {
    private val lock = Any()
    private const val KEEP = 8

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
        val merged = current.map { t -> byId[t.id] ?: Board.empty(t) }
        val known = merged.associate { it.team.id to it.team }
        if (current.any { known[it.id] != it }) Store.saveTeams(app, merged.map { it.team })
        Store.saveBoards(app, merged, stamp = anyOk)
        ScoreWidget.updateAll(app)

        // Crests: favourites first, then every opponent that appears in a list.
        val wanted = LinkedHashMap<String, String>()
        for (b in merged) wanted[b.team.id] = b.team.logo
        for (b in merged) {
            for (m in listOfNotNull(b.live) + b.results + b.fixtures) {
                if (!wanted.containsKey(m.home.id)) wanted[m.home.id] = m.home.logo
                if (!wanted.containsKey(m.away.id)) wanted[m.away.id] = m.away.logo
            }
        }
        val missing = wanted.filter { !Logos.has(app, it.key) }
        if (missing.isNotEmpty()) {
            val pool2 = Executors.newFixedThreadPool(6)
            var added = false
            try {
                val jobs = missing.map { (id, url) -> pool2.submit(Callable { Logos.ensure(app, id, url) }) }
                for (j in jobs) {
                    try {
                        if (j.get()) added = true
                    } catch (e: Exception) {
                    }
                }
            } finally {
                pool2.shutdown()
            }
            if (added) ScoreWidget.updateAll(app)
        }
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
        val past = try {
            Espn.schedule(t.id, false)
        } catch (e: Exception) {
            failures++
            emptyList()
        }
        val future = try {
            Espn.schedule(t.id, true)
        } catch (e: Exception) {
            failures++
            emptyList()
        }
        if (failures == 2) throw java.io.IOException("no data for ${t.id}")

        val now = System.currentTimeMillis()
        val all = (past + future).distinctBy { it.id }.map { m ->
            val maybeLive = m.state == "in" ||
                (m.state == "pre" && m.timeValid && m.time - now < 2 * 60_000L && now - m.time < 3 * 3600_000L)
            if (maybeLive) Espn.fresh(m) else m
        }
        val live = all.firstOrNull { it.state == "in" }
        val results = all.filter { it.state == "post" && it.time <= now + 3600_000L }
            .sortedByDescending { it.time }.take(KEEP)
        val fixtures = all.filter { it.state == "pre" && it.detail.isBlank() && it.time > now - 3 * 3600_000L }
            .sortedBy { it.time }.take(KEEP)
        return Board(t, results, live, fixtures)
    }
}
