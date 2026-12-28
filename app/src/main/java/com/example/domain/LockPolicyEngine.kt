package com.example.domain

import com.example.data.model.DeviceRole
import com.example.data.model.LockReason
import com.example.data.model.WatchMode
import java.util.Calendar

enum class PolicyTransitionEffect {
    NONE,
    CLEARED_UNSYNCED_CURFEW,
    ENTERED_CURFEW,
    ENTERED_ONE_HOUR_LIMIT,
    BREAK_COOLDOWN_EXPIRED,
    EXITED_CURFEW_TO_UNLOCKED,
    EXITED_CURFEW_TO_ACTIVE_BREAK
}

data class ElapsedTickResult(
    val deltaSeconds: Int,
    val nextAnchorMs: Long,
    val nextRemainderMs: Long
)

data class LockPolicyInput(
    val isTvDevice: Boolean,
    val deviceRole: DeviceRole,
    val activeMode: WatchMode,
    val kidsRemainingSeconds: Int,
    val watchLimitSeconds: Int,
    val breakDurationSeconds: Int,
    val isKidsLockedOut: Boolean,
    val lockReason: LockReason,
    val isTimerPaused: Boolean,
    val isTvStandbyBlackout: Boolean,
    val breakUnlockAtMillis: Long,
    val nowMillis: Long,
    val buildTimeMillis: Long,
    val lastTrustedClockMillis: Long,
    val nowElapsedMs: Long,
    val bootCurfewGraceUntilElapsedMs: Long,
    val isUninstallAuthorized: Boolean = false,
    val isDisplayInteractive: Boolean = true,
    val lastCountdownAnchorMs: Long = 0L,
    val countdownRemainderMs: Long = 0L,
    val shouldConsumeCountdown: Boolean = false
)

data class LockPolicyDecision(
    val effectiveRole: DeviceRole,
    val effectiveMode: WatchMode,
    val isClockTrusted: Boolean,
    val inBootGrace: Boolean,
    val shouldRepairTrustedClock: Boolean,
    val isCurfewActive: Boolean,
    val currentHour24: Int,
    val secondsUntilCurfew: Int,
    val remainingSeconds: Int,
    val isKidsLockedOut: Boolean,
    val lockReason: LockReason,
    val isTimerPaused: Boolean,
    val isTvStandbyBlackout: Boolean,
    val breakUnlockAtMillis: Long,
    val breakRemainingSeconds: Int,
    val effectiveRemainingSeconds: Int,
    val shouldBlockNetwork: Boolean,
    val shouldShowLockOverlay: Boolean,
    val shouldMuteAudio: Boolean,
    val shouldShowOneMinuteWarning: Boolean = false,
    val shouldResetParentUnlocked: Boolean,
    val transitionEffect: PolicyTransitionEffect,
    val consumedDeltaSeconds: Int = 0,
    val nextCountdownAnchorMs: Long = 0L,
    val nextCountdownRemainderMs: Long = 0L
)

/**
 * Single source of truth for KidShield TV 2.0 lock state, clock validity (2024–2035),
 * bedtime curfew (21:00–06:00), real-time elapsed countdown, network blocking, overlay,
 * mute, and parent-unlock reset rules.
 */
object LockPolicyEngine {

    const val MIN_TRUSTED_YEAR = 2024
    const val MAX_TRUSTED_YEAR = 2035
    const val CURFEW_START_HOUR = 21
    const val CURFEW_END_HOUR = 6
    const val BOOT_CURFEW_GRACE_MS = 60_000L
    const val CLOCK_ROLLBACK_TOLERANCE_MS = 10 * 60_000L
    const val TRUSTED_CLOCK_SAVE_INTERVAL_MS = 5 * 60_000L
    const val MAX_SINGLE_TICK_SECONDS = 300
    const val BREAK_TIMESTAMP_DRIFT_BUFFER_SECONDS = 60
    const val WARNING_THRESHOLD_SECONDS = 60

