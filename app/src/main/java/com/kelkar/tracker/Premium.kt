package com.kelkar.tracker

import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Locale

/** One occurrence of a premium in the Insurance Details calendar. */
data class Premium(
    val eventId: Long,
    val instanceBegin: Long,
    val date: LocalDate,
    val rawTitle: String,
    val plan: String,
    val person: String,
    val paid: Boolean,
    val details: List<Pair<String, String>>,
    val amount: String?,
    val policyNumber: String?,
    val lastPremium: LocalDate?,
    val lastPremiumCalculated: Boolean,
    val commencement: LocalDate?,
) {
    /** Stable key for lists and navigation. */
    val key: String get() = "$eventId@$instanceBegin"

    /** "Premium 10 of 28", when both ends of the payment period are known. */
    val progress: Pair<Int, Int>?
        get() {
            val start = commencement ?: return null
            val end = lastPremium ?: return null
            val total = end.year - start.year + 1
            val n = date.year - start.year + 1
            return if (total in 1..100 && n in 1..total) n to total else null
        }
}

/** Reads the title and description format used in the family's calendar. */
object Parser {
    const val PAID_PREFIX = "✅ Paid · "

    fun isPaid(title: String): Boolean = title.trimStart().startsWith("✅")

    fun stripPaid(title: String): String {
        var t = title.trim()
        if (t.startsWith("✅")) {
            t = t.removePrefix("✅").trim()
            if (t.startsWith("Paid", ignoreCase = true)) t = t.substring(4)
            t = t.trimStart('·', '-', '–', ':', ' ')
        }
        return t
    }

    /** "Kotak e-Term Plan - Nitin Kelkar" → ("Kotak e-Term Plan", "Nitin Kelkar"). */
    fun splitTitle(title: String): Pair<String, String> {
        val t = stripPaid(title).replace(Regex("^Premium Payment of\\s+", RegexOption.IGNORE_CASE), "")
        val i = t.lastIndexOf(" - ")
        return if (i > 0) t.substring(0, i).trim() to t.substring(i + 3).trim() else t.trim() to ""
    }

    /** Turns the event description (HTML or plain text) into "Label: value" pairs, in order. */
    fun details(description: String?): List<Pair<String, String>> {
        if (description.isNullOrBlank()) return emptyList()
        val text = description
            .replace(Regex("(?i)<br\\s*/?>"), "\n")
            .replace(Regex("(?i)</(p|div|li)>"), "\n")
            .replace(Regex("<[^>]+>"), "")
            .replace("&nbsp;", " ")
            .replace("&amp;", "&")
            .replace("&lt;", "<")
            .replace("&gt;", ">")
            .replace("&#39;", "'")
            .replace("&quot;", "\"")
        return text.split('\n')
            .map { it.trim().removePrefix("(").removeSuffix(")").trim() }
            .filter { it.isNotEmpty() }
            .mapNotNull { line ->
                // Split on the first ": " so URLs like https://… stay whole.
                val i = line.indexOf(": ").takeIf { it > 0 } ?: line.indexOf(':').takeIf { it > 0 && !line.startsWith("http") }
                if (i == null) null else line.substring(0, i).trim() to line.substring(i + 1).trim()
            }
            .filter { it.first.isNotEmpty() && it.second.isNotEmpty() }
    }

    /** The amount actually paid: the with-tax figure when present, else the first premium line. */
    fun amount(details: List<Pair<String, String>>): String? {
        details.firstOrNull { it.first.contains("applicable taxes", ignoreCase = true) }
            ?.let { money(it.second)?.let { m -> return m } }
        details.firstOrNull {
            val l = it.first.lowercase()
            l.contains("premium") && !l.contains("last") && !l.contains("date") && !l.contains("term")
        }?.let { return money(it.second) }
        return null
    }

    fun money(value: String): String? {
        val m = Regex("[0-9][0-9,]*").find(value) ?: return null
        val n = m.value.replace(",", "").toLongOrNull() ?: return null
        return inr(n)
    }

    /** Indian digit grouping: 376200 → ₹3,76,200. */
    fun inr(n: Long): String {
        val s = n.toString()
        if (s.length <= 3) return "₹$s"
        var rest = s.dropLast(3)
        val groups = ArrayList<String>()
        while (rest.length > 2) {
            groups.add(0, rest.takeLast(2))
            rest = rest.dropLast(2)
        }
        if (rest.isNotEmpty()) groups.add(0, rest)
        return "₹" + groups.joinToString(",") + "," + s.takeLast(3)
    }

    fun policyNumber(details: List<Pair<String, String>>): String? =
        details.firstOrNull { it.first.contains("policy number", ignoreCase = true) }?.second

    private val dateFormats = listOf("dd/MM/yyyy", "d/M/yyyy", "dd MMM yyyy", "d MMM yyyy", "dd MMMM yyyy", "d MMMM yyyy")
        .map { DateTimeFormatter.ofPattern(it, Locale.ENGLISH) }

    fun parseDate(value: String): LocalDate? {
        val v = value.trim().replace(Regex("\\s+"), " ").replace("Sept ", "Sep ")
        for (f in dateFormats) {
            try {
                return LocalDate.parse(v, f)
            } catch (e: Exception) {
            }
        }
        return null
    }

    fun commencement(details: List<Pair<String, String>>): LocalDate? =
        details.firstOrNull { it.first.contains("commencement", ignoreCase = true) }?.let { parseDate(it.second) }

    /**
     * Last premium date from the description, or worked out from a
     * "Policy Payment Term: 28 years" line. The Boolean says whether it was calculated.
     */
    fun lastPremium(details: List<Pair<String, String>>, start: LocalDate?): Pair<LocalDate?, Boolean> {
        details.firstOrNull { it.first.contains("last premium", ignoreCase = true) }
            ?.let { parseDate(it.second) }
            ?.let { return it to false }
        val years = details.firstOrNull {
            it.first.contains("payment term", ignoreCase = true) || it.first.contains("premium term", ignoreCase = true)
        }?.second?.let { Regex("(\\d+)").find(it)?.value?.toIntOrNull() }
        if (start != null && years != null && years > 0) return start.plusYears((years - 1).toLong()) to true
        return null to false
    }

    fun person(full: String): String = full.substringBefore(" [").trim()

    fun firstName(person: String): String = person.trim().substringBefore(' ')
}
