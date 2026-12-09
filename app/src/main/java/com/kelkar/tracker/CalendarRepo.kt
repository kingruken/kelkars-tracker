package com.kelkar.tracker

import android.Manifest
import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.content.pm.PackageManager
import android.provider.CalendarContract
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZoneOffset

data class CalendarInfo(val id: Long, val name: String, val account: String)

/**
 * Everything the app knows lives in the phone's calendar storage, which Google Calendar
 * keeps in sync. The only local state is which calendar to use and the tracking start day.
 */
object CalendarRepo {
    const val DEFAULT_CALENDAR_NAME = "Insurance Details"
    private const val PREFS = "tracker"
    private const val KEY_CALENDAR = "calendar_id"
    private const val KEY_TRACK_FROM = "track_from_epoch_day"

    fun hasPermission(ctx: Context): Boolean =
        ctx.checkSelfPermission(Manifest.permission.READ_CALENDAR) == PackageManager.PERMISSION_GRANTED &&
            ctx.checkSelfPermission(Manifest.permission.WRITE_CALENDAR) == PackageManager.PERMISSION_GRANTED

    private fun prefs(ctx: Context) = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    /**
     * Overdue warnings only count from the day the app was first opened, so premiums
     * paid before the app existed (never marked paid) don't all show as late.
     */
    fun trackingStart(ctx: Context): LocalDate {
        val p = prefs(ctx)
        val stored = p.getLong(KEY_TRACK_FROM, Long.MIN_VALUE)
        if (stored != Long.MIN_VALUE) return LocalDate.ofEpochDay(stored)
        val today = LocalDate.now()
        p.edit().putLong(KEY_TRACK_FROM, today.toEpochDay()).apply()
        return today
    }

    fun calendars(ctx: Context): List<CalendarInfo> {
        if (!hasPermission(ctx)) return emptyList()
        val out = ArrayList<CalendarInfo>()
        ctx.contentResolver.query(
            CalendarContract.Calendars.CONTENT_URI,
            arrayOf(
                CalendarContract.Calendars._ID,
                CalendarContract.Calendars.CALENDAR_DISPLAY_NAME,
                CalendarContract.Calendars.ACCOUNT_NAME,
            ),
            null, null, CalendarContract.Calendars.CALENDAR_DISPLAY_NAME + " ASC",
        )?.use { c ->
            while (c.moveToNext()) {
                out.add(CalendarInfo(c.getLong(0), c.getString(1) ?: "(no name)", c.getString(2) ?: ""))
            }
        }
        return out
    }

    /** The chosen calendar, or the one named "Insurance Details" if none was chosen yet. */
    fun calendarId(ctx: Context): Long? {
        val all = calendars(ctx)
        val saved = prefs(ctx).getLong(KEY_CALENDAR, -1L)
        if (saved != -1L && all.any { it.id == saved }) return saved
        val found = all.firstOrNull { it.name.trim().equals(DEFAULT_CALENDAR_NAME, ignoreCase = true) } ?: return null
        setCalendarId(ctx, found.id)
        return found.id
    }

    fun setCalendarId(ctx: Context, id: Long) {
        prefs(ctx).edit().putLong(KEY_CALENDAR, id).apply()
    }

    fun calendarName(ctx: Context): String? {
        val id = calendarId(ctx) ?: return null
        return calendars(ctx).firstOrNull { it.id == id }?.name
    }

