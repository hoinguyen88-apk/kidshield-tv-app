package com.example.data.repository

import com.example.data.local.WatchSessionEntity
import com.example.data.model.DailyUsagePoint
import com.example.data.model.WatchMode
import com.example.data.model.WeeklyReportUiState
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

internal object WeeklyReportBuilder {

    fun build(sessions: List<WatchSessionEntity>, nowMillis: Long = System.currentTimeMillis()): WeeklyReportUiState {
        val byDate = sessions.groupBy { it.dateKey }
        val days = (-6..0).map { offset ->
            val cal = Calendar.getInstance().apply {
                timeInMillis = nowMillis
                add(Calendar.DAY_OF_YEAR, offset)
            }
            val dateKey = formatDateKey(cal.timeInMillis)
            val daySessions = byDate[dateKey].orEmpty()
            val kidsSec = daySessions.filter { it.mode == WatchMode.KIDS.name }.sumOf { it.durationSeconds }
            val familySec = daySessions.filter { it.mode == WatchMode.FAMILY.name }.sumOf { it.durationSeconds }
            val blocks = daySessions.count { it.endReason == "LIMIT_1H" || it.endReason == "CURFEW_21H" }

            DailyUsagePoint(
                dateKey = dateKey,
                dayLabel = vietnameseShortDay(cal.get(Calendar.DAY_OF_WEEK), offset == 0),
                fullDateLabel = formatShortDate(cal.timeInMillis),
                kidsMinutes = (kidsSec + 59) / 60,
                familyMinutes = (familySec + 59) / 60,
                blockEventsCount = blocks,
                sessions = daySessions
            )
        }

        val totalKidsSec = sessions.filter { it.mode == WatchMode.KIDS.name }.sumOf { it.durationSeconds }
        val totalFamilySec = sessions.filter { it.mode == WatchMode.FAMILY.name }.sumOf { it.durationSeconds }
        val totalBlocks = sessions.count { it.endReason == "LIMIT_1H" || it.endReason == "CURFEW_21H" }
        val activeDays = days.count { it.kidsMinutes > 0 }.coerceAtLeast(1)
        val avgKidsMin = ((totalKidsSec / 60.0) / activeDays).toInt()

        return WeeklyReportUiState(
            days = days,
            totalKidsSeconds = totalKidsSec,
            totalFamilySeconds = totalFamilySec,
            totalBlockEvents = totalBlocks,
            avgDailyKidsMinutes = if (totalKidsSec == 0) 0 else avgKidsMin,
            recentSessions = sessions.take(25)
        )
    }

    fun startOfDayMillisOffset(offsetDays: Int, nowMillis: Long = System.currentTimeMillis()): Long {
        return Calendar.getInstance().apply {
            timeInMillis = nowMillis
            add(Calendar.DAY_OF_YEAR, offsetDays)
            set(Calendar.HOUR_OF_DAY, 0)
            set(Calendar.MINUTE, 0)
            set(Calendar.SECOND, 0)
            set(Calendar.MILLISECOND, 0)
        }.timeInMillis
    }

    fun formatDateKey(millis: Long): String {
        return SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date(millis))
    }

    fun formatClock(millis: Long): String {
        return SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date(millis))
    }

    private fun formatShortDate(millis: Long): String {
        return SimpleDateFormat("dd/MM", Locale.getDefault()).format(Date(millis))
    }

    private fun vietnameseShortDay(dayOfWeek: Int, isToday: Boolean): String {
        if (isToday) return "H.nay"
        return when (dayOfWeek) {
            Calendar.MONDAY -> "T2"
            Calendar.TUESDAY -> "T3"
            Calendar.WEDNESDAY -> "T4"
            Calendar.THURSDAY -> "T5"
            Calendar.FRIDAY -> "T6"
            Calendar.SATURDAY -> "T7"
            Calendar.SUNDAY -> "CN"
            else -> ""
        }
    }
}