    fun yearOf(millis: Long): Int {
        return Calendar.getInstance().apply { timeInMillis = millis }.get(Calendar.YEAR)
    }

    fun hour24Of(millis: Long): Int {
        return Calendar.getInstance().apply { timeInMillis = millis }.get(Calendar.HOUR_OF_DAY)
    }

    fun isYearInTrustedRange(millis: Long): Boolean {
        if (millis <= 0L) return false
        return yearOf(millis) in MIN_TRUSTED_YEAR..MAX_TRUSTED_YEAR
    }

    fun isClockTrusted(
        nowMillis: Long,
        buildTimeMillis: Long,
        lastTrustedClockMillis: Long
    ): Boolean {
        if (!isYearInTrustedRange(nowMillis)) return false
        if (buildTimeMillis > 0L && nowMillis < buildTimeMillis) return false
        if (isYearInTrustedRange(lastTrustedClockMillis) &&
            nowMillis + CLOCK_ROLLBACK_TOLERANCE_MS < lastTrustedClockMillis
        ) {
            return false
        }
        return true
    }

    fun shouldRepairOrSaveTrustedClock(
        nowMillis: Long,
        prevTrustedClockMillis: Long
    ): Boolean {
        if (!isYearInTrustedRange(nowMillis)) return false
        val prevInvalid = prevTrustedClockMillis <= 0L || !isYearInTrustedRange(prevTrustedClockMillis)
        return prevInvalid || (nowMillis - prevTrustedClockMillis >= TRUSTED_CLOCK_SAVE_INTERVAL_MS)
    }

    fun isCurfewHour(hour24: Int): Boolean {
        return hour24 >= CURFEW_START_HOUR || hour24 < CURFEW_END_HOUR
    }

    fun isInBootGrace(nowElapsedMs: Long, bootCurfewGraceUntilElapsedMs: Long): Boolean {
        return bootCurfewGraceUntilElapsedMs > 0L && nowElapsedMs < bootCurfewGraceUntilElapsedMs
    }

    fun computeSecondsUntilCurfew(
        nowMillis: Long,
        watchLimitSeconds: Int,
        clockTrusted: Boolean,
        inBootGrace: Boolean
    ): Int {
        if (!clockTrusted || inBootGrace) return watchLimitSeconds
        val cal = Calendar.getInstance().apply { timeInMillis = nowMillis }
        val hour = cal.get(Calendar.HOUR_OF_DAY)
        if (isCurfewHour(hour)) return 0
        val secondsNow = hour * 3600 + cal.get(Calendar.MINUTE) * 60 + cal.get(Calendar.SECOND)
        val curfewSeconds = CURFEW_START_HOUR * 3600
        return (curfewSeconds - secondsNow).coerceAtLeast(0)
    }

    fun computeNextCurfewEndMillis(nowMillis: Long): Long {
        val cal = Calendar.getInstance().apply {
            timeInMillis = nowMillis
            val hour = get(Calendar.HOUR_OF_DAY)
            if (hour >= CURFEW_START_HOUR) {
                add(Calendar.DAY_OF_YEAR, 1)
            }
            set(Calendar.HOUR_OF_DAY, CURFEW_END_HOUR)
            set(Calendar.MINUTE, 0)
            set(Calendar.SECOND, 1)
            set(Calendar.MILLISECOND, 0)
        }
        return cal.timeInMillis
    }

