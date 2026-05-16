package com.condense.data

import java.util.Calendar
import java.util.Date

data class Stats(
    val total: Int,
    val today: Int,
    val thisWeek: Int,
    val totalOriginalChars: Long,
    val totalNukeChars: Long,
    val totalTldrChars: Long,
    val totalBriefChars: Long,
    val totalOriginalWords: Long,
    val totalBriefWords: Long,
    val avgCondenseMs: Int,
    val readingMinutesSaved: Int,    // (originalWords - briefWords) / 250 wpm
    val compressionRatio: Double,     // originalChars / tldrChars (or brief)
    val byTag: Map<String, Int>,
    val bySource: Map<String, Int>,
    val daily7: List<DailyCount>,     // last 7 days, oldest first
)

data class DailyCount(val label: String, val count: Int)

object StatsCalc {
    private const val WPM = 250.0

    fun fromEntries(entries: List<Entry>): Stats {
        val now = System.currentTimeMillis()
        val today = startOfDay(now)
        val weekStart = today - 6L * 86_400_000L

        var todayCount = 0; var weekCount = 0
        var totalOriginalChars = 0L; var totalNukeChars = 0L; var totalTldrChars = 0L; var totalBriefChars = 0L
        var totalOriginalWords = 0L; var totalBriefWords = 0L
        var condenseMsSum = 0L; var condenseMsN = 0
        val byTag = mutableMapOf<String, Int>()
        val bySource = mutableMapOf<String, Int>()

        entries.forEach { e ->
            val t = e.createdAt?.toDate()?.time
            if (t != null) {
                if (t >= today) todayCount++
                if (t >= weekStart) weekCount++
            }
            totalOriginalChars += e.originalChars
            totalOriginalWords += e.originalWords
            totalNukeChars += e.nuke.length
            totalTldrChars += e.tldr.length
            totalBriefChars += e.brief.length
            totalBriefWords += e.brief.split(Regex("\\s+")).count { it.isNotBlank() }
            if (e.condenseMs > 0) { condenseMsSum += e.condenseMs; condenseMsN++ }
            e.tags.forEach { byTag.merge(it, 1, Int::plus) }
            if (e.domain.isNotBlank()) bySource.merge(e.domain, 1, Int::plus)
        }

        val daily7 = (6 downTo 0).map { offset ->
            val dayStart = today - offset * 86_400_000L
            val dayEnd = dayStart + 86_400_000L
            val n = entries.count { e ->
                val t = e.createdAt?.toDate()?.time ?: return@count false
                t in dayStart until dayEnd
            }
            DailyCount(dayLabel(dayStart), n)
        }

        val avgMs = if (condenseMsN > 0) (condenseMsSum / condenseMsN).toInt() else 0
        val savedWords = (totalOriginalWords - totalBriefWords).coerceAtLeast(0L)
        val readingMin = (savedWords / WPM).toInt()
        val compRatio = if (totalTldrChars > 0) totalOriginalChars.toDouble() / totalTldrChars else 0.0

        return Stats(
            total = entries.size,
            today = todayCount,
            thisWeek = weekCount,
            totalOriginalChars = totalOriginalChars,
            totalNukeChars = totalNukeChars,
            totalTldrChars = totalTldrChars,
            totalBriefChars = totalBriefChars,
            totalOriginalWords = totalOriginalWords,
            totalBriefWords = totalBriefWords,
            avgCondenseMs = avgMs,
            readingMinutesSaved = readingMin,
            compressionRatio = compRatio,
            byTag = byTag,
            bySource = bySource,
            daily7 = daily7,
        )
    }

    fun formatBytes(chars: Long): String = when {
        chars < 1_000 -> "$chars"
        chars < 1_000_000 -> "%.1fK".format(chars / 1000.0)
        else -> "%.1fM".format(chars / 1_000_000.0)
    }

    fun formatMinutes(min: Int): String {
        if (min < 60) return "${min}min"
        val h = min / 60
        val m = min % 60
        return if (m == 0) "${h}h" else "${h}h ${m}min"
    }

    private fun startOfDay(ms: Long): Long {
        val c = Calendar.getInstance().apply {
            timeInMillis = ms; set(Calendar.HOUR_OF_DAY, 0); set(Calendar.MINUTE, 0); set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0)
        }
        return c.timeInMillis
    }
    private fun dayLabel(ms: Long): String {
        val c = Calendar.getInstance().apply { timeInMillis = ms }
        return when (c.get(Calendar.DAY_OF_WEEK)) {
            Calendar.SUNDAY -> "S"
            Calendar.MONDAY -> "M"
            Calendar.TUESDAY -> "T"
            Calendar.WEDNESDAY -> "W"
            Calendar.THURSDAY -> "T"
            Calendar.FRIDAY -> "F"
            Calendar.SATURDAY -> "S"
            else -> "?"
        }
    }
}

object DateGroup {
    fun bucket(d: Date?): String {
        if (d == null) return "Earlier"
        val now = System.currentTimeMillis()
        val today = startOfDay(now)
        val ts = d.time
        return when {
            ts >= today -> "Today"
            ts >= today - 86_400_000L -> "Yesterday"
            ts >= today - 6L * 86_400_000L -> "This week"
            ts >= today - 29L * 86_400_000L -> "This month"
            else -> "Earlier"
        }
    }
    private fun startOfDay(ms: Long): Long {
        val c = Calendar.getInstance().apply { timeInMillis = ms; set(Calendar.HOUR_OF_DAY, 0); set(Calendar.MINUTE, 0); set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0) }
        return c.timeInMillis
    }
}
