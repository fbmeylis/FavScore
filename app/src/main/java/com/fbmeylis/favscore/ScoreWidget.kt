package com.fbmeylis.favscore

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.view.View
import android.widget.RemoteViews
import android.widget.RemoteViewsService

class ScoreWidget : AppWidgetProvider() {

    override fun onUpdate(ctx: Context, mgr: AppWidgetManager, ids: IntArray) {
        updateAll(ctx)
        Sched.ensurePeriodic(ctx)
        Sched.refreshNow(ctx)
    }

    override fun onReceive(ctx: Context, intent: Intent) {
        super.onReceive(ctx, intent)
        if (intent.action == ACTION_REFRESH) {
            Sched.ensurePeriodic(ctx)
            Sched.refreshNow(ctx)
        }
    }

    companion object {
        const val ACTION_REFRESH = "com.fbmeylis.favscore.REFRESH"

        fun updateAll(ctx: Context) {
            val mgr = AppWidgetManager.getInstance(ctx) ?: return
            val ids = mgr.getAppWidgetIds(ComponentName(ctx, ScoreWidget::class.java))
            if (ids == null || ids.isEmpty()) return
            for (id in ids) mgr.updateAppWidget(id, build(ctx, id))
            mgr.notifyAppWidgetViewDataChanged(ids, R.id.w_list)
        }

        private fun build(ctx: Context, id: Int): RemoteViews {
            val rv = RemoteViews(ctx.packageName, R.layout.widget)

            val svc = Intent(ctx, WidgetService::class.java)
                .putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, id)
            svc.data = Uri.parse(svc.toUri(Intent.URI_INTENT_SCHEME))
            rv.setRemoteAdapter(R.id.w_list, svc)
            rv.setEmptyView(R.id.w_list, R.id.w_empty)

            val updated = Ui.updatedLabel(ctx)
            rv.setTextViewText(R.id.w_updated, updated)
            rv.setViewVisibility(R.id.w_updated, if (updated.isEmpty()) View.GONE else View.VISIBLE)

            val refresh = PendingIntent.getBroadcast(
                ctx, 1,
                Intent(ctx, ScoreWidget::class.java).setAction(ACTION_REFRESH),
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            rv.setOnClickPendingIntent(R.id.w_refresh, refresh)
            rv.setOnClickPendingIntent(R.id.w_updated, refresh)

            val open = Intent(ctx, MainActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
            rv.setOnClickPendingIntent(
                R.id.w_title,
                PendingIntent.getActivity(
                    ctx, 2, open,
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
                )
            )
            rv.setOnClickPendingIntent(
                R.id.w_empty,
                PendingIntent.getActivity(
                    ctx, 2, open,
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
                )
            )
            // Rows fill in this template, so it has to be mutable.
            rv.setPendingIntentTemplate(
                R.id.w_list,
                PendingIntent.getActivity(
                    ctx, 3, Intent(ctx, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE
                )
            )
            return rv
        }
    }
}

class WidgetService : RemoteViewsService() {
    override fun onGetViewFactory(intent: Intent): RemoteViewsFactory = Factory(applicationContext)

    private class Factory(private val ctx: Context) : RemoteViewsFactory {
        private var items: List<Board> = emptyList()

        override fun onCreate() {}
        override fun onDestroy() {}

        override fun onDataSetChanged() {
            items = Board.sorted(Store.boards(ctx))
        }

        override fun getCount(): Int = items.size

        override fun getViewAt(position: Int): RemoteViews? {
            val b = items.getOrNull(position) ?: return null
            val rv = RemoteViews(ctx.packageName, R.layout.widget_item)
            Ui.fill(ctx, b, RemoteBinder(rv))
            rv.setOnClickFillInIntent(R.id.item_root, Intent())
            return rv
        }

        override fun getLoadingView(): RemoteViews? = null
        override fun getViewTypeCount(): Int = 1
        override fun getItemId(position: Int): Long =
            (items.getOrNull(position)?.team?.id?.hashCode() ?: position).toLong()

        override fun hasStableIds(): Boolean = true
    }
}
