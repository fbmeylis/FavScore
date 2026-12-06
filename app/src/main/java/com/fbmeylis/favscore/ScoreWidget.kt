package com.fbmeylis.favscore

import android.app.Activity
import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.view.View
import android.widget.RemoteViews
import android.widget.RemoteViewsService

class ScoreWidget : AppWidgetProvider() {

    override fun onUpdate(ctx: Context, mgr: AppWidgetManager, ids: IntArray) {
        updateAll(ctx)
        Sched.ensurePeriodic(ctx)
        Sched.refreshNow(ctx)
    }

    override fun onDeleted(ctx: Context, ids: IntArray) {
        for (id in ids) Store.clearSelection(ctx, id)
    }

    override fun onReceive(ctx: Context, intent: Intent) {
        super.onReceive(ctx, intent)
        val wid = intent.getIntExtra(EXTRA_WIDGET, AppWidgetManager.INVALID_APPWIDGET_ID)
        when (intent.action) {
            ACTION_REFRESH -> {
                val mgr = AppWidgetManager.getInstance(ctx)
                if (mgr != null && wid != AppWidgetManager.INVALID_APPWIDGET_ID) {
                    val rv = RemoteViews(ctx.packageName, R.layout.widget)
                    rv.setTextViewText(R.id.w_updated, "Updating…")
                    mgr.partiallyUpdateAppWidget(wid, rv)
                }
                Sched.ensurePeriodic(ctx)
                Sched.refreshNow(ctx)
            }
            ACTION_SELECT -> {
                if (wid == AppWidgetManager.INVALID_APPWIDGET_ID) return
                select(ctx, wid, intent.getStringExtra(EXTRA_TEAM) ?: Store.ALL)
            }
            ACTION_STEP -> {
                if (wid == AppWidgetManager.INVALID_APPWIDGET_ID) return
                // Order when stepping: ALL, then each favourite, then back to ALL.
                val ring = listOf(Store.ALL) + Store.teams(ctx).map { it.id }
                val at = ring.indexOf(currentSelection(ctx, wid)).coerceAtLeast(0)
                val to = (at + intent.getIntExtra(EXTRA_DIR, 1) + ring.size) % ring.size
                select(ctx, wid, ring[to])
            }
        }
    }