    /** All premium occurrences between two dates, oldest first. */
    fun load(ctx: Context, from: LocalDate, to: LocalDate): List<Premium> {
        if (!hasPermission(ctx)) return emptyList()
        val calId = calendarId(ctx) ?: return emptyList()
        val startMs = from.minusDays(1).atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli()
        val endMs = to.plusDays(2).atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli()
        val uri = CalendarContract.Instances.CONTENT_URI.buildUpon().also {
            ContentUris.appendId(it, startMs)
            ContentUris.appendId(it, endMs)
        }.build()
        val projection = arrayOf(
            CalendarContract.Instances.EVENT_ID,
            CalendarContract.Instances.BEGIN,
            CalendarContract.Instances.TITLE,
            CalendarContract.Instances.DESCRIPTION,
            CalendarContract.Instances.ALL_DAY,
        )
        val out = ArrayList<Premium>()
        ctx.contentResolver.query(
            uri, projection,
            CalendarContract.Instances.CALENDAR_ID + " = ?", arrayOf(calId.toString()),
            CalendarContract.Instances.BEGIN + " ASC",
        )?.use { c ->
            while (c.moveToNext()) {
                val eventId = c.getLong(0)
                val begin = c.getLong(1)
                val title = c.getString(2) ?: continue
                val description = c.getString(3)
                val allDay = c.getInt(4) == 1
                val zone = if (allDay) ZoneOffset.UTC else ZoneId.systemDefault()
                val date = Instant.ofEpochMilli(begin).atZone(zone).toLocalDate()
                if (date.isBefore(from) || date.isAfter(to)) continue
                out.add(build(eventId, begin, date, title, description))
            }
        }
        return out.sortedWith(compareBy<Premium> { it.date }.thenBy { it.plan })
    }

    fun build(eventId: Long, begin: Long, date: LocalDate, title: String, description: String?): Premium {
        val (plan, person) = Parser.splitTitle(title)
        val details = Parser.details(description)
        val start = Parser.commencement(details)
        val (last, calculated) = Parser.lastPremium(details, start)
        return Premium(
            eventId = eventId,
            instanceBegin = begin,
            date = date,
            rawTitle = title,
            plan = plan,
            person = Parser.person(person),
            paid = Parser.isPaid(title),
            details = details,
            amount = Parser.amount(details),
            policyNumber = Parser.policyNumber(details),
            lastPremium = last,
            lastPremiumCalculated = calculated,
            commencement = start,
        )
    }

    /**
     * Marks one occurrence as paid (or not) by changing its title in the calendar, so the
     * change syncs to every phone. For a repeating event only that year's occurrence changes.
     */
    fun setPaid(ctx: Context, p: Premium, paid: Boolean): Boolean {
        val cr = ctx.contentResolver
        val eventUri = ContentUris.withAppendedId(CalendarContract.Events.CONTENT_URI, p.eventId)
        var rrule: String? = null
        var title = p.rawTitle
        cr.query(eventUri, arrayOf(CalendarContract.Events.RRULE, CalendarContract.Events.TITLE), null, null, null)
            ?.use { c ->
                if (c.moveToFirst()) {
                    rrule = c.getString(0)
                    title = c.getString(1) ?: title
                }
            }
        val base = Parser.stripPaid(title)
        val newTitle = if (paid) Parser.PAID_PREFIX + base else base
        return if (!rrule.isNullOrEmpty()) {
            // This occurrence is still part of the series: split it off as an exception.
            if (!paid) return true
            val values = ContentValues().apply {
                put(CalendarContract.Events.ORIGINAL_INSTANCE_TIME, p.instanceBegin)
                put(CalendarContract.Events.TITLE, newTitle)
            }
            val exceptionUri = ContentUris.withAppendedId(CalendarContract.Events.CONTENT_EXCEPTION_URI, p.eventId)
            cr.insert(exceptionUri, values) != null
        } else {
            val values = ContentValues().apply { put(CalendarContract.Events.TITLE, newTitle) }
            cr.update(eventUri, values, null, null) > 0
        }
    }
}

/** What the widget and the app's top card show. */
data class NextUp(val premium: Premium, val sameDay: Int)

object Selection {
    /** The earliest unpaid premium, counting missed ones since tracking started. */
    fun next(all: List<Premium>, today: LocalDate, trackFrom: LocalDate): NextUp? {
        val candidates = all.filter { !it.paid && (!it.date.isBefore(today) || !it.date.isBefore(trackFrom)) }
        val first = candidates.minByOrNull { it.date } ?: return null
        val sameDay = candidates.count { it.date == first.date } - 1
        return NextUp(first, sameDay)
    }
}
