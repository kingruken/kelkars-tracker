package com.kelkar.tracker

import android.app.AlarmManager
import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.view.View
import android.widget.RemoteViews
import java.time.LocalDate
import java.time.ZoneId

class PremiumWidget : AppWidgetProvider() {

    override fun onUpdate(context: Context, appWidgetManager: AppWidgetManager, appWidgetIds: IntArray) {
        updateAll(context)
    }

    override fun onEnabled(context: Context) {
        updateAll(context)
    }

    override fun onReceive(context: Context, intent: Intent) {
        super.onReceive(context, intent)
        when (intent.action) {
            ACTION_REFRESH, Intent.ACTION_TIME_CHANGED, Intent.ACTION_TIMEZONE_CHANGED -> updateAll(context)
        }
    }

    companion object {
        const val ACTION_REFRESH = "com.kelkar.tracker.REFRESH"
        const val EXTRA_KEY = "premium_key"

        fun updateAll(context: Context) {
            val manager = AppWidgetManager.getInstance(context)
            val ids = manager.getAppWidgetIds(ComponentName(context, PremiumWidget::class.java))
            if (ids.isEmpty()) return
            val views = try {
                build(context)
            } catch (e: Exception) {
                message(context, "Couldn't read the calendar", "Open the app to check", Style.EMPTY, null)
            }
            manager.updateAppWidget(ids, views)
            scheduleMidnight(context)
        }

        private fun build(context: Context): RemoteViews {
            if (!CalendarRepo.hasPermission(context)) {
                return message(context, "Set up needed", "Open Kelkar's Tracker", Style.EMPTY, null)
            }
            if (CalendarRepo.calendarId(context) == null) {
                return message(context, "Calendar not found", "Open the app to pick one", Style.EMPTY, null)
            }
            val today = LocalDate.now()
            val trackFrom = CalendarRepo.trackingStart(context)
            val all = CalendarRepo.load(context, today.minusDays(60), today.plusDays(400))
            val next = Selection.next(all, today, trackFrom)
                ?: return message(context, "All clear", "No premiums in the next year", Style.EMPTY, null)

            val p = next.premium
            val days = Style.daysUntil(p.date, today)
            val views = RemoteViews(context.packageName, R.layout.widget_premium)
            views.setInt(R.id.widget_bg, "setColorFilter", Style.urgency(days))
            views.setTextViewText(
                R.id.widget_top,
                when {
                    days < 0 -> "OVERDUE"
                    days == 0L -> "DUE TODAY"
                    else -> "NEXT PREMIUM"
                },
            )
            views.setTextViewText(R.id.widget_date, Style.short(p.date).uppercase())
            views.setTextViewText(R.id.widget_big, Style.bigLabel(days))
            views.setTextViewText(R.id.widget_plan, p.plan)
            views.setTextViewText(R.id.widget_person, p.person)
            val extra = when {
                next.sameDay > 0 -> "+${next.sameDay} more"
                days < 0 -> "Tap to mark paid"
                else -> null
            }
            if (extra != null) {
                views.setViewVisibility(R.id.widget_extra, View.VISIBLE)
                views.setTextViewText(R.id.widget_extra, extra)
            } else {
                views.setViewVisibility(R.id.widget_extra, View.GONE)
            }
            views.setOnClickPendingIntent(R.id.widget_root, openApp(context, p.key))
            return views
        }

        private fun message(context: Context, big: String, line: String, color: Int, key: String?): RemoteViews {
            val views = RemoteViews(context.packageName, R.layout.widget_premium)
            views.setInt(R.id.widget_bg, "setColorFilter", color)
            views.setTextViewText(R.id.widget_top, "KELKAR'S TRACKER")
            views.setTextViewText(R.id.widget_date, "")
            views.setTextViewText(R.id.widget_big, big)
            views.setTextViewText(R.id.widget_plan, line)
            views.setTextViewText(R.id.widget_person, "")
            views.setViewVisibility(R.id.widget_extra, View.GONE)
            views.setOnClickPendingIntent(R.id.widget_root, openApp(context, key))
            return views
        }

        private fun openApp(context: Context, key: String?): PendingIntent {
            val intent = Intent(context, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP
                if (key != null) putExtra(EXTRA_KEY, key)
            }
            return PendingIntent.getActivity(
                context, 0, intent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )
        }

        /** Refresh just after midnight so the day count and colour move on. */
        private fun scheduleMidnight(context: Context) {
            val alarm = context.getSystemService(AlarmManager::class.java) ?: return
            val at = LocalDate.now().plusDays(1).atStartOfDay(ZoneId.systemDefault()).toInstant().toEpochMilli() + 60_000
            val intent = Intent(context, PremiumWidget::class.java).setAction(ACTION_REFRESH)
            val pending = PendingIntent.getBroadcast(
                context, 1, intent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )
            alarm.set(AlarmManager.RTC, at, pending)
        }
    }
}