    companion object {
        const val ACTION_REFRESH = "com.fbmeylis.favscore.REFRESH"
        const val ACTION_SELECT = "com.fbmeylis.favscore.SELECT"
        const val ACTION_STEP = "com.fbmeylis.favscore.STEP"
        const val EXTRA_WIDGET = "wid"
        const val EXTRA_TEAM = "team"
        const val EXTRA_DIR = "dir"

        private val SLOTS = intArrayOf(R.id.w_s0, R.id.w_s1, R.id.w_s2, R.id.w_s3, R.id.w_s4)
        private val CRESTS = intArrayOf(R.id.w_c0, R.id.w_c1, R.id.w_c2, R.id.w_c3, R.id.w_c4)
        private val LABELS = intArrayOf(R.id.w_t0, R.id.w_t1, R.id.w_t2, R.id.w_t3, R.id.w_t4)
        private val FORM = intArrayOf(R.id.w_f0, R.id.w_f1, R.id.w_f2, R.id.w_f3, R.id.w_f4)

        /** The stored choice, falling back to ALL when that team is no longer a favourite. */
        fun currentSelection(ctx: Context, wid: Int): String {
            val sel = Store.selection(ctx, wid)
            return if (sel == Store.ALL || Store.teams(ctx).any { it.id == sel }) sel else Store.ALL
        }

        fun select(ctx: Context, wid: Int, sel: String) {
            Store.setSelection(ctx, wid, sel)
            val mgr = AppWidgetManager.getInstance(ctx) ?: return
            val rv = build(ctx, wid)
            rv.setScrollPosition(R.id.w_list, 0)
            push(mgr, wid, rv)
        }

        fun updateAll(ctx: Context) {
            val mgr = AppWidgetManager.getInstance(ctx) ?: return
            val ids = mgr.getAppWidgetIds(ComponentName(ctx, ScoreWidget::class.java))
            if (ids == null || ids.isEmpty()) return
            for (id in ids) push(mgr, id, build(ctx, id))
        }

        /**
         * On Android 12+ the rows travel inside the update itself, so header and list always change
         * together. Older versions load rows through WidgetService and need a separate nudge.
         */
        private fun push(mgr: AppWidgetManager, wid: Int, rv: RemoteViews) {
            mgr.updateAppWidget(wid, rv)
            if (Build.VERSION.SDK_INT < 31) mgr.notifyAppWidgetViewDataChanged(wid, R.id.w_list)
        }

        private fun broadcast(ctx: Context, wid: Int, action: String, key: String): Intent =
            Intent(ctx, ScoreWidget::class.java)
                .setAction(action)
                .setData(Uri.parse("favscore://widget/$wid/$key"))
                .putExtra(EXTRA_WIDGET, wid)

        private fun pending(ctx: Context, i: Intent): PendingIntent = PendingIntent.getBroadcast(
            ctx, 0, i, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        private fun build(ctx: Context, wid: Int): RemoteViews {
            val rv = RemoteViews(ctx.packageName, R.layout.widget)
            val boards = Store.boards(ctx)
            val teams = boards.map { it.team }
            val sel = currentSelection(ctx, wid)
            val selIndex = teams.indexOfFirst { it.id == sel }
            val board = boards.getOrNull(selIndex)

            // Team picker: a window of five crests that follows the selected team.
            val start = if (selIndex < 0) 0 else (selIndex - 2).coerceIn(0, maxOf(0, teams.size - SLOTS.size))
            for (i in SLOTS.indices) {
                val t = teams.getOrNull(start + i)
                if (t == null) {
                    rv.setViewVisibility(SLOTS[i], View.INVISIBLE)
                    continue
                }
                rv.setViewVisibility(SLOTS[i], View.VISIBLE)
                rv.setInt(SLOTS[i], "setBackgroundResource", if (t.id == sel) R.drawable.slot_sel else 0)
                val crest = Logos.get(ctx, t.id)
                if (crest != null) {
                    rv.setViewVisibility(CRESTS[i], View.VISIBLE)
                    rv.setImageViewBitmap(CRESTS[i], crest)
                    rv.setTextViewText(LABELS[i], "")
                } else {
                    rv.setViewVisibility(CRESTS[i], View.INVISIBLE)
                    rv.setTextViewText(LABELS[i], t.abbr.ifBlank { t.name.take(3).uppercase() })
                }
                rv.setOnClickPendingIntent(
                    SLOTS[i],
                    pending(ctx, broadcast(ctx, wid, ACTION_SELECT, "select/${t.id}").putExtra(EXTRA_TEAM, t.id))
                )
            }
            val all = board == null
            rv.setInt(R.id.w_all, "setBackgroundResource", if (all) R.drawable.chip_sel else R.drawable.chip)
            rv.setTextColor(R.id.w_all, ctx.getColor(if (all) R.color.on_accent else R.color.txt))
            rv.setOnClickPendingIntent(
                R.id.w_all,
                pending(ctx, broadcast(ctx, wid, ACTION_SELECT, "select/all").putExtra(EXTRA_TEAM, Store.ALL))
            )
            rv.setOnClickPendingIntent(
                R.id.w_prev, pending(ctx, broadcast(ctx, wid, ACTION_STEP, "step/prev").putExtra(EXTRA_DIR, -1))
            )
            rv.setOnClickPendingIntent(
                R.id.w_next, pending(ctx, broadcast(ctx, wid, ACTION_STEP, "step/next").putExtra(EXTRA_DIR, 1))
            )

            hero(ctx, rv, boards, board)

            val updated = Ui.updatedLabel(ctx)
            rv.setTextViewText(R.id.w_updated, updated)
            val refresh = pending(ctx, broadcast(ctx, wid, ACTION_REFRESH, "refresh"))
            rv.setOnClickPendingIntent(R.id.w_refresh, refresh)
            rv.setOnClickPendingIntent(R.id.w_updated, refresh)

            val open = PendingIntent.getActivity(
                ctx, 0,
                Intent(ctx, MainActivity::class.java)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP),
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            rv.setOnClickPendingIntent(R.id.w_title, open)
            rv.setOnClickPendingIntent(R.id.w_hero_crest, open)
            rv.setOnClickPendingIntent(R.id.w_empty, open)

            if (Build.VERSION.SDK_INT >= 31) {
                val items = RemoteViews.RemoteCollectionItems.Builder()
                    .setHasStableIds(false)
                    .setViewTypeCount(3)
                Rows.build(ctx, wid).forEachIndexed { i, row -> items.addItem(i.toLong(), row) }
                rv.setRemoteAdapter(R.id.w_list, items.build())
            } else {
                val svc = Intent(ctx, WidgetService::class.java).putExtra(EXTRA_WIDGET, wid)
                svc.data = Uri.parse("favscore://list/$wid")
                rv.setRemoteAdapter(R.id.w_list, svc)
            }
            rv.setEmptyView(R.id.w_list, R.id.w_empty)

            // Rows add their own address to this template, so it has to be mutable.
            rv.setPendingIntentTemplate(
                R.id.w_list,
                PendingIntent.getActivity(
                    ctx, 1000 + wid,
                    Intent(ctx, RouterActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE
                )
            )
            return rv
        }

        /** The banner under the picker: who is selected, what is next, and recent form. */
        private fun hero(ctx: Context, rv: RemoteViews, boards: List<Board>, board: Board?) {
            if (board == null) {
                rv.setViewVisibility(R.id.w_hero_crest, View.GONE)
                rv.setViewVisibility(R.id.w_form, View.GONE)
                rv.setTextViewText(R.id.w_title, "All my teams")
                val live = boards.count { it.live != null }
                val soonest = boards.mapNotNull { it.next }.minByOrNull { it.time }
                rv.setTextViewText(
                    R.id.w_sub, when {
                        live == 1 -> "1 team playing now"
                        live > 1 -> "$live teams playing now"
                        soonest != null -> "Next: ${soonest.home.abbr} v ${soonest.away.abbr} · ${Ui.futureWhen(ctx, soonest)}"
                        else -> "${boards.size} teams"
                    }
                )
                return
            }
            val t = board.team
            val crest = Logos.get(ctx, t.id)
            if (crest != null) {
                rv.setViewVisibility(R.id.w_hero_crest, View.VISIBLE)
                rv.setImageViewBitmap(R.id.w_hero_crest, crest)
            } else {
                rv.setViewVisibility(R.id.w_hero_crest, View.GONE)
            }
            rv.setTextViewText(R.id.w_title, t.name)
            val live = board.live
            val next = board.next
            rv.setTextViewText(
                R.id.w_sub, when {
                    live != null -> "LIVE ${live.detail} · ${live.home.abbr} ${Ui.scoreLine(live)} ${live.away.abbr}"
                    next != null -> {
                        val home = next.home.id == t.id || next.away.id != t.id
                        val opp = if (home) next.away else next.home
                        (if (home) "vs " else "at ") + opp.name + " · " + Ui.futureWhen(ctx, next)
                    }
                    else -> "No upcoming match scheduled yet"
                }
            )
            // Form: the last five results, oldest on the left.
            val form = board.results.map { Ui.outcome(t, it) }.filter { it.isNotEmpty() }.take(FORM.size).reversed()
            rv.setViewVisibility(R.id.w_form, if (form.isEmpty()) View.GONE else View.VISIBLE)
            for (i in FORM.indices) {
                val r = form.getOrNull(i)
                if (r == null) {
                    rv.setViewVisibility(FORM[i], View.GONE)
                    continue
                }
                rv.setViewVisibility(FORM[i], View.VISIBLE)
                rv.setTextViewText(FORM[i], r)
                rv.setInt(
                    FORM[i], "setBackgroundResource", when (r) {
                        "W" -> R.drawable.badge_win
                        "L" -> R.drawable.badge_loss
                        else -> R.drawable.badge_draw
                    }
                )
            }
        }
    }
}

/** Invisible hop for taps on list rows: picks a team, or opens the match in Google. */
class RouterActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        try {
            val uri: Uri = intent?.data ?: Uri.EMPTY
            when (uri.path) {
                "/team" -> {
                    val wid = uri.getQueryParameter("w")?.toIntOrNull()
                    val id = uri.getQueryParameter("id")
                    if (wid != null && id != null) ScoreWidget.select(applicationContext, wid, id)
                }
                "/search" -> {
                    val url = uri.getQueryParameter("url")
                    if (url != null && url.startsWith("https://www.google.com/search?")) {
                        startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                    }
                }
            }
        } catch (e: Exception) {
            // nothing sensible to show from an invisible screen
        }
        finish()
    }
}

