package com.kelkar.tracker

import android.Manifest
import android.app.AlarmManager
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.media.AudioAttributes
import android.media.RingtoneManager
import android.os.Build
import android.os.PowerManager
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId

/**
 * Two reminders per premium, both at 9 AM: the day before ("due tomorrow") and on the
 * due day ("pay today"). They use high-importance channels so Samsung shows them as
 * pop-ups, and an exact alarm so One UI doesn't push them back.
 */
object Notifier {
    const val CHANNEL_TOMORROW = "due_tomorrow"
    const val CHANNEL_TODAY = "due_today"
    const val ACTION_CHECK = "com.kelkar.tracker.CHECK_REMINDERS"
    val REMIND_AT: LocalTime = LocalTime.of(9, 0)

    private const val PREFS = "reminders"
    private const val KEY_DAY = "sent_day"
    private const val KEY_SENT = "sent"

    fun ensureChannels(ctx: Context) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val nm = ctx.getSystemService(NotificationManager::class.java) ?: return
        val sound = RingtoneManager.getDefaultUri(RingtoneManager.TYPE_NOTIFICATION)
        val attrs = AudioAttributes.Builder()
            .setUsage(AudioAttributes.USAGE_NOTIFICATION_EVENT)
            .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
            .build()
        val tomorrow = NotificationChannel(CHANNEL_TOMORROW, "Due tomorrow", NotificationManager.IMPORTANCE_HIGH).apply {
            description = "The day before a premium is due, at 9 AM"
            enableVibration(true)
            setSound(sound, attrs)
        }
        val today = NotificationChannel(CHANNEL_TODAY, "Due today", NotificationManager.IMPORTANCE_HIGH).apply {
            description = "On the day a premium is due, at 9 AM. Stays until it is marked paid."
            enableVibration(true)
            vibrationPattern = longArrayOf(0, 400, 200, 400)
            setSound(sound, attrs)
            enableLights(true)
        }
        nm.createNotificationChannels(listOf(tomorrow, today))
    }

    fun canPost(ctx: Context): Boolean {
        if (Build.VERSION.SDK_INT >= 33 &&
            ctx.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) return false
        return NotificationManagerCompat.from(ctx).areNotificationsEnabled()
    }

    fun ignoresBatteryLimits(ctx: Context): Boolean {
        val pm = ctx.getSystemService(PowerManager::class.java) ?: return true
        return pm.isIgnoringBatteryOptimizations(ctx.packageName)
    }

    /**
     * Posts any reminder that is due and hasn't been sent today, then sets the alarm for
     * the next 9 AM. Safe to call often: from the alarm, on boot, and whenever the app opens.
     */
    fun check(ctx: Context) {
        ensureChannels(ctx)
        schedule(ctx)
        if (!CalendarRepo.hasPermission(ctx) || CalendarRepo.calendarId(ctx) == null) return
        val today = LocalDate.now()
        val premiums = CalendarRepo.load(ctx, today.minusDays(1), today.plusDays(2))
        val nm = NotificationManagerCompat.from(ctx)

        // A premium marked paid on any phone clears its reminder here too.
        premiums.filter { it.paid }.forEach { nm.cancel(idFor(it)) }

        if (!canPost(ctx) || LocalTime.now().isBefore(REMIND_AT)) return
        val prefs = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val day = today.toString()
        val sent = if (prefs.getString(KEY_DAY, null) == day) {
            prefs.getStringSet(KEY_SENT, emptySet())!!.toMutableSet()
        } else {
            mutableSetOf()
        }
        for (p in premiums.filter { !it.paid }) {
            val days = Style.daysUntil(p.date, today)
            val tag = when (days) {
                1L -> "t:" + p.key
                0L -> "d:" + p.key
                else -> null
            } ?: continue
            if (tag in sent) continue
            post(ctx, p, days == 0L)
            sent.add(tag)
        }
        prefs.edit().putString(KEY_DAY, day).putStringSet(KEY_SENT, sent).apply()
    }

    fun idFor(p: Premium): Int = (p.date.toString() + p.plan + p.person).hashCode()

    fun cancel(ctx: Context, p: Premium) {
        NotificationManagerCompat.from(ctx).cancel(idFor(p))
    }

    /** Shows the reminder. `dueToday` picks the stronger "pay today" version. */
    fun post(ctx: Context, p: Premium, dueToday: Boolean, test: Boolean = false) {
        if (!canPost(ctx)) return
        ensureChannels(ctx)
        val who = listOfNotNull(p.person.takeIf { it.isNotBlank() }, p.amount).joinToString(" · ")
        val title = if (dueToday) "Pay today: ${p.plan}" else "Premium due tomorrow: ${p.plan}"
        val body = if (dueToday) {
            "$who\nDue today, ${Style.long(p.date)}. Mark it paid in the app once it's done."
        } else {
            "$who\nDue tomorrow, ${Style.long(p.date)}. Keep the payment ready."
        }
        val id = if (test) 1 else idFor(p)
        val builder = NotificationCompat.Builder(ctx, if (dueToday) CHANNEL_TODAY else CHANNEL_TOMORROW)
            .setSmallIcon(R.drawable.ic_notification)
            .setColor(Style.urgency(if (dueToday) 0 else 1))
            .setContentTitle(if (test) "Test · $title" else title)
            .setContentText(who)
            .setStyle(NotificationCompat.BigTextStyle().bigText(body))
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setCategory(NotificationCompat.CATEGORY_REMINDER)
            .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
            .setPublicVersion(
                NotificationCompat.Builder(ctx, if (dueToday) CHANNEL_TODAY else CHANNEL_TOMORROW)
                    .setSmallIcon(R.drawable.ic_notification)
                    .setContentTitle(if (dueToday) "An insurance premium is due today" else "An insurance premium is due tomorrow")
                    .build(),
            )
            .setContentIntent(openIntent(ctx, p, confirm = false, requestCode = id))
            .setAutoCancel(!dueToday)
            .setOngoing(dueToday && !test)
            .addAction(0, "Mark as paid", openIntent(ctx, p, confirm = true, requestCode = id + 1))
        try {
            NotificationManagerCompat.from(ctx).notify(id, builder.build())
        } catch (e: SecurityException) {
            // Notifications were turned off between the check and the post.
        }
    }

    private fun openIntent(ctx: Context, p: Premium, confirm: Boolean, requestCode: Int): PendingIntent {
        val intent = Intent(ctx, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP
            putExtra(PremiumWidget.EXTRA_KEY, p.key)
            putExtra(MainActivity.EXTRA_CONFIRM, confirm)
        }
        return PendingIntent.getActivity(ctx, requestCode, intent, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
    }

    /** Sets one alarm for the next 9 AM; each run sets the one after. */
    fun schedule(ctx: Context) {
        val alarm = ctx.getSystemService(AlarmManager::class.java) ?: return
        val now = LocalDateTime.now()
        var next = now.toLocalDate().atTime(REMIND_AT)
        if (!next.isAfter(now)) next = next.plusDays(1)
        val at = next.atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
        val pending = PendingIntent.getBroadcast(
            ctx, 2, Intent(ctx, ReminderReceiver::class.java).setAction(ACTION_CHECK),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val exact = Build.VERSION.SDK_INT < Build.VERSION_CODES.S || alarm.canScheduleExactAlarms()
        if (exact) {
            alarm.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pending)
        } else {
            alarm.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pending)
        }
    }
}

/** Runs the reminder check at 9 AM, after a restart, after an update and on clock changes. */
class ReminderReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val result = goAsync()
        Thread {
            try {
                Notifier.check(context)
                PremiumWidget.updateAll(context)
            } catch (e: Exception) {
                // Never crash in the background; the next check tries again.
            } finally {
                result.finish()
            }
        }.start()
    }
}
