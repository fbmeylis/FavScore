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
                    rv.setTextViewText(R.id.w_sub, "Updating…")
                    mgr.partiallyUpdateAppWidget(wid, rv)
                }
                Sched.ensurePeriodic(ctx)
                Sched.refreshNow(ctx)
            }
            ACTION_SELECT -> {
                if (wid == AppWidgetManager.INVALID_APPWIDGET_ID) return
                select(ctx, wid, intent.getStringExtra(EXTRA_TEAM) ?: Store.ALL)
            }
        }
    }

    companion object {
        const val ACTION_REFRESH = "com.fbmeylis.favscore.REFRESH"
        const val ACTION_SELECT = "com.fbmeylis.favscore.SELECT"
        const val EXTRA_WIDGET = "wid"
        const val EXTRA_TEAM = "team"
        const val EXTRA_KIND = "kind"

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
         * On Android 12+ the rows travel inside the update itself, so rail, banner and list always
         * change together. Older versions load rows through WidgetService and need a separate nudge.
         */
        private fun push(mgr: AppWidgetManager, wid: Int, rv: RemoteViews) {
            mgr.updateAppWidget(wid, rv)
            if (Build.VERSION.SDK_INT < 31) {
                mgr.notifyAppWidgetViewDataChanged(wid, R.id.w_rail)
                mgr.notifyAppWidgetViewDataChanged(wid, R.id.w_list)
            }
        }

        private fun broadcast(ctx: Context, wid: Int, action: String, key: String): Intent =
            Intent(ctx, ScoreWidget::class.java)
                .setAction(action)
                .setData(Uri.parse("favscore://widget/$wid/$key"))
                .putExtra(EXTRA_WIDGET, wid)

        private fun build(ctx: Context, wid: Int): RemoteViews {
            val rv = RemoteViews(ctx.packageName, R.layout.widget)
            val boards = Store.boards(ctx)
            val sel = currentSelection(ctx, wid)
            val board = boards.firstOrNull { it.team.id == sel }

            Ui.hero(ctx, boards, board, RemoteBinder(ctx, rv))
            rv.setOnClickPendingIntent(
                R.id.w_refresh,
                PendingIntent.getBroadcast(
                    ctx, 0, broadcast(ctx, wid, ACTION_REFRESH, "refresh"),
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
                )
            )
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
                rv.setRemoteAdapter(R.id.w_rail, pack(Rows.rail(ctx, wid), 1))
                rv.setRemoteAdapter(R.id.w_list, pack(Rows.board(ctx, wid), 2))
            } else {
                for ((view, kind) in listOf(R.id.w_rail to "rail", R.id.w_list to "board")) {
                    val svc = Intent(ctx, WidgetService::class.java)
                        .putExtra(EXTRA_WIDGET, wid).putExtra(EXTRA_KIND, kind)
                    svc.data = Uri.parse("favscore://list/$wid/$kind")
                    rv.setRemoteAdapter(view, svc)
                }
            }
            rv.setEmptyView(R.id.w_list, R.id.w_empty)

            // Rows add their own details to these templates, so they have to be mutable.
            rv.setPendingIntentTemplate(
                R.id.w_rail,
                PendingIntent.getBroadcast(
                    ctx, 0, broadcast(ctx, wid, ACTION_SELECT, "select"),
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE
                )
            )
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

        private fun pack(rows: List<RemoteViews>, viewTypes: Int): RemoteViews.RemoteCollectionItems {
            val items = RemoteViews.RemoteCollectionItems.Builder()
                .setHasStableIds(false)
                .setViewTypeCount(viewTypes)
            rows.forEachIndexed { i, row -> items.addItem(i.toLong(), row) }
            return items.build()
        }
    }
}

/** Invisible hop for taps on a match: opens it in Google. */
class RouterActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        try {
            val uri: Uri = intent?.data ?: Uri.EMPTY
            if (uri.path == "/search") {
                val url = uri.getQueryParameter("url")
                if (url != null && url.startsWith("https://www.google.com/search?")) {
                    startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                }
            }
        } catch (e: Exception) {
            // nothing sensible to show from an invisible screen
        }
        finish()
    }
}

