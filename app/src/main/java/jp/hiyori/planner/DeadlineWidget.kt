package jp.hiyori.planner

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.util.Log
import android.widget.RemoteViews
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.time.LocalDate

internal const val openDeadlinesAction = "jp.hiyori.planner.OPEN_DEADLINES"
internal const val widgetEntryId = "entryId"

class DeadlineWidget : AppWidgetProvider() {
    override fun onUpdate(context: Context, manager: AppWidgetManager, ids: IntArray) {
        val pending = goAsync()
        scope.launch {
            try {
                refresh(context)
            } finally {
                pending.finish()
            }
        }
    }

    override fun onAppWidgetOptionsChanged(
        context: Context, manager: AppWidgetManager, id: Int, options: android.os.Bundle,
    ) {
        onUpdate(context, manager, intArrayOf(id))
    }

    companion object {
        private val scope = CoroutineScope(Dispatchers.IO)
        private val updates = Mutex()

        internal fun requestRefresh(context: Context) {
            val app = context.applicationContext
            scope.launch { refresh(app) }
        }

        private suspend fun refresh(context: Context) = updates.withLock {
            try {
                val manager = AppWidgetManager.getInstance(context)
                val ids = manager.getAppWidgetIds(ComponentName(context, DeadlineWidget::class.java))
                if (ids.isEmpty()) return@withLock
                val dao = (context.applicationContext as PlannerApplication).database.planner()
                val entries = dao.upcomingDeadlines(7)
                val today = LocalDate.now().toEpochDay()
                ids.forEach { id ->
                    val height = manager.getAppWidgetOptions(id).getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_HEIGHT, 140)
                    val limit = ((height - 38) / 42).coerceIn(1, 7)
                    val views = RemoteViews(context.packageName, R.layout.deadline_widget)
                    views.setOnClickPendingIntent(R.id.widget_title, openApp(context))
                    views.removeAllViews(R.id.widget_rows)
                    if (entries.isEmpty()) {
                        val row = RemoteViews(context.packageName, R.layout.deadline_widget_row)
                        row.setTextViewText(R.id.widget_task_title, "締切がある未完了タスクはありません")
                        row.setTextViewText(R.id.widget_task_date, "")
                        row.setOnClickPendingIntent(R.id.widget_row, openApp(context))
                        views.addView(R.id.widget_rows, row)
                    }
                    entries.take(limit).forEach { entry ->
                        val day = checkNotNull(entry.deadline)
                        val row = RemoteViews(context.packageName, R.layout.deadline_widget_row)
                        row.setTextViewText(R.id.widget_task_title, entry.title)
                        row.setTextViewText(R.id.widget_task_date, deadlineLabel(day, today))
                        if (day < today) {
                            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                                row.setColor(R.id.widget_task_date, "setTextColor", R.color.widget_overdue)
                            } else {
                                row.setTextColor(R.id.widget_task_date, context.getColor(R.color.widget_overdue))
                            }
                        }
                        row.setOnClickPendingIntent(R.id.widget_row, openApp(context, entry.id))
                        views.addView(R.id.widget_rows, row)
                    }
                    manager.updateAppWidget(id, views)
                }
            } catch (error: Exception) {
                Log.e("DeadlineWidget", "Could not refresh deadline widget", error)
            }
        }

        private fun openApp(context: Context, entry: String? = null): PendingIntent {
            val intent = Intent(context, MainActivity::class.java)
                .setAction(openDeadlinesAction)
                .setData(Uri.Builder().scheme("hiyori").authority("deadlines").appendPath(entry.orEmpty()).build())
                .putExtra(widgetEntryId, entry)
                .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
            return PendingIntent.getActivity(context, 0, intent, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        }
    }
}
