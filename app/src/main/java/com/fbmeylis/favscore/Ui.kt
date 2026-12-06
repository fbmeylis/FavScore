package com.fbmeylis.favscore

import android.content.Context
import android.graphics.Typeface
import android.net.Uri
import android.text.SpannableString
import android.text.Spanned
import android.text.style.StyleSpan
import android.text.format.DateFormat
import android.view.View
import android.widget.ImageView
import android.widget.RemoteViews
import android.widget.TextView
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

/** One set of binding calls that works for both the widget (RemoteViews) and the app (real Views). */
interface Binder {
    fun text(id: Int, s: CharSequence)
    fun show(id: Int, visible: Boolean)
    fun crest(id: Int, teamId: String)
    fun bg(id: Int, res: Int)
    fun color(id: Int, argb: Int)
}

class RemoteBinder(private val ctx: Context, private val rv: RemoteViews) : Binder {
    override fun text(id: Int, s: CharSequence) = rv.setTextViewText(id, s)
    override fun show(id: Int, visible: Boolean) =
        rv.setViewVisibility(id, if (visible) View.VISIBLE else View.GONE)

    // Crests are passed by address, never as bitmaps: bitmaps inside widget lists
    // can end up attached to the wrong row on some launchers.
    override fun crest(id: Int, teamId: String) {
        if (Logos.has(ctx, teamId)) {
            rv.setViewVisibility(id, View.VISIBLE)
            rv.setImageViewUri(id, Logos.uri(teamId))
        } else {
            rv.setViewVisibility(id, View.INVISIBLE)
        }
    }

    override fun bg(id: Int, res: Int) = rv.setInt(id, "setBackgroundResource", res)
    override fun color(id: Int, argb: Int) = rv.setTextColor(id, argb)
}

class ViewBinder(private val root: View) : Binder {
    override fun text(id: Int, s: CharSequence) {
        root.findViewById<TextView>(id).text = s
    }

    override fun show(id: Int, visible: Boolean) {
        root.findViewById<View>(id).visibility = if (visible) View.VISIBLE else View.GONE
    }

    override fun crest(id: Int, teamId: String) {
        val v = root.findViewById<ImageView>(id)
        val b = Logos.get(root.context, teamId)
        if (b == null) {
            v.visibility = View.INVISIBLE
        } else {
            v.visibility = View.VISIBLE
            v.setImageBitmap(b)
        }
    }

    override fun bg(id: Int, res: Int) {
        root.findViewById<View>(id).setBackgroundResource(res)
    }

    override fun color(id: Int, argb: Int) {
        root.findViewById<TextView>(id).setTextColor(argb)
    }
}

object Ui {
    fun fill(ctx: Context, b: Board, to: Binder) {
        val team = b.team
        to.text(R.id.team_name, team.name)
        to.crest(R.id.team_logo, team.id)

        // Top-right badge: LIVE, or the result of the last match
        val current = b.live ?: b.last
        when {
            b.live != null -> {
                to.show(R.id.badge, true)
                to.text(R.id.badge, "LIVE")
                to.bg(R.id.badge, R.drawable.badge_live)
            }
            current != null -> {
                val r = outcome(team, current!!)
                to.show(R.id.badge, r.isNotEmpty())
                to.text(R.id.badge, r)
                to.bg(
                    R.id.badge, when (r) {
                        "W" -> R.drawable.badge_win
                        "L" -> R.drawable.badge_loss
                        else -> R.drawable.badge_draw
                    }
                )
            }
            else -> to.show(R.id.badge, false)
        }

        // Row 1: live score or last result
        if (current != null) {
            to.show(R.id.row_last, true)
            to.text(R.id.last_label, current.detail.ifBlank { if (current.state == "in") "LIVE" else "FT" })
            to.crest(R.id.last_home_logo, current.home.id)
            to.crest(R.id.last_away_logo, current.away.id)
            to.text(R.id.last_home, current.home.abbr)
            to.text(R.id.last_away, current.away.abbr)
            to.text(R.id.last_score, scoreLine(current))
            val league = shortLeague(current.league)
            val info = if (current.state == "in") league else join(league, pastDay(current.time))
            to.text(R.id.last_info, info)
        } else {
            to.show(R.id.row_last, false)
        }

        // Row 2: next match
        val n = b.next
        to.show(R.id.row_next, true)
        if (n != null) {
            val atHome = n.home.id == team.id || n.away.id != team.id
            val opp = if (atHome) n.away else n.home
            to.show(R.id.next_label, true)
            to.show(R.id.next_logo, true)
            to.crest(R.id.next_logo, opp.id)
            to.text(R.id.next_text, (if (atHome) "vs " else "at ") + opp.name)
            to.text(R.id.next_info, join(shortLeague(n.league), futureWhen(ctx, n)))
        } else {
            to.show(R.id.next_label, b.live == null)
            to.show(R.id.next_logo, false)
            to.text(R.id.next_text, if (b.live != null) "" else if (current == null) "Loading…" else "No fixture scheduled yet")
            to.text(R.id.next_info, "")
            if (b.live != null) to.show(R.id.row_next, false)
        }
    }

