package com.example

import com.example.data.model.DeviceRole
import com.example.data.model.LockReason
import com.example.data.model.WatchMode
import com.example.domain.LockPolicyEngine
import com.example.domain.LockPolicyInput
import com.example.domain.PolicyTransitionEffect
import java.util.Calendar
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class LockPolicyEngineTest {

    private fun timeOf(year: Int, month: Int, day: Int, hour: Int, minute: Int = 0, second: Int = 0): Long {
        return Calendar.getInstance().apply {
            set(year, month - 1, day, hour, minute, second)
            set(Calendar.MILLISECOND, 0)
        }.timeInMillis
    }

    private fun baseInput(
        nowMillis: Long = timeOf(2026, 6, 15, 14, 0),
        nowElapsedMs: Long = 100_000L
    ) = LockPolicyInput(
        isTvDevice = true,
        deviceRole = DeviceRole.TV_GUARD,
        activeMode = WatchMode.KIDS,
        kidsRemainingSeconds = 3600,
        watchLimitSeconds = 3600,
        breakDurationSeconds = 3600,
        isKidsLockedOut = false,
        lockReason = LockReason.NONE,
        isTimerPaused = false,
        isTvStandbyBlackout = false,
        breakUnlockAtMillis = 0L,
        nowMillis = nowMillis,
        buildTimeMillis = timeOf(2025, 1, 1, 0, 0),
        lastTrustedClockMillis = 0L,
        nowElapsedMs = nowElapsedMs,
        bootCurfewGraceUntilElapsedMs = 0L
    )

    @Test
    fun `trusted clock enforces strict 2024 to 2035 year window`() {
        val build = timeOf(2024, 1, 1, 0, 0)
        assertFalse(LockPolicyEngine.isClockTrusted(timeOf(2023, 12, 31, 23, 59), build, 0L))
        assertTrue(LockPolicyEngine.isClockTrusted(timeOf(2024, 1, 1, 0, 0), build, 0L))
        assertTrue(LockPolicyEngine.isClockTrusted(timeOf(2026, 6, 15, 12, 0), build, 0L))
        assertTrue(LockPolicyEngine.isClockTrusted(timeOf(2035, 12, 31, 23, 59), build, 0L))
        assertFalse(LockPolicyEngine.isClockTrusted(timeOf(2036, 1, 1, 0, 0), build, 0L))
        assertFalse(LockPolicyEngine.isClockTrusted(timeOf(2099, 1, 1, 0, 0), build, 0L))
    }

    @Test
    fun `trusted clock rejects rollback greater than 10 minutes but ignores corrupted stored clock`() {
        val now = timeOf(2026, 6, 15, 14, 0)
        val build = timeOf(2025, 1, 1, 0, 0)
        // Small jitter (5 min) allowed
        assertTrue(LockPolicyEngine.isClockTrusted(now, build, now + 5 * 60_000L))
        // Large rollback (15 min) rejected
        assertFalse(LockPolicyEngine.isClockTrusted(now, build, now + 15 * 60_000L))
        // Corrupted far-future stored clock (2099) is ignored so TV clock stays trusted and flagged for repair
        val farFuture = timeOf(2099, 5, 1, 12, 0)
        val decision = LockPolicyEngine.evaluate(baseInput(nowMillis = now).copy(lastTrustedClockMillis = farFuture))
        assertTrue(decision.isClockTrusted)
        assertTrue(decision.shouldRepairTrustedClock)
    }

    @Test
    fun `bedtime curfew enforces 21_00 to 06_00 boundaries accurately`() {
        val d2059 = LockPolicyEngine.evaluate(baseInput(nowMillis = timeOf(2026, 6, 15, 20, 59, 59)))
        assertFalse(d2059.isCurfewActive)
        assertFalse(d2059.isKidsLockedOut)
        assertFalse(d2059.shouldBlockNetwork)

        val d2100 = LockPolicyEngine.evaluate(baseInput(nowMillis = timeOf(2026, 6, 15, 21, 0, 0)))
        assertTrue(d2100.isCurfewActive)
        assertTrue(d2100.isKidsLockedOut)
        assertEquals(LockReason.BEDTIME_CURFEW, d2100.lockReason)
        assertTrue(d2100.shouldBlockNetwork)
        assertTrue(d2100.shouldShowLockOverlay)
        assertTrue(d2100.shouldMuteAudio)
        assertTrue(d2100.shouldResetParentUnlocked)
        assertEquals(PolicyTransitionEffect.ENTERED_CURFEW, d2100.transitionEffect)

        val d0559 = LockPolicyEngine.evaluate(baseInput(nowMillis = timeOf(2026, 6, 16, 5, 59, 59)))
        assertTrue(d0559.isCurfewActive)
        assertTrue(d0559.shouldBlockNetwork)

        val d0600 = LockPolicyEngine.evaluate(
            baseInput(nowMillis = timeOf(2026, 6, 16, 6, 0, 0)).copy(
                isKidsLockedOut = true,
                lockReason = LockReason.BEDTIME_CURFEW
            )
        )
        assertFalse(d0600.isCurfewActive)
        assertFalse(d0600.isKidsLockedOut)
        assertFalse(d0600.shouldBlockNetwork)
        assertEquals(PolicyTransitionEffect.EXITED_CURFEW_TO_UNLOCKED, d0600.transitionEffect)
    }

    @Test
    fun `cold boot grace clears false curfew for 60s and locks after grace expires`() {
        val night = timeOf(2026, 6, 15, 22, 0)
        val graceEnd = 100_000L + LockPolicyEngine.BOOT_CURFEW_GRACE_MS

        val duringGrace = LockPolicyEngine.evaluate(
            baseInput(nowMillis = night, nowElapsedMs = 120_000L).copy(
                isKidsLockedOut = true,
                lockReason = LockReason.BEDTIME_CURFEW,
                bootCurfewGraceUntilElapsedMs = graceEnd
            )
        )
        assertTrue(duringGrace.inBootGrace)
        assertFalse(duringGrace.isCurfewActive)
        assertFalse(duringGrace.isKidsLockedOut)
        assertFalse(duringGrace.shouldBlockNetwork)
        assertEquals(PolicyTransitionEffect.CLEARED_UNSYNCED_CURFEW, duringGrace.transitionEffect)

        val afterGrace = LockPolicyEngine.evaluate(
            baseInput(nowMillis = night, nowElapsedMs = graceEnd).copy(
                bootCurfewGraceUntilElapsedMs = graceEnd
            )
        )
        assertFalse(afterGrace.inBootGrace)
        assertTrue(afterGrace.isCurfewActive)
        assertTrue(afterGrace.isKidsLockedOut)
        assertTrue(afterGrace.shouldBlockNetwork)
    }

    @Test
    fun `computeElapsedDelta subtracts real elapsed time and never fakes 1s per delay`() {
        // First anchor call -> 0s consumed
        val r0 = LockPolicyEngine.computeElapsedDelta(nowElapsedMs = 10_000L, lastAnchorMs = 0L, remainderMs = 0L)
        assertEquals(0, r0.deltaSeconds)
        assertEquals(10_000L, r0.nextAnchorMs)
        assertEquals(0L, r0.nextRemainderMs)

        // 500ms elapsed -> 0s consumed, 500ms accumulated
        val r1 = LockPolicyEngine.computeElapsedDelta(nowElapsedMs = 10_500L, lastAnchorMs = 10_000L, remainderMs = 0L)
        assertEquals(0, r1.deltaSeconds)
        assertEquals(500L, r1.nextRemainderMs)

        // Another 600ms elapsed -> 1100ms total -> 1s consumed, 100ms remainder
        val r2 = LockPolicyEngine.computeElapsedDelta(nowElapsedMs = 11_100L, lastAnchorMs = r1.nextAnchorMs, remainderMs = r1.nextRemainderMs)
        assertEquals(1, r2.deltaSeconds)
        assertEquals(100L, r2.nextRemainderMs)

        // 5000ms jump -> 5s consumed
        val r3 = LockPolicyEngine.computeElapsedDelta(nowElapsedMs = 16_100L, lastAnchorMs = r2.nextAnchorMs, remainderMs = r2.nextRemainderMs)
        assertEquals(5, r3.deltaSeconds)
        assertEquals(100L, r3.nextRemainderMs)

        // Huge jump caps at MAX_SINGLE_TICK_SECONDS (300s)
        val rCap = LockPolicyEngine.computeElapsedDelta(nowElapsedMs = 1_000_000L, lastAnchorMs = 1_000L, remainderMs = 0L)
        assertEquals(LockPolicyEngine.MAX_SINGLE_TICK_SECONDS, rCap.deltaSeconds)
        assertEquals(0L, rCap.nextRemainderMs)

        // Backward elapsed (reboot/reset) -> 0s consumed, re-anchors safely
        val rBack = LockPolicyEngine.computeElapsedDelta(nowElapsedMs = 500L, lastAnchorMs = 10_000L, remainderMs = 400L)
        assertEquals(0, rBack.deltaSeconds)
        assertEquals(500L, rBack.nextAnchorMs)
        assertEquals(0L, rBack.nextRemainderMs)
    }

    @Test
    fun `one hour limit transitions to break cooldown resets parent flag and auto unlocks`() {
        val now = timeOf(2026, 6, 15, 14, 0)
        val hitLimit = LockPolicyEngine.evaluate(
            baseInput(nowMillis = now, nowElapsedMs = 20_000L).copy(
                kidsRemainingSeconds = 3,
                shouldConsumeCountdown = true,
                lastCountdownAnchorMs = 15_000L,
                countdownRemainderMs = 0L
            )
        )
        assertEquals(0, hitLimit.remainingSeconds)
        assertTrue(hitLimit.isKidsLockedOut)
        assertEquals(LockReason.ONE_HOUR_LIMIT, hitLimit.lockReason)
        assertTrue(hitLimit.shouldBlockNetwork)
        assertTrue(hitLimit.shouldShowLockOverlay)
        assertTrue(hitLimit.shouldMuteAudio)
        assertTrue(hitLimit.shouldResetParentUnlocked)
        assertEquals(PolicyTransitionEffect.ENTERED_ONE_HOUR_LIMIT, hitLimit.transitionEffect)
        assertEquals(now + 3600_000L, hitLimit.breakUnlockAtMillis)

        // After 60 min break expires -> auto unlock and reset parent unlocked flag
        val afterBreak = LockPolicyEngine.evaluate(
            baseInput(nowMillis = now + 3600_000L).copy(
                kidsRemainingSeconds = 0,
                isKidsLockedOut = true,
                lockReason = LockReason.ONE_HOUR_LIMIT,
                breakUnlockAtMillis = now + 3600_000L
            )
        )
        assertFalse(afterBreak.isKidsLockedOut)
        assertFalse(afterBreak.shouldBlockNetwork)
        assertFalse(afterBreak.shouldShowLockOverlay)
        assertFalse(afterBreak.shouldMuteAudio)
        assertEquals(3600, afterBreak.remainingSeconds)
        assertTrue(afterBreak.shouldResetParentUnlocked)
        assertEquals(PolicyTransitionEffect.BREAK_COOLDOWN_EXPIRED, afterBreak.transitionEffect)
    }

    @Test
    fun `phone role is never locked blocked muted or overlaid even during curfew or stale lockout`() {
        val night = timeOf(2026, 6, 15, 23, 30)
        val decision = LockPolicyEngine.evaluate(
            baseInput(nowMillis = night).copy(
                isTvDevice = false,
                deviceRole = DeviceRole.TV_GUARD,
                activeMode = WatchMode.KIDS,
                kidsRemainingSeconds = 0,
                isKidsLockedOut = true,
                lockReason = LockReason.BEDTIME_CURFEW,
                isTimerPaused = true,
                isTvStandbyBlackout = true
            )
        )
        assertEquals(DeviceRole.PARENT_REMOTE, decision.effectiveRole)
        assertEquals(WatchMode.FAMILY, decision.effectiveMode)
        assertFalse(decision.isKidsLockedOut)
        assertFalse(decision.shouldBlockNetwork)
        assertFalse(decision.shouldShowLockOverlay)
        assertFalse(decision.shouldMuteAudio)
        assertFalse(decision.shouldShowOneMinuteWarning)
    }

    @Test
    fun `one minute warning triggers strictly in final 60 seconds for watch limit and curfew`() {
        val d61 = LockPolicyEngine.evaluate(baseInput().copy(kidsRemainingSeconds = 61))
        assertFalse(d61.shouldShowOneMinuteWarning)

        val d60 = LockPolicyEngine.evaluate(baseInput().copy(kidsRemainingSeconds = 60))
        assertTrue(d60.shouldShowOneMinuteWarning)
        assertFalse(d60.shouldBlockNetwork)
        assertFalse(d60.shouldMuteAudio)

        val d1 = LockPolicyEngine.evaluate(baseInput().copy(kidsRemainingSeconds = 1))
        assertTrue(d1.shouldShowOneMinuteWarning)

        // Curfew approaching at 20:59:15 (45s left) with plenty of watch time remaining
        val dCurfew45 = LockPolicyEngine.evaluate(
            baseInput(nowMillis = timeOf(2026, 6, 15, 20, 59, 15)).copy(kidsRemainingSeconds = 1800)
        )
        assertTrue(dCurfew45.shouldShowOneMinuteWarning)
        assertEquals(45, dCurfew45.effectiveRemainingSeconds)
        assertFalse(dCurfew45.shouldBlockNetwork)

        // Curfew at 20:58:59 (61s left) -> no warning yet
        val dCurfew61 = LockPolicyEngine.evaluate(
            baseInput(nowMillis = timeOf(2026, 6, 15, 20, 58, 59)).copy(kidsRemainingSeconds = 1800)
        )
        assertFalse(dCurfew61.shouldShowOneMinuteWarning)
    }

    @Test
    fun `one minute warning is suppressed when locked paused standby family or uninstall authorized`() {
        assertFalse(
            LockPolicyEngine.evaluate(
                baseInput().copy(kidsRemainingSeconds = 0, isKidsLockedOut = true, lockReason = LockReason.ONE_HOUR_LIMIT)
            ).shouldShowOneMinuteWarning
        )
        assertFalse(
            LockPolicyEngine.evaluate(
                baseInput().copy(kidsRemainingSeconds = 30, isTimerPaused = true)
            ).shouldShowOneMinuteWarning
        )
        assertFalse(
            LockPolicyEngine.evaluate(
                baseInput().copy(kidsRemainingSeconds = 30, isTvStandbyBlackout = true)
            ).shouldShowOneMinuteWarning
        )
        assertFalse(
            LockPolicyEngine.evaluate(
                baseInput().copy(kidsRemainingSeconds = 30, activeMode = WatchMode.FAMILY)
            ).shouldShowOneMinuteWarning
        )
        assertFalse(
            LockPolicyEngine.evaluate(
                baseInput().copy(kidsRemainingSeconds = 30, isUninstallAuthorized = true)
            ).shouldShowOneMinuteWarning
        )
    }
}