/** Builds the list rows for one widget: the overview cards, or one team's matches. */
object Rows {
    private sealed class Row {
        class Card(val board: Board) : Row()
        class Head(val title: String) : Row()
        class Game(val team: Team, val match: Match) : Row()
    }

    fun build(ctx: Context, wid: Int): List<RemoteViews> {
        val boards = Store.boards(ctx)
        val sel = ScoreWidget.currentSelection(ctx, wid)
        val board = boards.firstOrNull { it.team.id == sel }
        val rows = if (board == null) Board.sorted(boards).map { Row.Card(it) } else timeline(board)
        return rows.map { view(ctx, wid, it) }
    }

    /** Latest results on top, then what is coming up, then older results. */
    private fun timeline(b: Board): List<Row> {
        val out = ArrayList<Row>()
        val t = b.team
        if (b.live != null) {
            out.add(Row.Head("LIVE NOW"))
            out.add(Row.Game(t, b.live))
        }
        val latest = b.results.take(if (b.live != null) 1 else 2)
        val earlier = b.results.drop(latest.size)
        if (latest.isNotEmpty()) {
            out.add(Row.Head(if (latest.size == 1) "LAST MATCH" else "LAST MATCHES"))
            latest.forEach { out.add(Row.Game(t, it)) }
        }
        out.add(Row.Head(if (b.fixtures.isEmpty()) "NO UPCOMING MATCHES SCHEDULED YET" else "UPCOMING"))
        b.fixtures.forEach { out.add(Row.Game(t, it)) }
        if (earlier.isNotEmpty()) {
            out.add(Row.Head("EARLIER RESULTS"))
            earlier.forEach { out.add(Row.Game(t, it)) }
        }
        return out
    }