    /**
     * Real-time elapsed countdown based strictly on monotonic [nowElapsedMs].
     * Never subtracts a fake 1s per coroutine delay.
     */
    fun computeElapsedDelta(
        nowElapsedMs: Long,
        lastAnchorMs: Long,
        remainderMs: Long
    ): ElapsedTickResult {
        if (lastAnchorMs <= 0L || nowElapsedMs < lastAnchorMs) {
            return ElapsedTickResult(
                deltaSeconds = 0,
                nextAnchorMs = nowElapsedMs,
                nextRemainderMs = 0L
            )
        }
        val elapsedMs = nowElapsedMs - lastAnchorMs
        val totalMs = elapsedMs + remainderMs.coerceAtLeast(0L)
        val rawSeconds = totalMs / 1000L
        if (rawSeconds >= MAX_SINGLE_TICK_SECONDS) {
            return ElapsedTickResult(
                deltaSeconds = MAX_SINGLE_TICK_SECONDS,
                nextAnchorMs = nowElapsedMs,
                nextRemainderMs = 0L
            )
        }
        return ElapsedTickResult(
            deltaSeconds = rawSeconds.toInt(),
            nextAnchorMs = nowElapsedMs,
            nextRemainderMs = totalMs % 1000L
        )
    }

    fun evaluate(input: LockPolicyInput): LockPolicyDecision {
        val hour = hour24Of(input.nowMillis)
        val isTvGuard = input.isTvDevice && input.deviceRole == DeviceRole.TV_GUARD

        // Phones/tablets (PARENT_REMOTE) are NEVER locked, muted, overlaid, or network-blocked
        if (!isTvGuard) {
            return LockPolicyDecision(
                effectiveRole = DeviceRole.PARENT_REMOTE,
                effectiveMode = WatchMode.FAMILY,
                isClockTrusted = isClockTrusted(input.nowMillis, input.buildTimeMillis, input.lastTrustedClockMillis),
                inBootGrace = false,
                shouldRepairTrustedClock = false,
                isCurfewActive = false,
                currentHour24 = hour,
                secondsUntilCurfew = input.watchLimitSeconds,
                remainingSeconds = input.watchLimitSeconds,
                isKidsLockedOut = false,
                lockReason = LockReason.NONE,
                isTimerPaused = false,
                isTvStandbyBlackout = false,
                breakUnlockAtMillis = 0L,
                breakRemainingSeconds = 0,
                effectiveRemainingSeconds = 0,
                shouldBlockNetwork = false,
                shouldShowLockOverlay = false,
                shouldMuteAudio = false,
                shouldResetParentUnlocked = false,
                transitionEffect = PolicyTransitionEffect.NONE
            )
        }

        val clockTrusted = isClockTrusted(
            nowMillis = input.nowMillis,
            buildTimeMillis = input.buildTimeMillis,
            lastTrustedClockMillis = input.lastTrustedClockMillis
        )
        val inBootGrace = isInBootGrace(input.nowElapsedMs, input.bootCurfewGraceUntilElapsedMs)
        val shouldRepairClock = clockTrusted && !inBootGrace &&
            shouldRepairOrSaveTrustedClock(input.nowMillis, input.lastTrustedClockMillis)
        val curfewActive = clockTrusted && !inBootGrace && isCurfewHour(hour)
        val secondsUntilCurfew = computeSecondsUntilCurfew(
            nowMillis = input.nowMillis,
            watchLimitSeconds = input.watchLimitSeconds,
            clockTrusted = clockTrusted,
            inBootGrace = inBootGrace
        )

        val mode = input.activeMode
        var remaining = input.kidsRemainingSeconds.coerceAtLeast(0)
        var lockedOut = input.isKidsLockedOut
        var reason = input.lockReason
        var paused = input.isTimerPaused
        val standby = input.isTvStandbyBlackout
        var breakUnlockAt = input.breakUnlockAtMillis
        var effect = PolicyTransitionEffect.NONE
        var shouldResetParentUnlocked = false
        var consumedDelta = 0
        var nextAnchor = 0L
        var nextRemainder = 0L

        if (mode == WatchMode.KIDS) {
            // Clear false curfew if clock is untrusted or within cold-boot grace
            if ((!clockTrusted || inBootGrace) && lockedOut && reason == LockReason.BEDTIME_CURFEW) {
                lockedOut = false
                reason = LockReason.NONE
                breakUnlockAt = 0L
                effect = PolicyTransitionEffect.CLEARED_UNSYNCED_CURFEW
            }

            if (curfewActive) {
                if (!lockedOut || reason != LockReason.BEDTIME_CURFEW) {
                    effect = PolicyTransitionEffect.ENTERED_CURFEW
                    shouldResetParentUnlocked = true
                }
                lockedOut = true
                reason = LockReason.BEDTIME_CURFEW
                paused = false
            } else {
                // Outside curfew hours: transition out of previous bedtime curfew cleanly
                if (lockedOut && reason == LockReason.BEDTIME_CURFEW) {
                    if (breakUnlockAt > input.nowMillis) {
                        reason = LockReason.ONE_HOUR_LIMIT
                        effect = PolicyTransitionEffect.EXITED_CURFEW_TO_ACTIVE_BREAK
                    } else {
                        lockedOut = false
                        reason = LockReason.NONE
                        breakUnlockAt = 0L
                        if (remaining <= 0) {
                            remaining = input.watchLimitSeconds
                        }
                        effect = PolicyTransitionEffect.EXITED_CURFEW_TO_UNLOCKED
                    }
                }

                // Active 1h cooldown break validation / auto-unlock
                if (lockedOut && reason == LockReason.ONE_HOUR_LIMIT) {
                    val maxAllowedBreakAt = input.nowMillis +
                        (input.breakDurationSeconds + BREAK_TIMESTAMP_DRIFT_BUFFER_SECONDS) * 1000L
                    if (breakUnlockAt <= 0L || breakUnlockAt > maxAllowedBreakAt) {
                        breakUnlockAt = input.nowMillis + input.breakDurationSeconds * 1000L
                    }
                    if (input.nowMillis >= breakUnlockAt) {
                        lockedOut = false
                        reason = LockReason.NONE
                        breakUnlockAt = 0L
                        remaining = input.watchLimitSeconds
                        paused = standby
                        shouldResetParentUnlocked = true
                        effect = PolicyTransitionEffect.BREAK_COOLDOWN_EXPIRED
                    }
                }

                if (!lockedOut) {
                    if (remaining <= 0) {
                        lockedOut = true
                        reason = LockReason.ONE_HOUR_LIMIT
                        paused = false
                        breakUnlockAt = input.nowMillis + input.breakDurationSeconds * 1000L
                        shouldResetParentUnlocked = true
                        effect = PolicyTransitionEffect.ENTERED_ONE_HOUR_LIMIT
                    } else if (!paused && !standby && input.isDisplayInteractive && input.shouldConsumeCountdown) {
                        val tick = computeElapsedDelta(
                            nowElapsedMs = input.nowElapsedMs,
                            lastAnchorMs = input.lastCountdownAnchorMs,
                            remainderMs = input.countdownRemainderMs
                        )
                        consumedDelta = tick.deltaSeconds
                        nextAnchor = tick.nextAnchorMs
                        nextRemainder = tick.nextRemainderMs
                        if (consumedDelta > 0) {
                            remaining = (remaining - consumedDelta).coerceAtLeast(0)
                            if (remaining <= 0) {
                                lockedOut = true
                                reason = LockReason.ONE_HOUR_LIMIT
                                paused = false
                                breakUnlockAt = input.nowMillis + input.breakDurationSeconds * 1000L
                                shouldResetParentUnlocked = true
                                nextAnchor = 0L
                                nextRemainder = 0L
                                effect = PolicyTransitionEffect.ENTERED_ONE_HOUR_LIMIT
                            }
                        }
                    }
                }
            }
        }

        val breakRemainingSeconds = if (lockedOut && reason == LockReason.ONE_HOUR_LIMIT && breakUnlockAt > input.nowMillis) {
            ((breakUnlockAt - input.nowMillis + 999L) / 1000L).toInt().coerceAtLeast(0)
        } else {
            0
        }
        val effectiveRemaining = if (curfewActive || lockedOut) {
            0
        } else {
            minOf(remaining, secondsUntilCurfew)
        }

        val allowForUninstall = input.isUninstallAuthorized
        val shouldBlockNetwork = !allowForUninstall && mode == WatchMode.KIDS &&
            (lockedOut || paused || standby || curfewActive)
        val shouldShowOverlay = !allowForUninstall &&
            (standby || (mode == WatchMode.KIDS && (lockedOut || paused)))
        val shouldMute = shouldShowOverlay
        val shouldShowWarning = !allowForUninstall &&
            mode == WatchMode.KIDS &&
            !lockedOut &&
            !paused &&
            !standby &&
            !curfewActive &&
            effectiveRemaining in 1..WARNING_THRESHOLD_SECONDS

        return LockPolicyDecision(
            effectiveRole = DeviceRole.TV_GUARD,
            effectiveMode = mode,
            isClockTrusted = clockTrusted,
            inBootGrace = inBootGrace,
            shouldRepairTrustedClock = shouldRepairClock,
            isCurfewActive = curfewActive,
            currentHour24 = hour,
            secondsUntilCurfew = secondsUntilCurfew,
            remainingSeconds = remaining,
            isKidsLockedOut = lockedOut,
            lockReason = reason,
            isTimerPaused = paused,
            isTvStandbyBlackout = standby,
            breakUnlockAtMillis = breakUnlockAt,
            breakRemainingSeconds = breakRemainingSeconds,
            effectiveRemainingSeconds = effectiveRemaining,
            shouldBlockNetwork = shouldBlockNetwork,
            shouldShowLockOverlay = shouldShowOverlay,
            shouldMuteAudio = shouldMute,
            shouldShowOneMinuteWarning = shouldShowWarning,
            shouldResetParentUnlocked = shouldResetParentUnlocked,
            transitionEffect = effect,
            consumedDeltaSeconds = consumedDelta,
            nextCountdownAnchorMs = nextAnchor,
            nextCountdownRemainderMs = nextRemainder
        )
    }