/** Builds the widget's two lists: the crest rail and the board of matches. */
object Rows {
    fun rail(ctx: Context, wid: Int): List<RemoteViews> {
        val sel = ScoreWidget.currentSelection(ctx, wid)
        val out = ArrayList<RemoteViews>()
        out.add(railItem(ctx, Store.ALL, "All", null, sel == Store.ALL))
        for (t in Store.teams(ctx)) {
            out.add(railItem(ctx, t.id, t.abbr.ifBlank { t.name.take(3).uppercase() }, t, t.id == sel))
        }
        return out
    }

    private fun railItem(ctx: Context, id: String, label: String, team: Team?, selected: Boolean): RemoteViews {
        val rv = RemoteViews(ctx.packageName, R.layout.widget_rail)
        val crest = if (team == null) null else Logos.get(ctx, team.id)
        if (crest != null) {
            rv.setViewVisibility(R.id.r_crest, View.VISIBLE)
            rv.setImageViewBitmap(R.id.r_crest, crest)
            rv.setTextViewText(R.id.r_label, "")
        } else {
            rv.setViewVisibility(R.id.r_crest, View.INVISIBLE)
            rv.setTextViewText(R.id.r_label, label)
        }
        val allSelected = team == null && selected
        rv.setInt(
            R.id.r_root, "setBackgroundResource", when {
                allSelected -> R.drawable.chip_sel
                selected -> R.drawable.slot_sel
                team == null -> R.drawable.chip
                else -> 0
            }
        )
        rv.setTextColor(R.id.r_label, ctx.getColor(if (allSelected) R.color.on_accent else R.color.txt))
        rv.setOnClickFillInIntent(R.id.r_root, Intent().putExtra(ScoreWidget.EXTRA_TEAM, id))
        return rv
    }

    fun board(ctx: Context, wid: Int): List<RemoteViews> {
        val rows = Feed.rows(Store.boards(ctx), ScoreWidget.currentSelection(ctx, wid))
        val out = ArrayList<RemoteViews>()
        for (row in rows) {
            when (row) {
                is Row.Head -> out.add(head(ctx, row.title))
                is Row.Game -> {
                    val rv = RemoteViews(ctx.packageName, R.layout.widget_match)
                    Ui.fillMatch(ctx, row.team, row.match, RemoteBinder(ctx, rv))
                    val to = Uri.parse("favscore://open/search").buildUpon()
                        .appendQueryParameter("url", Ui.searchUrl(row.match))
                        .build()
                    rv.setOnClickFillInIntent(R.id.match_root, Intent().setData(to))
                    out.add(rv)
                }
            }
        }
        val updated = Ui.updatedLabel(ctx)
        if (out.isNotEmpty() && updated.isNotEmpty()) out.add(head(ctx, "Updated $updated"))
        return out
    }

    private fun head(ctx: Context, title: String): RemoteViews {
        val rv = RemoteViews(ctx.packageName, R.layout.widget_header)
        rv.setTextViewText(R.id.h_title, title)
        return rv
    }
}

/** Only used below Android 12, where rows cannot be sent inside the widget update. */
class WidgetService : RemoteViewsService() {
    override fun onGetViewFactory(intent: Intent): RemoteViewsFactory = Factory(
        applicationContext,
        intent.getIntExtra(ScoreWidget.EXTRA_WIDGET, AppWidgetManager.INVALID_APPWIDGET_ID),
        intent.getStringExtra(ScoreWidget.EXTRA_KIND) == "rail"
    )

    private class Factory(
        private val ctx: Context, private val wid: Int, private val rail: Boolean
    ) : RemoteViewsFactory {
        private var rows: List<RemoteViews> = emptyList()

        override fun onCreate() {}
        override fun onDestroy() {}

        override fun onDataSetChanged() {
            rows = if (rail) Rows.rail(ctx, wid) else Rows.board(ctx, wid)
        }

        override fun getCount(): Int = rows.size
        override fun getViewAt(position: Int): RemoteViews? = rows.getOrNull(position)
        override fun getLoadingView(): RemoteViews? = null
        override fun getViewTypeCount(): Int = if (rail) 1 else 2
        override fun getItemId(position: Int): Long = position.toLong()
        override fun hasStableIds(): Boolean = false
    }
}