    private fun view(ctx: Context, wid: Int, row: Row): RemoteViews = when (row) {
        is Row.Card -> {
            val rv = RemoteViews(ctx.packageName, R.layout.widget_item)
            Ui.fill(ctx, row.board, RemoteBinder(ctx, rv))
            val to = Uri.parse("favscore://open/team").buildUpon()
                .appendQueryParameter("w", wid.toString())
                .appendQueryParameter("id", row.board.team.id)
                .build()
            rv.setOnClickFillInIntent(R.id.item_root, Intent().setData(to))
            rv
        }
        is Row.Head -> {
            val rv = RemoteViews(ctx.packageName, R.layout.widget_header)
            rv.setTextViewText(R.id.h_title, row.title)
            rv
        }
        is Row.Game -> {
            val rv = RemoteViews(ctx.packageName, R.layout.widget_match)
            Ui.fillMatch(ctx, row.team, row.match, RemoteBinder(ctx, rv))
            val to = Uri.parse("favscore://open/search").buildUpon()
                .appendQueryParameter("url", Ui.searchUrl(row.match))
                .build()
            rv.setOnClickFillInIntent(R.id.match_root, Intent().setData(to))
            rv
        }
    }
}

/** Only used below Android 12, where rows cannot be sent inside the widget update. */
class WidgetService : RemoteViewsService() {
    override fun onGetViewFactory(intent: Intent): RemoteViewsFactory = Factory(
        applicationContext,
        intent.getIntExtra(ScoreWidget.EXTRA_WIDGET, AppWidgetManager.INVALID_APPWIDGET_ID)
    )

    private class Factory(private val ctx: Context, private val wid: Int) : RemoteViewsFactory {
        private var rows: List<RemoteViews> = emptyList()

        override fun onCreate() {}
        override fun onDestroy() {}

        override fun onDataSetChanged() {
            rows = Rows.build(ctx, wid)
        }

        override fun getCount(): Int = rows.size
        override fun getViewAt(position: Int): RemoteViews? = rows.getOrNull(position)
        override fun getLoadingView(): RemoteViews? = null
        override fun getViewTypeCount(): Int = 3
        override fun getItemId(position: Int): Long = position.toLong()
        override fun hasStableIds(): Boolean = false
    }
}