    /**
     * Quick helper for services/receivers checking whether VPN should block using only
     * persisted preferences (e.g., if process restarted without an active GuardState).
     */
    fun shouldBlockFromPrefs(
        isTvDevice: Boolean,
        deviceRole: DeviceRole,
        activeMode: WatchMode,
        kidsRemainingSeconds: Int,
        watchLimitSeconds: Int,
        breakDurationSeconds: Int,
        isKidsLockedOut: Boolean,
        lockReason: LockReason,
        isTimerPaused: Boolean,
        isTvStandbyBlackout: Boolean,
        breakUnlockAtMillis: Long,
        nowMillis: Long,
        buildTimeMillis: Long,
        lastTrustedClockMillis: Long,
        nowElapsedMs: Long,
        bootCurfewGraceUntilElapsedMs: Long,
        isUninstallAuthorized: Boolean
    ): Boolean {
        return evaluate(
            LockPolicyInput(
                isTvDevice = isTvDevice,
                deviceRole = deviceRole,
                activeMode = activeMode,
                kidsRemainingSeconds = kidsRemainingSeconds,
                watchLimitSeconds = watchLimitSeconds,
                breakDurationSeconds = breakDurationSeconds,
                isKidsLockedOut = isKidsLockedOut,
                lockReason = lockReason,
                isTimerPaused = isTimerPaused,
                isTvStandbyBlackout = isTvStandbyBlackout,
                breakUnlockAtMillis = breakUnlockAtMillis,
                nowMillis = nowMillis,
                buildTimeMillis = buildTimeMillis,
                lastTrustedClockMillis = lastTrustedClockMillis,
                nowElapsedMs = nowElapsedMs,
                bootCurfewGraceUntilElapsedMs = bootCurfewGraceUntilElapsedMs,
                isUninstallAuthorized = isUninstallAuthorized,
                shouldConsumeCountdown = false
            )
        ).shouldBlockNetwork
    }
}