    /** One line of a team's fixture list: date and competition, both sides, score or kick-off time. */
    fun fillMatch(ctx: Context, team: Team, m: Match, to: Binder) {
        val upcoming = m.state == "pre"
        to.text(R.id.m_day, if (upcoming) futureDay(m) else pastDay(m.time))
        to.text(R.id.m_league, shortLeague(m.league))
        to.crest(R.id.m_home_logo, m.home.id)
        to.crest(R.id.m_away_logo, m.away.id)
        to.text(R.id.m_home, emphasised(m.home.name, m.home.id == team.id))
        to.text(R.id.m_away, emphasised(m.away.name, m.away.id == team.id))
        to.text(R.id.m_home_score, if (upcoming) "" else m.home.score)
        to.text(R.id.m_away_score, if (upcoming) "" else m.away.score)
        val white = 0xFFFFFFFF.toInt()
        when {
            m.state == "in" -> {
                to.text(R.id.m_right, m.detail.ifBlank { "LIVE" })
                to.bg(R.id.m_right, R.drawable.badge_live)
                to.color(R.id.m_right, white)
            }
            upcoming -> {
                to.text(R.id.m_right, if (m.timeValid) clock(ctx, m.time) else "TBD")
                to.bg(R.id.m_right, 0)
                to.color(R.id.m_right, ctx.getColor(R.color.accent))
            }
            else -> {
                val r = if (m.detail == "PPD" || m.detail == "CANC" || m.detail == "ABD") "" else outcome(team, m)
                if (r.isEmpty()) {
                    to.text(R.id.m_right, m.detail)
                    to.bg(R.id.m_right, 0)
                    to.color(R.id.m_right, ctx.getColor(R.color.txt2))
                } else {
                    to.text(R.id.m_right, if (m.detail == "PEN" || m.detail == "AET") "$r·${m.detail}" else r)
                    to.bg(
                        R.id.m_right, when (r) {
                            "W" -> R.drawable.badge_win
                            "L" -> R.drawable.badge_loss
                            else -> R.drawable.badge_draw
                        }
                    )
                    to.color(R.id.m_right, white)
                }
            }
        }
    }

