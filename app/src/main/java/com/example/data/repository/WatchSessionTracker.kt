package com.example.data.repository

import com.example.data.local.GuardPreferences
import com.example.data.local.WatchDao
import com.example.data.local.WatchSessionEntity
import com.example.data.model.WatchMode

internal class WatchSessionTracker(
    private val prefs: GuardPreferences,
    private val watchDao: WatchDao
) {
    var activeSessionId: Long = prefs.activeSessionId
        private set
    private var activeSessionMode: WatchMode? = null
    var activeSessionDurationSeconds: Int = 0
        private set

    suspend fun closeStaleOnRestore(reason: String, nowMillis: Long) {
        if (prefs.isUserUnlocked) {
            runCatching {
                watchDao.closeStaleActiveSessions(reason = reason, endedAt = nowMillis)
            }
        }
        resetInMemory()
    }

    suspend fun ensureAndIncrement(mode: WatchMode, nowMillis: Long, deltaSeconds: Int = 1) {
        if (!prefs.isUserUnlocked) return
        val safeDelta = deltaSeconds.coerceAtLeast(1)
        if (activeSessionId <= 0L || activeSessionMode != mode) {
            if (activeSessionId > 0L) {
                closeActive("SWITCHED_MODE", nowMillis)
            }
            val newSession = WatchSessionEntity(
                mode = mode.name,
                dateKey = WeeklyReportBuilder.formatDateKey(nowMillis),
                startedAtMillis = nowMillis,
                endedAtMillis = nowMillis,
                durationSeconds = safeDelta,
                endReason = "ACTIVE"
            )
            val id = runCatching { watchDao.insertSession(newSession) }.getOrNull() ?: return
            activeSessionId = id
            prefs.activeSessionId = id
            activeSessionMode = mode
            activeSessionDurationSeconds = safeDelta
        } else {
            val prevDuration = activeSessionDurationSeconds
            activeSessionDurationSeconds += safeDelta
            if ((activeSessionDurationSeconds / 10) > (prevDuration / 10)) {
                runCatching {
                    watchDao.getSessionById(activeSessionId)?.let { existing ->
                        watchDao.updateSession(
                            existing.copy(
                                endedAtMillis = nowMillis,
                                durationSeconds = activeSessionDurationSeconds
                            )
                        )
                    }
                }
            }
        }
    }

    suspend fun closeActive(reason: String, nowMillis: Long) {
        if (prefs.isUserUnlocked && activeSessionId > 0L) {
            runCatching {
                watchDao.getSessionById(activeSessionId)?.let { existing ->
                    watchDao.updateSession(
                        existing.copy(
                            endedAtMillis = nowMillis,
                            durationSeconds = maxOf(existing.durationSeconds, activeSessionDurationSeconds),
                            endReason = reason
                        )
                    )
                }
            }
        }
        resetInMemory()
    }

    private fun resetInMemory() {
        activeSessionId = -1L
        prefs.activeSessionId = -1L
        activeSessionMode = null
        activeSessionDurationSeconds = 0
    }
}
