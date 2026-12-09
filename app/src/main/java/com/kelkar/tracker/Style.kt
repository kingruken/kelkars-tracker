package com.kelkar.tracker

import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit
import java.util.Locale

/** Colours and wording shared by the widget and the app. */
object Style {
    const val PAID = 0xFF15803D.toInt()
    const val EMPTY = 0xFF334155.toInt()

    /** Within this many days the widget turns red (option A from the design canvas). */
    const val RED_FROM_DAYS = 7

    private const val BLUE = 0xFF1D4ED8.toInt()
    private const val NAVY = 0xFF1E3A8A.toInt()
    private const val RED = 0xFFB91C1C.toInt()

    /** Blue while there's nothing to do, deepening to navy, then red for the last week. */
    fun urgency(days: Long): Int = when {
        days < 0 -> 0xFF7F1D1D.toInt()
        days == 0L -> 0xFFDC2626.toInt()
        days <= RED_FROM_DAYS -> RED
        days >= 30 -> BLUE
        else -> blend(BLUE, NAVY, (30 - days).toFloat() / (30 - RED_FROM_DAYS - 1).toFloat())
    }

    private fun blend(a: Int, b: Int, t: Float): Int {
        fun ch(c: Int, shift: Int) = (c shr shift) and 0xFF
        fun mix(shift: Int) = (ch(a, shift) + (ch(b, shift) - ch(a, shift)) * t).toInt().coerceIn(0, 255)
        return (0xFF shl 24) or (mix(16) shl 16) or (mix(8) shl 8) or mix(0)
    }

    /** Person colours: deliberately outside the blue→red time scale and the paid green. */
    fun personColor(person: String): Int {
        val p = person.lowercase()
        return when {
            p.startsWith("nitin") -> 0xFF455A64.toInt()      // graphite
            p.startsWith("chitra") -> 0xFF8D6E63.toInt()     // cocoa
            p.startsWith("chinmayee") -> 0xFF00897B.toInt()  // teal
            p.startsWith("rutuparna") || p.startsWith("rutu") -> 0xFFF6BF26.toInt() // mango
            else -> 0xFF1F2937.toInt()
        }
    }

    fun daysUntil(date: LocalDate, today: LocalDate = LocalDate.now()): Long =
        ChronoUnit.DAYS.between(today, date)

    fun bigLabel(days: Long): String = when {
        days < -1 -> "${-days} days late"
        days == -1L -> "1 day late"
        days == 0L -> "PAY TODAY"
        days == 1L -> "Tomorrow"
        else -> "$days days"
    }

    fun chipLabel(days: Long): String = when {
        days < -1 -> "${-days} days late"
        days == -1L -> "1 day late"
        days == 0L -> "Today"
        days == 1L -> "Tomorrow"
        else -> "$days days"
    }

    private val shortDate = DateTimeFormatter.ofPattern("EEE, d MMM", Locale.ENGLISH)
    private val longDate = DateTimeFormatter.ofPattern("EEE, d MMMM yyyy", Locale.ENGLISH)
    private val plainDate = DateTimeFormatter.ofPattern("d MMM yyyy", Locale.ENGLISH)
    private val monthTitle = DateTimeFormatter.ofPattern("MMMM yyyy", Locale.ENGLISH)

    fun short(d: LocalDate): String = shortDate.format(d)
    fun long(d: LocalDate): String = longDate.format(d)
    fun plain(d: LocalDate): String = plainDate.format(d)
    fun month(d: LocalDate): String = monthTitle.format(d)
}