    private fun emphasised(name: String, strong: Boolean): CharSequence {
        if (!strong) return name
        val s = SpannableString(name)
        s.setSpan(StyleSpan(Typeface.BOLD), 0, name.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        return s
    }

    /** What to type into Google to land on this match. */
    fun searchQuery(m: Match): String {
        val base = "${m.home.name} vs ${m.away.name}"
        return if (m.state == "post" && m.time > 0L)
            base + " " + SimpleDateFormat("d MMMM yyyy", Locale.ENGLISH).format(Date(m.time))
        else base
    }

    fun searchUrl(m: Match): String = "https://www.google.com/search?q=" + Uri.encode(searchQuery(m))

    private fun join(a: String, b: String): String = when {
        a.isBlank() -> b
        b.isBlank() -> a
        else -> "$a · $b"
    }

    private fun scoreLine(m: Match): String {
        val base = "${m.home.score.ifBlank { "0" }} – ${m.away.score.ifBlank { "0" }}"
        return if (m.home.pens.isNotBlank() && m.away.pens.isNotBlank() && m.detail == "PEN")
            "$base (${m.home.pens}–${m.away.pens}p)" else base
    }

    private fun outcome(team: Team, m: Match): String {
        val h = m.home.score.toIntOrNull() ?: return ""
        val a = m.away.score.toIntOrNull() ?: return ""
        val mineIsHome = m.home.id == team.id || m.away.id != team.id
        var mine = if (mineIsHome) h else a
        var theirs = if (mineIsHome) a else h
        if (mine == theirs) {
            val hp = m.home.pens.toIntOrNull()
            val ap = m.away.pens.toIntOrNull()
            if (hp != null && ap != null && hp != ap) {
                mine = if (mineIsHome) hp else ap
                theirs = if (mineIsHome) ap else hp
            }
        }
        return when {
            mine > theirs -> "W"
            mine < theirs -> "L"
            else -> "D"
        }
    }

    fun shortLeague(name: String): String {
        val n = name.lowercase(Locale.ROOT)
        return when {
            n.isBlank() -> ""
            "champions league" in n && "uefa" in n -> "UCL"
            "europa conference" in n || "uefa conference" in n -> "UECL"
            "europa league" in n -> "UEL"
            "nations league" in n -> "Nations League"
            "world cup qualif" in n -> "WC Qualifier"
            "european championship qualif" in n || "euro qualif" in n -> "Euro Qualifier"
            "world cup" in n && "club" in n -> "Club World Cup"
            "world cup" in n -> "World Cup"
            "european championship" in n -> "Euro"
            "friendly" in n -> "Friendly"
            "premier league" in n && "english" in n -> "Premier League"
            "laliga" in n || "la liga" in n -> "LaLiga"
            "bundesliga" in n -> "Bundesliga"
            "serie a" in n -> "Serie A"
            "ligue 1" in n -> "Ligue 1"
            "super lig" in n || "süper lig" in n -> "Süper Lig"
            "copa del rey" in n -> "Copa del Rey"
            "fa cup" in n -> "FA Cup"
            "league cup" in n || "carabao" in n -> "League Cup"
            "dfb" in n -> "DFB-Pokal"
            "coppa italia" in n -> "Coppa Italia"
            "coupe de france" in n -> "Coupe de France"
            "super cup" in n || "supercopa" in n || "supercoppa" in n || "supercup" in n -> "Super Cup"
            else -> name
        }
    }

    private fun sameDay(a: Calendar, b: Calendar) =
        a.get(Calendar.YEAR) == b.get(Calendar.YEAR) && a.get(Calendar.DAY_OF_YEAR) == b.get(Calendar.DAY_OF_YEAR)

    private fun pastDay(time: Long): String {
        if (time <= 0L) return ""
        val c = Calendar.getInstance().apply { timeInMillis = time }
        val today = Calendar.getInstance()
        val yesterday = Calendar.getInstance().apply { add(Calendar.DAY_OF_YEAR, -1) }
        return when {
            sameDay(c, today) -> "Today"
            sameDay(c, yesterday) -> "Yesterday"
            else -> SimpleDateFormat("EEE d MMM", Locale.getDefault()).format(Date(time))
        }
    }

    private fun futureDay(m: Match): String {
        if (m.time <= 0L) return ""
        val c = Calendar.getInstance().apply { timeInMillis = m.time }
        val today = Calendar.getInstance()
        val tomorrow = Calendar.getInstance().apply { add(Calendar.DAY_OF_YEAR, 1) }
        val inAWeek = m.time - System.currentTimeMillis() < 6 * 24 * 3600_000L
        return when {
            sameDay(c, today) -> "Today"
            sameDay(c, tomorrow) -> "Tomorrow"
            inAWeek -> SimpleDateFormat("EEE", Locale.getDefault()).format(Date(m.time))
            else -> SimpleDateFormat("EEE d MMM", Locale.getDefault()).format(Date(m.time))
        }
    }

    private fun clock(ctx: Context, time: Long): String {
        val pattern = if (DateFormat.is24HourFormat(ctx)) "HH:mm" else "h:mm a"
        return SimpleDateFormat(pattern, Locale.getDefault()).format(Date(time))
    }

    private fun futureWhen(ctx: Context, m: Match): String {
        val day = futureDay(m)
        if (day.isEmpty() || !m.timeValid) return day
        return day + " " + clock(ctx, m.time)
    }

    fun updatedLabel(ctx: Context): String {
        val t = Store.updated(ctx)
        if (t <= 0L) return ""
        val pattern = if (DateFormat.is24HourFormat(ctx)) "HH:mm" else "h:mm a"
        return SimpleDateFormat(pattern, Locale.getDefault()).format(Date(t))
    }
}
