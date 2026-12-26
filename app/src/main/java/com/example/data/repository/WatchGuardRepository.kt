package com.example.data.repository

import android.content.Context
import android.net.VpnService
import android.os.PowerManager
import com.example.data.local.GuardPreferences
import com.example.data.local.SecurityVaultDao
import com.example.data.local.SecurityVaultEntity
import com.example.data.local.WatchDao
import com.example.data.local.WatchSessionEntity
import com.example.data.model.DailyUsagePoint
import com.example.data.model.DeviceRole
import com.example.data.model.GuardState
import com.example.data.model.LockReason
import com.example.data.model.PinVerifyResult
import com.example.data.model.WatchMode
import com.example.data.model.WeeklyReportUiState
import com.example.data.security.PinCryptoHelper
import com.example.service.BreakUnlockAlarmScheduler
import com.example.service.KidShieldVpnService
import com.example.service.TvLockOverlayController
import com.example.service.TvPowerController
import com.example.service.WatchGuardForegroundService
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

class WatchGuardRepository(
    private val context: Context,
    private val prefs: GuardPreferences,
    private val watchDao: WatchDao,
    private val securityVaultDao: SecurityVaultDao? = null
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val mutex = Mutex()

    @Volatile
    private var latestWeeklySnapshot: WeeklyReportUiState = WeeklyReportUiState()

    @Volatile
    private var activeServerPort: Int = 8745

    private var activeSessionId: Long = prefs.activeSessionId
    private var activeSessionMode: WatchMode? = null
    private var activeSessionDurationSeconds: Int = 0
    private var isParentUnlockedInApp: Boolean = false
    private var cachedKidsRemainingSeconds: Int = prefs.kidsRemainingSeconds
    private var ticksSinceLastRemainingFlush: Int = 0
    private var lastCountdownElapsedMs: Long = 0L

    @Volatile
    private var bootCurfewGraceUntilElapsedMs: Long = 0L

    private val _guardState = MutableStateFlow(buildInitialGuardState())
    val guardState: StateFlow<GuardState> = _guardState.asStateFlow()

    init {
        scope.launch {
            mutex.withLock {
                restoreOrEvaluateStateLocked(isBoot = false)
            }
        }
    }

    fun observeWeeklyReport(): Flow<WeeklyReportUiState> {
        val sevenDaysAgoMillis = startOfDayMillisOffset(-6)
        return watchDao.observeSessionsSince(sevenDaysAgoMillis).map { sessions ->
            buildWeeklyReport(sessions).also { latestWeeklySnapshot = it }
        }
    }

    fun getWeeklyReportSnapshot(): WeeklyReportUiState = latestWeeklySnapshot

    fun updateServerPort(port: Int) {
        activeServerPort = port
        _guardState.value = _guardState.value.copy(
            tvServerPort = port,
            tvLocalIp = com.example.remote.TvRemoteServer.getLocalIpv4Address()
        )
    }

    fun refreshVpnPermissionState() {
        val granted = VpnService.prepare(context) == null
        _guardState.value = _guardState.value.copy(isVpnPermissionGranted = granted)
    }

    fun refreshDeviceAdminState() {
        val active = TvPowerController.isDeviceAdminActive(context)
        _guardState.value = _guardState.value.copy(isDeviceAdminActive = active)
    }

    fun refreshOverlayPermissionState() {
        val granted = TvLockOverlayController.canDrawOverlays(context)
        _guardState.value = _guardState.value.copy(isOverlayPermissionGranted = granted)
    }

    fun refreshBatteryOptimizationState() {
        _guardState.value = _guardState.value.copy(
            isIgnoringBatteryOptimizations = checkIgnoringBatteryOptimizations()
        )
    }

    private fun checkIgnoringBatteryOptimizations(): Boolean {
        val pm = context.getSystemService(Context.POWER_SERVICE) as? PowerManager ?: return false
        return if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.M) {
            runCatching { pm.isIgnoringBatteryOptimizations(context.packageName) }.getOrDefault(false)
        } else {
            true
        }
    }

    suspend fun flushRemainingSecondsNow(resetElapsedAnchor: Boolean = false) = mutex.withLock {
        if (prefs.deviceRole == DeviceRole.TV_GUARD) {
            prefs.kidsRemainingSeconds = cachedKidsRemainingSeconds
            ticksSinceLastRemainingFlush = 0
            if (resetElapsedAnchor) {
                lastCountdownElapsedMs = 0L
            }
        }
    }

    suspend fun onTick() {
        mutex.withLock {
            val nowMillis = System.currentTimeMillis()
            val cal = Calendar.getInstance().apply { timeInMillis = nowMillis }

            // Phone / Parent Remote role NEVER runs the TV timer, NEVER locks out, NEVER cuts phone VPN
            if (prefs.deviceRole == DeviceRole.PARENT_REMOTE) {
                lastCountdownElapsedMs = 0L
                if (activeSessionId > 0L) {
                    closeActiveSessionLocked("PHONE_REMOTE", nowMillis)
                }
                prefs.isKidsLockedOut = false
                prefs.lockReason = LockReason.NONE
                prefs.breakUnlockAtMillis = 0L
                prefs.isTimerPaused = false
                prefs.isTvStandbyBlackout = false
                prefs.isAudioMutedByLockout = false
                if (prefs.uninstallProtectionEnabled) {
                    prefs.uninstallProtectionEnabled = false
                }
                TvPowerController.removeDeviceAdmin(context)
                com.example.service.GuardWatchdogScheduler.cancelAll(context)
                BreakUnlockAlarmScheduler.cancel(context)
                KidShieldVpnService.stopBlock(context)
                publishStateLocked(
                    nowMillis = nowMillis,
                    cal = cal,
                    mode = WatchMode.FAMILY,
                    remaining = prefs.watchLimitSeconds,
                    lockedOut = false,
                    reason = LockReason.NONE,
                    paused = false,
                    breakUnlockAtMillis = 0L
                )
                return@withLock
            }

            val hour = cal.get(Calendar.HOUR_OF_DAY)
            val clockTrusted = isSystemClockTrusted(nowMillis)
            val inBootGrace = isInBootCurfewGrace()
            if (clockTrusted && !inBootGrace) {
                recordTrustedClockIfNeeded(nowMillis)
            }
            val isCurfew = clockTrusted && !inBootGrace && isCurfewHour(hour)

            val mode = prefs.activeMode
            var remaining = cachedKidsRemainingSeconds
            var lockedOut = prefs.isKidsLockedOut
            var reason = prefs.lockReason
            var paused = prefs.isTimerPaused
            var breakUnlockAt = prefs.breakUnlockAtMillis

            if (mode == WatchMode.KIDS) {
                if ((!clockTrusted || inBootGrace) && lockedOut && reason == LockReason.BEDTIME_CURFEW) {
                    // System clock reset/unsynced after TV power loss -> never block internet/NTP with false curfew
                    lockedOut = false
                    reason = LockReason.NONE
                    breakUnlockAt = 0L
                    prefs.isKidsLockedOut = false
                    prefs.lockReason = LockReason.NONE
                    prefs.breakUnlockAtMillis = 0L
                    onExitedLockoutEffectsLocked()
                }
                if (isCurfew) {
                    lastCountdownElapsedMs = 0L
                    if (!lockedOut || reason != LockReason.BEDTIME_CURFEW) {
                        lockedOut = true
                        reason = LockReason.BEDTIME_CURFEW
                        paused = false
                        prefs.isKidsLockedOut = true
                        prefs.lockReason = LockReason.BEDTIME_CURFEW
                        prefs.isTimerPaused = false
                        closeActiveSessionLocked("CURFEW_21H", nowMillis)
                        onEnteredLockoutEffectsLocked(
                            alarmUnlockAtMillis = BreakUnlockAlarmScheduler.computeNextCurfewEndMillis(nowMillis)
                        )
                    }
                } else {
                    // Outside curfew hours: if previously locked due to curfew, either resume waiting for remaining break or auto-unlock!
                    if (lockedOut && reason == LockReason.BEDTIME_CURFEW) {
                        if (breakUnlockAt > nowMillis) {
                            reason = LockReason.ONE_HOUR_LIMIT
                            prefs.lockReason = LockReason.ONE_HOUR_LIMIT
                            BreakUnlockAlarmScheduler.scheduleBreakEnd(context, breakUnlockAt)
                        } else {
                            lockedOut = false
                            reason = LockReason.NONE
                            breakUnlockAt = 0L
                            if (remaining <= 0) {
                                remaining = prefs.watchLimitSeconds
                                prefs.kidsRemainingSeconds = remaining
                            }
                            prefs.isKidsLockedOut = false
                            prefs.lockReason = LockReason.NONE
                            prefs.breakUnlockAtMillis = 0L
                            onExitedLockoutEffectsLocked()
                        }
                    }

                    // Active 1h cooldown break recovery
                    if (lockedOut && reason == LockReason.ONE_HOUR_LIMIT) {
                        val maxAllowedBreakAt = nowMillis + (prefs.breakDurationSeconds + 60) * 1000L
                        if (breakUnlockAt <= 0L || breakUnlockAt > maxAllowedBreakAt) {
                            breakUnlockAt = nowMillis + prefs.breakDurationSeconds * 1000L
                            prefs.breakUnlockAtMillis = breakUnlockAt
                            BreakUnlockAlarmScheduler.scheduleBreakEnd(context, breakUnlockAt)
                        }
                        if (nowMillis >= breakUnlockAt) {
                            // 1h cooldown completed -> reset quota; only restore network if parent didn't remotely power off TV
                            lockedOut = false
                            reason = LockReason.NONE
                            breakUnlockAt = 0L
                            remaining = prefs.watchLimitSeconds
                            cachedKidsRemainingSeconds = remaining
                            ticksSinceLastRemainingFlush = 0
                            prefs.activeMode = WatchMode.KIDS
                            prefs.isKidsLockedOut = false
                            prefs.lockReason = LockReason.NONE
                            prefs.breakUnlockAtMillis = 0L
                            prefs.kidsRemainingSeconds = remaining
                            if (prefs.isTvStandbyBlackout) {
                                paused = true
                                prefs.isTimerPaused = true
                            } else {
                                paused = false
                                prefs.isTimerPaused = false
                                onExitedLockoutEffectsLocked()
                            }
                        }
                    }

                    if (!lockedOut) {
                        if (remaining <= 0) {
                            lastCountdownElapsedMs = 0L
                            lockedOut = true
                            reason = LockReason.ONE_HOUR_LIMIT
                            paused = false
                            breakUnlockAt = nowMillis + prefs.breakDurationSeconds * 1000L
                            prefs.isKidsLockedOut = true
                            prefs.lockReason = LockReason.ONE_HOUR_LIMIT
                            prefs.isTimerPaused = false
                            prefs.breakUnlockAtMillis = breakUnlockAt
                            closeActiveSessionLocked("LIMIT_1H", nowMillis)
                            onEnteredLockoutEffectsLocked(alarmUnlockAtMillis = breakUnlockAt)
                        } else if (!paused && isDisplayInteractive()) {
                            val nowElapsed = android.os.SystemClock.elapsedRealtime()
                            val deltaSeconds = if (lastCountdownElapsedMs <= 0L) {
                                1
                            } else {
                                ((nowElapsed - lastCountdownElapsedMs) / 1000L).toInt().coerceIn(1, 300)
                            }
                            lastCountdownElapsedMs = if (lastCountdownElapsedMs <= 0L || deltaSeconds >= 300) {
                                nowElapsed
                            } else {
                                lastCountdownElapsedMs + deltaSeconds * 1000L
                            }
                            remaining = (remaining - deltaSeconds).coerceAtLeast(0)
                            cachedKidsRemainingSeconds = remaining
                            ticksSinceLastRemainingFlush += deltaSeconds
                            if (ticksSinceLastRemainingFlush >= 5 || remaining <= 0) {
                                prefs.kidsRemainingSeconds = remaining
                                ticksSinceLastRemainingFlush = 0
                            }
                            ensureAndIncrementSessionLocked(WatchMode.KIDS, nowMillis, deltaSeconds)
                            if (remaining <= 0) {
                                lastCountdownElapsedMs = 0L
                                lockedOut = true
                                reason = LockReason.ONE_HOUR_LIMIT
                                breakUnlockAt = nowMillis + prefs.breakDurationSeconds * 1000L
                                prefs.isKidsLockedOut = true
                                prefs.lockReason = LockReason.ONE_HOUR_LIMIT
                                prefs.breakUnlockAtMillis = breakUnlockAt
                                prefs.kidsRemainingSeconds = 0
                                closeActiveSessionLocked("LIMIT_1H", nowMillis)
                                onEnteredLockoutEffectsLocked(alarmUnlockAtMillis = breakUnlockAt)
                            }
                        } else if (paused) {
                            lastCountdownElapsedMs = 0L
                            if (ticksSinceLastRemainingFlush > 0) {
                                prefs.kidsRemainingSeconds = remaining
                                ticksSinceLastRemainingFlush = 0
                            }
                            closeActiveSessionLocked("PAUSED", nowMillis)
                        } else {
                            lastCountdownElapsedMs = 0L
                        }
                    } else {
                        lastCountdownElapsedMs = 0L
                    }
                }
            } else {
                // FAMILY MODE: unlimited viewing, track Family watch session
                lastCountdownElapsedMs = 0L
                ensureAndIncrementSessionLocked(WatchMode.FAMILY, nowMillis)
            }

            publishStateLocked(
                nowMillis = nowMillis,
                cal = cal,
                mode = mode,
                remaining = remaining,
                lockedOut = lockedOut,
                reason = reason,
                paused = paused,
                breakUnlockAtMillis = breakUnlockAt
            )
            if (!_guardState.value.isNetworkBlocked &&
                (KidShieldVpnService.isBlockingActive || KidShieldVpnService.hasOpenTunnel())
            ) {
                KidShieldVpnService.stopBlock(context)
            }
        }
    }

    suspend fun onBootCompleted(applyCurfewGrace: Boolean = true) {
        mutex.withLock {
            bootCurfewGraceUntilElapsedMs = if (applyCurfewGrace) {
                android.os.SystemClock.elapsedRealtime() + BOOT_CURFEW_GRACE_MS
            } else {
                0L
            }
            restoreOrEvaluateStateLocked(isBoot = true)
            if (!_guardState.value.isNetworkBlocked) {
                KidShieldVpnService.stopBlock(context)
                TvPowerController.restoreAudioAfterLockout(context, prefs)
            }
        }
    }

    suspend fun onSystemTimeChanged() {
        mutex.withLock {
            bootCurfewGraceUntilElapsedMs = 0L
            val nowMillis = System.currentTimeMillis()
            val cal = Calendar.getInstance().apply { timeInMillis = nowMillis }
            val year = cal.get(Calendar.YEAR)
            if (year in MIN_TRUSTED_YEAR..MAX_TRUSTED_YEAR &&
                (android.os.Build.TIME <= 0L || nowMillis >= android.os.Build.TIME)
            ) {
                prefs.lastTrustedClockMillis = nowMillis
            }
        }
        onTick()
    }

    suspend fun onTvWakeFromStandby() {
        mutex.withLock {
            if (prefs.deviceRole == DeviceRole.TV_GUARD &&
                !prefs.isTvStandbyBlackout &&
                !prefs.isKidsLockedOut &&
                prefs.isTimerPaused
            ) {
                prefs.isTimerPaused = false
            }
        }
        onTick()
    }

    private suspend fun restoreOrEvaluateStateLocked(isBoot: Boolean) {
        val nowMillis = System.currentTimeMillis()
        val cal = Calendar.getInstance().apply { timeInMillis = nowMillis }

        syncSecurityVaultLocked()
        cachedKidsRemainingSeconds = prefs.kidsRemainingSeconds
        ticksSinceLastRemainingFlush = 0
        lastCountdownElapsedMs = 0L

        if (prefs.isUserUnlocked) {
            runCatching {
                watchDao.closeStaleActiveSessions(
                    reason = if (isBoot) "BOOT_LOCKED" else "PAUSED",
                    endedAt = nowMillis
                )
            }
        }
        activeSessionId = -1L
        prefs.activeSessionId = -1L
        activeSessionMode = null
        activeSessionDurationSeconds = 0

        if (prefs.deviceRole == DeviceRole.PARENT_REMOTE) {
            prefs.isKidsLockedOut = false
            prefs.lockReason = LockReason.NONE
            prefs.breakUnlockAtMillis = 0L
            prefs.isTimerPaused = false
            prefs.isTvStandbyBlackout = false
            prefs.isAudioMutedByLockout = false
            if (prefs.uninstallProtectionEnabled) {
                prefs.uninstallProtectionEnabled = false
            }
            TvPowerController.removeDeviceAdmin(context)
            com.example.service.GuardWatchdogScheduler.cancelAll(context)
            BreakUnlockAlarmScheduler.cancel(context)
            KidShieldVpnService.stopBlock(context)
            publishStateLocked(
                nowMillis = nowMillis,
                cal = cal,
                mode = WatchMode.FAMILY,
                remaining = prefs.watchLimitSeconds,
                lockedOut = false,
                reason = LockReason.NONE,
                paused = false,
                breakUnlockAtMillis = 0L
            )
            return
        }

        if (isBoot) {
            if (prefs.isTvStandbyBlackout) {
                prefs.activeMode = WatchMode.KIDS
                prefs.isTimerPaused = true
                isParentUnlockedInApp = false
            } else {
                // Never strand TV with no internet due to a stale Pause flag from before power-off
                if (prefs.isTimerPaused) {
                    prefs.isTimerPaused = false
                }
                if (prefs.lockToKidsOnBoot) {
                    prefs.activeMode = WatchMode.KIDS
                    isParentUnlockedInApp = false
                }
            }
        }

        val hour = cal.get(Calendar.HOUR_OF_DAY)
        val clockTrusted = isSystemClockTrusted(nowMillis)
        val inBootGrace = isInBootCurfewGrace()
        if (clockTrusted && !inBootGrace) {
            recordTrustedClockIfNeeded(nowMillis)
        }
        val mode = prefs.activeMode
        var remaining = prefs.kidsRemainingSeconds
        var lockedOut = prefs.isKidsLockedOut
        var reason = prefs.lockReason
        var breakUnlockAt = prefs.breakUnlockAtMillis

        if (mode == WatchMode.KIDS) {
            if ((!clockTrusted || inBootGrace) && lockedOut && reason == LockReason.BEDTIME_CURFEW) {
                lockedOut = false
                reason = LockReason.NONE
                breakUnlockAt = 0L
                prefs.isKidsLockedOut = false
                prefs.lockReason = LockReason.NONE
                prefs.breakUnlockAtMillis = 0L
                KidShieldVpnService.stopBlock(context)
            }
            if (clockTrusted && !inBootGrace && isCurfewHour(hour)) {
                lockedOut = true
                reason = LockReason.BEDTIME_CURFEW
                prefs.isKidsLockedOut = true
                prefs.lockReason = LockReason.BEDTIME_CURFEW
                BreakUnlockAlarmScheduler.scheduleBreakEnd(
                    context,
                    BreakUnlockAlarmScheduler.computeNextCurfewEndMillis(nowMillis)
                )
            } else {
                if (lockedOut && reason == LockReason.BEDTIME_CURFEW) {
                    if (breakUnlockAt > nowMillis) {
                        reason = LockReason.ONE_HOUR_LIMIT
                        prefs.lockReason = LockReason.ONE_HOUR_LIMIT
                        BreakUnlockAlarmScheduler.scheduleBreakEnd(context, breakUnlockAt)
                    } else {
                        lockedOut = false
                        reason = LockReason.NONE
                        breakUnlockAt = 0L
                        if (remaining <= 0) {
                            remaining = prefs.watchLimitSeconds
                            prefs.kidsRemainingSeconds = remaining
                        }
                        prefs.isKidsLockedOut = false
                        prefs.lockReason = LockReason.NONE
                        prefs.breakUnlockAtMillis = 0L
                        TvPowerController.restoreAudioAfterLockout(context, prefs)
                        BreakUnlockAlarmScheduler.cancel(context)
                    }
                }

                if (remaining <= 0 || (lockedOut && reason == LockReason.ONE_HOUR_LIMIT)) {
                    if (breakUnlockAt > 0L && nowMillis >= breakUnlockAt) {
                        // Cooldown already finished while device was off/restarting -> restore unless remotely powered off
                        lockedOut = false
                        reason = LockReason.NONE
                        breakUnlockAt = 0L
                        remaining = prefs.watchLimitSeconds
                        cachedKidsRemainingSeconds = remaining
                        prefs.activeMode = WatchMode.KIDS
                        prefs.isKidsLockedOut = false
                        prefs.lockReason = LockReason.NONE
                        prefs.breakUnlockAtMillis = 0L
                        prefs.kidsRemainingSeconds = remaining
                        if (prefs.isTvStandbyBlackout) {
                            prefs.isTimerPaused = true
                        } else {
                            TvPowerController.restoreAudioAfterLockout(context, prefs)
                            BreakUnlockAlarmScheduler.cancel(context)
                        }
                    } else {
                        val maxAllowedBreakAt = nowMillis + (prefs.breakDurationSeconds + 60) * 1000L
                        if (breakUnlockAt <= 0L || breakUnlockAt > maxAllowedBreakAt) {
                            breakUnlockAt = nowMillis + prefs.breakDurationSeconds * 1000L
                            prefs.breakUnlockAtMillis = breakUnlockAt
                        }
                        lockedOut = true
                        reason = LockReason.ONE_HOUR_LIMIT
                        prefs.isKidsLockedOut = true
                        prefs.lockReason = LockReason.ONE_HOUR_LIMIT
                        BreakUnlockAlarmScheduler.scheduleBreakEnd(context, breakUnlockAt)
                    }
                }
            }
        } else {
            TvPowerController.restoreAudioAfterLockout(context, prefs)
            BreakUnlockAlarmScheduler.cancel(context)
        }

        publishStateLocked(
            nowMillis = nowMillis,
            cal = cal,
            mode = mode,
            remaining = remaining,
            lockedOut = lockedOut,
            reason = reason,
            paused = prefs.isTimerPaused,
            breakUnlockAtMillis = breakUnlockAt
        )
    }

    private fun isDisplayInteractive(): Boolean {
        val pm = context.getSystemService(Context.POWER_SERVICE) as? PowerManager ?: return true
        return runCatching { pm.isInteractive }.getOrDefault(true)
    }

    private fun onEnteredLockoutEffectsLocked(alarmUnlockAtMillis: Long = 0L) {
        if (!prefs.isTvDevice || prefs.deviceRole != DeviceRole.TV_GUARD) return
        isParentUnlockedInApp = false
        TvPowerController.muteForLockout(context, prefs)
        if (alarmUnlockAtMillis > System.currentTimeMillis()) {
            BreakUnlockAlarmScheduler.scheduleBreakEnd(context, alarmUnlockAtMillis)
        }
        if (prefs.autoSleepOnLockout) {
            TvPowerController.turnOffTvOrStandby(context)
        }
        WatchGuardForegroundService.bringLockoutToFront(context)
        syncTvEnforcementImmediatelyLocked()
    }

    private fun onExitedLockoutEffectsLocked() {
        BreakUnlockAlarmScheduler.cancel(context)
        TvPowerController.restoreAudioAfterLockout(context, prefs)
        KidShieldVpnService.stopBlock(context)
        syncTvEnforcementImmediatelyLocked()
    }

    suspend fun setupPin(pin: String, source: String = "Đổi PIN trên TV"): Boolean = mutex.withLock {
        if (!PinCryptoHelper.isValidPinFormat(pin)) return@withLock false
        val wasConfigured = prefs.isPinConfigured
        val (hash, salt) = PinCryptoHelper.hashPin(pin)
        val nextCount = if (wasConfigured) prefs.pinChangeCount + 1 else prefs.pinChangeCount
        val now = System.currentTimeMillis()
        prefs.savePinCredentialsAtomic(
            hashBase64 = hash,
            saltBase64 = salt,
            changeCount = nextCount,
            changedAtMillis = now,
            source = source
        )
        prefs.failedPinAttempts = 0
        prefs.pinCooldownUntilMillis = 0L
        if (!wasConfigured && prefs.isTvDevice && prefs.deviceRole == DeviceRole.TV_GUARD) {
            prefs.uninstallProtectionEnabled = true
            prefs.uninstallAuthorizedUntilMillis = 0L
        }
        isParentUnlockedInApp = true
        persistSecurityVaultToRoomLocked()
        refreshSnapshotLocked()
        true
    }

    suspend fun verifyPin(pin: String): PinVerifyResult = mutex.withLock {
        if (!prefs.isPinConfigured) return@withLock PinVerifyResult.NotConfigured
        val now = System.currentTimeMillis()
        val cooldownUntil = prefs.pinCooldownUntilMillis
        if (now < cooldownUntil) {
            val secLeft = ((cooldownUntil - now) / 1000L).toInt().coerceAtLeast(1)
            refreshSnapshotLocked()
            return@withLock PinVerifyResult.Cooldown(secLeft)
        }

        val ok = PinCryptoHelper.verifyPin(pin, prefs.pinHashBase64, prefs.pinSaltBase64)
        if (ok) {
            prefs.failedPinAttempts = 0
            prefs.pinCooldownUntilMillis = 0L
            isParentUnlockedInApp = true
            refreshSnapshotLocked()
            PinVerifyResult.Success
        } else {
            val attempts = prefs.failedPinAttempts + 1
            prefs.failedPinAttempts = attempts
            if (attempts >= MAX_FAILED_ATTEMPTS) {
                prefs.pinCooldownUntilMillis = now + COOLDOWN_MILLIS
                prefs.failedPinAttempts = 0
                refreshSnapshotLocked()
                PinVerifyResult.Cooldown((COOLDOWN_MILLIS / 1000L).toInt())
            } else {
                refreshSnapshotLocked()
                PinVerifyResult.WrongPin(MAX_FAILED_ATTEMPTS - attempts)
            }
        }
    }

    suspend fun setDeviceRole(role: DeviceRole) = mutex.withLock {
        val now = System.currentTimeMillis()
        closeActiveSessionLocked("ROLE_CHANGED", now)
        prefs.deviceRole = role
        if (prefs.deviceRole == DeviceRole.PARENT_REMOTE) {
            prefs.tvServerEnabled = false
            prefs.isKidsLockedOut = false
            prefs.lockReason = LockReason.NONE
            prefs.breakUnlockAtMillis = 0L
            prefs.isTimerPaused = false
            prefs.isTvStandbyBlackout = false
            prefs.isAudioMutedByLockout = false
            BreakUnlockAlarmScheduler.cancel(context)
            KidShieldVpnService.stopBlock(context)
        } else {
            prefs.tvServerEnabled = true
            prefs.activeMode = WatchMode.KIDS
            isParentUnlockedInApp = false
        }
        restoreOrEvaluateStateLocked(isBoot = false)
    }

    suspend fun switchToFamilyMode() = mutex.withLock {
        if (prefs.deviceRole != DeviceRole.TV_GUARD) return@withLock
        val now = System.currentTimeMillis()
        closeActiveSessionLocked("SWITCHED_MODE", now)
        lastCountdownElapsedMs = 0L
        prefs.activeMode = WatchMode.FAMILY
        prefs.isTimerPaused = false
        prefs.isKidsLockedOut = false
        prefs.lockReason = LockReason.NONE
        prefs.breakUnlockAtMillis = 0L
        prefs.isTvStandbyBlackout = false
        isParentUnlockedInApp = true
        refreshSnapshotLocked()
        onExitedLockoutEffectsLocked()
    }

    suspend fun switchToKidsMode(resetIfLocked: Boolean = true) = mutex.withLock {
        if (prefs.deviceRole != DeviceRole.TV_GUARD) return@withLock
        val now = System.currentTimeMillis()
        closeActiveSessionLocked("SWITCHED_MODE", now)
        lastCountdownElapsedMs = 0L
        prefs.activeMode = WatchMode.KIDS
        prefs.isTimerPaused = false
        prefs.isTvStandbyBlackout = false
        isParentUnlockedInApp = false
        if (resetIfLocked && (prefs.isKidsLockedOut || prefs.kidsRemainingSeconds <= 0)) {
            prefs.kidsRemainingSeconds = prefs.watchLimitSeconds
            cachedKidsRemainingSeconds = prefs.watchLimitSeconds
            prefs.isKidsLockedOut = false
            prefs.lockReason = LockReason.NONE
            prefs.breakUnlockAtMillis = 0L
            TvPowerController.restoreAudioAfterLockout(context, prefs)
            BreakUnlockAlarmScheduler.cancel(context)
        }
        restoreOrEvaluateStateLocked(isBoot = false)
        syncTvEnforcementImmediatelyLocked()
    }

    suspend fun grantNewKidsOneHourSession() = mutex.withLock {
        if (prefs.deviceRole != DeviceRole.TV_GUARD) return@withLock
        val now = System.currentTimeMillis()
        closeActiveSessionLocked("GRANTED_NEW_SESSION", now)
        lastCountdownElapsedMs = 0L
        isParentUnlockedInApp = false
        prefs.activeMode = WatchMode.KIDS
        prefs.kidsRemainingSeconds = prefs.watchLimitSeconds
        cachedKidsRemainingSeconds = prefs.watchLimitSeconds
        prefs.isKidsLockedOut = false
        prefs.lockReason = LockReason.NONE
        prefs.breakUnlockAtMillis = 0L
        prefs.isTimerPaused = false
        prefs.isTvStandbyBlackout = false
        TvPowerController.restoreAudioAfterLockout(context, prefs)
        BreakUnlockAlarmScheduler.cancel(context)
        restoreOrEvaluateStateLocked(isBoot = false)
        syncTvEnforcementImmediatelyLocked()
    }

    suspend fun turnOffTvRemotely(): Boolean = mutex.withLock {
        if (!prefs.isTvDevice || prefs.deviceRole != DeviceRole.TV_GUARD) return@withLock false
        val now = System.currentTimeMillis()
        closeActiveSessionLocked("REMOTE_POWER_OFF", now)
        lastCountdownElapsedMs = 0L
        prefs.activeMode = WatchMode.KIDS
        prefs.isTimerPaused = true
        prefs.isTvStandbyBlackout = true
        isParentUnlockedInApp = false
        TvPowerController.muteForLockout(context, prefs)
        val hwSleep = TvPowerController.turnOffTvOrStandby(context)
        refreshSnapshotLocked()
        WatchGuardForegroundService.bringLockoutToFront(context)
        syncTvEnforcementImmediatelyLocked()
        hwSleep
    }

    suspend fun wakeTvFromStandby() = mutex.withLock {
        if (prefs.deviceRole != DeviceRole.TV_GUARD) return@withLock
        lastCountdownElapsedMs = 0L
        prefs.isTvStandbyBlackout = false
        prefs.isTimerPaused = false
        if (prefs.isKidsLockedOut || prefs.kidsRemainingSeconds <= 0) {
            prefs.kidsRemainingSeconds = prefs.watchLimitSeconds
            cachedKidsRemainingSeconds = prefs.watchLimitSeconds
            prefs.isKidsLockedOut = false
            prefs.lockReason = LockReason.NONE
            prefs.breakUnlockAtMillis = 0L
        }
        TvPowerController.restoreAudioAfterLockout(context, prefs)
        BreakUnlockAlarmScheduler.cancel(context)
        restoreOrEvaluateStateLocked(isBoot = false)
        syncTvEnforcementImmediatelyLocked()
    }

    suspend fun toggleKidsTimerPaused() = mutex.withLock {
        if (prefs.deviceRole != DeviceRole.TV_GUARD ||
            prefs.activeMode != WatchMode.KIDS ||
            prefs.isKidsLockedOut
        ) return@withLock
        lastCountdownElapsedMs = 0L
        val newPaused = !prefs.isTimerPaused
        prefs.isTimerPaused = newPaused
        if (newPaused) {
            closeActiveSessionLocked("PAUSED", System.currentTimeMillis())
            TvPowerController.muteForLockout(context, prefs)
        } else {
            TvPowerController.restoreAudioAfterLockout(context, prefs)
        }
        refreshSnapshotLocked()
        syncTvEnforcementImmediatelyLocked()
    }

    private fun syncTvEnforcementImmediatelyLocked() {
        if (prefs.isTvDevice && prefs.deviceRole == DeviceRole.TV_GUARD) {
            WatchGuardForegroundService.syncOverlayImmediately(context)
        } else {
            KidShieldVpnService.stopBlock(context)
        }
    }

    suspend fun setWatchAndBreakMinutes(watchMinutes: Int, breakMinutes: Int) = mutex.withLock {
        prefs.watchLimitMinutes = watchMinutes
        prefs.breakDurationMinutes = breakMinutes
        if (!prefs.isKidsLockedOut) {
            val clamped = minOf(cachedKidsRemainingSeconds, prefs.watchLimitSeconds)
            cachedKidsRemainingSeconds = clamped
            prefs.kidsRemainingSeconds = clamped
        }
        refreshSnapshotLocked()
    }

    suspend fun setShuffledKeypadEnabled(enabled: Boolean) = mutex.withLock {
        prefs.shuffledKeypadEnabled = enabled
        refreshSnapshotLocked()
    }

    suspend fun setLockToKidsOnBoot(enabled: Boolean) = mutex.withLock {
        prefs.lockToKidsOnBoot = enabled
        refreshSnapshotLocked()
    }

    suspend fun setAutoSleepOnLockout(enabled: Boolean) = mutex.withLock {
        prefs.autoSleepOnLockout = enabled
        refreshSnapshotLocked()
    }

    suspend fun setRequirePinForPairedPhone(enabled: Boolean) = mutex.withLock {
        prefs.requirePinForPairedPhone = enabled
        refreshSnapshotLocked()
    }

    suspend fun setTvServerEnabled(enabled: Boolean) = mutex.withLock {
        prefs.tvServerEnabled = enabled
        refreshSnapshotLocked()
    }

    suspend fun setParentOwnerName(name: String) = mutex.withLock {
        prefs.parentOwnerName = name
        persistSecurityVaultToRoomLocked()
        refreshSnapshotLocked()
    }

    suspend fun setUninstallProtectionEnabled(enabled: Boolean) = mutex.withLock {
        if (!prefs.isTvDevice || prefs.deviceRole != DeviceRole.TV_GUARD) {
            prefs.uninstallProtectionEnabled = false
            TvPowerController.removeDeviceAdmin(context)
            refreshSnapshotLocked()
            return@withLock
        }
        prefs.uninstallProtectionEnabled = enabled
        if (!enabled) {
            prefs.uninstallAuthorizedUntilMillis = System.currentTimeMillis() + UNINSTALL_AUTH_WINDOW_MS
            TvPowerController.removeDeviceAdmin(context)
        } else {
            prefs.uninstallAuthorizedUntilMillis = 0L
        }
        persistSecurityVaultToRoomLocked()
        refreshSnapshotLocked()
    }

    suspend fun preparePinVerifiedUninstall() = mutex.withLock {
        prefs.uninstallAuthorizedUntilMillis = System.currentTimeMillis() + UNINSTALL_AUTH_WINDOW_MS
        prefs.uninstallProtectionEnabled = false
        TvPowerController.removeDeviceAdmin(context)
        com.example.service.GuardWatchdogScheduler.cancelAll(context)
        if (prefs.isTvDevice && prefs.deviceRole == DeviceRole.TV_GUARD) {
            prefs.activeMode = WatchMode.FAMILY
            prefs.isTvStandbyBlackout = false
            prefs.isTimerPaused = false
            prefs.isKidsLockedOut = false
            prefs.lockReason = LockReason.NONE
            isParentUnlockedInApp = true
            onExitedLockoutEffectsLocked()
            WatchGuardForegroundService.stop(context)
        }
        persistSecurityVaultToRoomLocked()
        refreshSnapshotLocked()
    }

    fun recordUnauthorizedDisableAttempt() {
        val now = System.currentTimeMillis()
        prefs.lastUnauthorizedDisableAttemptMillis = now
        _guardState.value = _guardState.value.copy(lastUnauthorizedDisableAttemptMillis = now)
    }

    fun saveLastRemoteTv(host: String, port: Int, pairToken: String = "") {
        prefs.saveLastRemoteConnection(host, port, pairToken)
        _guardState.value = _guardState.value.copy(
            lastRemoteTvHost = host.trim(),
            lastRemoteTvPort = port,
            lastRemotePairToken = if (pairToken.isNotBlank()) pairToken.trim() else prefs.lastRemotePairToken
        )
        scope.launch {
            mutex.withLock { persistSecurityVaultToRoomLocked() }
        }
    }

    fun clearLastRemotePairToken() {
        prefs.lastRemotePairToken = ""
        _guardState.value = _guardState.value.copy(lastRemotePairToken = "")
        scope.launch {
            mutex.withLock { persistSecurityVaultToRoomLocked() }
        }
    }

    fun getPairingCode(): String = prefs.pairingCode

    fun getOrEnsurePairToken(): String = prefs.tvPairToken

    fun isValidPairToken(token: String?): Boolean {
        if (token.isNullOrBlank()) return false
        return token == prefs.tvPairToken
    }

    suspend fun regeneratePairingCode() = mutex.withLock {
        prefs.regeneratePairingCode()
        persistSecurityVaultToRoomLocked()
        refreshSnapshotLocked()
    }

    private suspend fun syncSecurityVaultLocked() {
        if (!prefs.isUserUnlocked) return
        val dao = securityVaultDao ?: return
        val vault = runCatching { dao.getVault() }.getOrNull()
        if (vault != null) {
            if (!prefs.isPinConfigured && !vault.pinHashBase64.isNullOrBlank() && !vault.pinSaltBase64.isNullOrBlank()) {
                prefs.savePinCredentialsAtomic(
                    hashBase64 = vault.pinHashBase64,
                    saltBase64 = vault.pinSaltBase64,
                    changeCount = vault.pinChangeCount,
                    changedAtMillis = vault.lastPinChangedAtMillis,
                    source = vault.lastPinChangedSource
                )
            }
            if (prefs.lastRemotePairToken.isBlank() && vault.lastRemotePairToken.isNotBlank()) {
                prefs.saveLastRemoteConnection(
                    host = prefs.lastRemoteTvHost.ifBlank { vault.lastRemoteTvHost },
                    port = if (prefs.lastRemoteTvHost.isNotBlank()) prefs.lastRemoteTvPort else vault.lastRemoteTvPort,
                    pairToken = vault.lastRemotePairToken
                )
            }
            if (vault.tvPairToken.isNotBlank() && prefs.tvPairToken != vault.tvPairToken && !prefs.isPinConfigured) {
                prefs.tvPairToken = vault.tvPairToken
                if (vault.pairingCode.length == 6) {
                    prefs.pairingCode = vault.pairingCode
                }
            }
        }
        persistSecurityVaultToRoomLocked()
    }

    private suspend fun persistSecurityVaultToRoomLocked() {
        if (!prefs.isUserUnlocked) return
        val dao = securityVaultDao ?: return
        runCatching {
            dao.upsertVault(
                SecurityVaultEntity(
                    id = 1,
                    pinHashBase64 = prefs.pinHashBase64,
                    pinSaltBase64 = prefs.pinSaltBase64,
                    pinChangeCount = prefs.pinChangeCount,
                    lastPinChangedAtMillis = prefs.lastPinChangedAtMillis,
                    lastPinChangedSource = prefs.lastPinChangedSource,
                    pairingCode = prefs.pairingCode,
                    tvPairToken = prefs.tvPairToken,
                    lastRemoteTvHost = prefs.lastRemoteTvHost,
                    lastRemoteTvPort = prefs.lastRemoteTvPort,
                    lastRemotePairToken = prefs.lastRemotePairToken,
                    parentOwnerName = prefs.parentOwnerName,
                    updatedAtMillis = System.currentTimeMillis()
                )
            )
        }
    }

    suspend fun lockParentPanel() = mutex.withLock {
        isParentUnlockedInApp = false
        refreshSnapshotLocked()
    }

    private suspend fun ensureAndIncrementSessionLocked(
        mode: WatchMode,
        nowMillis: Long,
        deltaSeconds: Int = 1
    ) {
        if (!prefs.isUserUnlocked) return
        val safeDelta = deltaSeconds.coerceAtLeast(1)
        if (activeSessionId <= 0L || activeSessionMode != mode) {
            if (activeSessionId > 0L) {
                closeActiveSessionLocked("SWITCHED_MODE", nowMillis)
            }
            val newSession = WatchSessionEntity(
                mode = mode.name,
                dateKey = formatDateKey(nowMillis),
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

    private suspend fun closeActiveSessionLocked(reason: String, nowMillis: Long) {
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
        activeSessionId = -1L
        prefs.activeSessionId = -1L
        activeSessionMode = null
        activeSessionDurationSeconds = 0
    }

    private fun refreshSnapshotLocked() {
        val nowMillis = System.currentTimeMillis()
        val cal = Calendar.getInstance().apply { timeInMillis = nowMillis }
        publishStateLocked(
            nowMillis = nowMillis,
            cal = cal,
            mode = prefs.activeMode,
            remaining = prefs.kidsRemainingSeconds,
            lockedOut = prefs.isKidsLockedOut,
            reason = prefs.lockReason,
            paused = prefs.isTimerPaused,
            breakUnlockAtMillis = prefs.breakUnlockAtMillis
        )
    }

    private fun publishStateLocked(
        nowMillis: Long,
        cal: Calendar,
        mode: WatchMode,
        remaining: Int,
        lockedOut: Boolean,
        reason: LockReason,
        paused: Boolean,
        breakUnlockAtMillis: Long
    ) {
        val role = prefs.deviceRole
        val isTvGuard = role == DeviceRole.TV_GUARD
        val hour = cal.get(Calendar.HOUR_OF_DAY)
        val curfewNow = isCurfewActiveNow(cal)
        val secondsUntilCurfew = computeSecondsUntilCurfew(cal)
        val effectiveRemaining = if (!isTvGuard || curfewNow || lockedOut) {
            0
        } else {
            minOf(remaining, secondsUntilCurfew)
        }
        val breakRemaining = if (isTvGuard && lockedOut && reason == LockReason.ONE_HOUR_LIMIT && breakUnlockAtMillis > nowMillis) {
            ((breakUnlockAtMillis - nowMillis + 999L) / 1000L).toInt().coerceAtLeast(0)
        } else {
            0
        }
        val networkBlocked = isTvGuard && mode == WatchMode.KIDS && (lockedOut || paused || curfewNow)
        val vpnGranted = VpnService.prepare(context) == null
        val overlayGranted = TvLockOverlayController.canDrawOverlays(context)
        val cooldownLeft = ((prefs.pinCooldownUntilMillis - nowMillis) / 1000L).toInt().coerceAtLeast(0)

        _guardState.value = GuardState(
            deviceRole = role,
            activeMode = if (isTvGuard) mode else WatchMode.FAMILY,
            isPinConfigured = prefs.isPinConfigured,
            kidsRemainingSeconds = remaining,
            sessionLimitSeconds = prefs.watchLimitSeconds,
            watchLimitMinutes = prefs.watchLimitMinutes,
            breakDurationMinutes = prefs.breakDurationMinutes,
            breakRemainingSeconds = breakRemaining,
            isKidsLockedOut = isTvGuard && lockedOut,
            lockReason = if (isTvGuard) reason else LockReason.NONE,
            isTimerPaused = isTvGuard && paused,
            isNetworkBlocked = networkBlocked,
            isVpnPermissionGranted = vpnGranted,
            isOverlayPermissionGranted = overlayGranted,
            autoSleepOnLockout = prefs.autoSleepOnLockout,
            requirePinForPairedPhone = prefs.requirePinForPairedPhone,
            curfewStartHour = GuardPreferences.CURFEW_START_HOUR,
            curfewEndHour = GuardPreferences.CURFEW_END_HOUR,
            shuffledKeypadEnabled = prefs.shuffledKeypadEnabled,
            lockToKidsOnBoot = prefs.lockToKidsOnBoot,
            currentHour24 = hour,
            currentClockFormatted = formatClock(nowMillis),
            secondsUntilCurfew = secondsUntilCurfew,
            effectiveRemainingSeconds = effectiveRemaining,
            activeSessionDurationSeconds = activeSessionDurationSeconds,
            isParentUnlockedInApp = isParentUnlockedInApp,
            pinCooldownRemainingSeconds = cooldownLeft,
            isTvDevice = prefs.isTvDevice,
            tvServerEnabled = isTvGuard && prefs.tvServerEnabled,
            tvLocalIp = com.example.remote.TvRemoteServer.getLocalIpv4Address(),
            tvServerPort = activeServerPort,
            pairingCode = prefs.pairingCode,
            isDeviceAdminActive = TvPowerController.isDeviceAdminActive(context),
            isTvStandbyBlackout = isTvGuard && prefs.isTvStandbyBlackout,
            lastRemoteTvHost = prefs.lastRemoteTvHost,
            lastRemoteTvPort = prefs.lastRemoteTvPort,
            lastRemotePairToken = prefs.lastRemotePairToken,
            pinChangeCount = prefs.pinChangeCount,
            lastPinChangedAtMillis = prefs.lastPinChangedAtMillis,
            lastPinChangedSource = prefs.lastPinChangedSource,
            parentOwnerName = prefs.parentOwnerName,
            uninstallProtectionEnabled = isTvGuard && prefs.uninstallProtectionEnabled,
            lastUnauthorizedDisableAttemptMillis = if (isTvGuard) prefs.lastUnauthorizedDisableAttemptMillis else 0L,
            isIgnoringBatteryOptimizations = checkIgnoringBatteryOptimizations()
        )
    }

    private fun buildInitialGuardState(): GuardState {
        val nowMillis = System.currentTimeMillis()
        val cal = Calendar.getInstance().apply { timeInMillis = nowMillis }
        val role = prefs.deviceRole
        val isTvGuard = role == DeviceRole.TV_GUARD
        val hour = cal.get(Calendar.HOUR_OF_DAY)
        val clockTrusted = isSystemClockTrusted(nowMillis)
        val inBootGrace = isInBootCurfewGrace()
        val mode = if (isTvGuard) prefs.activeMode else WatchMode.FAMILY
        val remaining = prefs.kidsRemainingSeconds
        val curfewNow = clockTrusted && !inBootGrace && isCurfewHour(hour)
        val breakUnlockAt = prefs.breakUnlockAtMillis
        val breakElapsed = prefs.isKidsLockedOut &&
            prefs.lockReason == LockReason.ONE_HOUR_LIMIT &&
            breakUnlockAt > 0L &&
            nowMillis >= breakUnlockAt
        val clearedUnsyncedCurfew = (!clockTrusted || inBootGrace) &&
            prefs.isKidsLockedOut &&
            prefs.lockReason == LockReason.BEDTIME_CURFEW
        val locked = isTvGuard &&
            mode == WatchMode.KIDS &&
            !breakElapsed &&
            !clearedUnsyncedCurfew &&
            (prefs.isKidsLockedOut || curfewNow || remaining <= 0)
        val reason = when {
            !isTvGuard || clearedUnsyncedCurfew -> LockReason.NONE
            mode == WatchMode.KIDS && curfewNow -> LockReason.BEDTIME_CURFEW
            locked && (prefs.lockReason == LockReason.ONE_HOUR_LIMIT || remaining <= 0) -> LockReason.ONE_HOUR_LIMIT
            else -> prefs.lockReason
        }
        val breakRemaining = if (locked && reason == LockReason.ONE_HOUR_LIMIT && breakUnlockAt > nowMillis) {
            ((breakUnlockAt - nowMillis + 999L) / 1000L).toInt().coerceAtLeast(0)
        } else {
            0
        }
        val networkBlocked = isTvGuard && mode == WatchMode.KIDS && (locked || prefs.isTimerPaused || curfewNow)

        return GuardState(
            deviceRole = role,
            activeMode = mode,
            isPinConfigured = prefs.isPinConfigured,
            kidsRemainingSeconds = remaining,
            sessionLimitSeconds = prefs.watchLimitSeconds,
            watchLimitMinutes = prefs.watchLimitMinutes,
            breakDurationMinutes = prefs.breakDurationMinutes,
            breakRemainingSeconds = breakRemaining,
            isKidsLockedOut = locked,
            lockReason = reason,
            isTimerPaused = isTvGuard && prefs.isTimerPaused,
            isNetworkBlocked = networkBlocked,
            isVpnPermissionGranted = VpnService.prepare(context) == null,
            isOverlayPermissionGranted = TvLockOverlayController.canDrawOverlays(context),
            autoSleepOnLockout = prefs.autoSleepOnLockout,
            requirePinForPairedPhone = prefs.requirePinForPairedPhone,
            shuffledKeypadEnabled = prefs.shuffledKeypadEnabled,
            lockToKidsOnBoot = prefs.lockToKidsOnBoot,
            currentHour24 = hour,
            currentClockFormatted = formatClock(nowMillis),
            secondsUntilCurfew = computeSecondsUntilCurfew(cal),
            effectiveRemainingSeconds = if (!isTvGuard || locked) 0 else minOf(remaining, computeSecondsUntilCurfew(cal)),
            isTvDevice = prefs.isTvDevice,
            tvServerEnabled = isTvGuard && prefs.tvServerEnabled,
            tvLocalIp = com.example.remote.TvRemoteServer.getLocalIpv4Address(),
            tvServerPort = activeServerPort,
            pairingCode = prefs.pairingCode,
            isDeviceAdminActive = TvPowerController.isDeviceAdminActive(context),
            isTvStandbyBlackout = isTvGuard && prefs.isTvStandbyBlackout,
            lastRemoteTvHost = prefs.lastRemoteTvHost,
            lastRemoteTvPort = prefs.lastRemoteTvPort,
            lastRemotePairToken = prefs.lastRemotePairToken,
            pinChangeCount = prefs.pinChangeCount,
            lastPinChangedAtMillis = prefs.lastPinChangedAtMillis,
            lastPinChangedSource = prefs.lastPinChangedSource,
            parentOwnerName = prefs.parentOwnerName,
            uninstallProtectionEnabled = isTvGuard && prefs.uninstallProtectionEnabled,
            lastUnauthorizedDisableAttemptMillis = if (isTvGuard) prefs.lastUnauthorizedDisableAttemptMillis else 0L,
            isIgnoringBatteryOptimizations = checkIgnoringBatteryOptimizations()
        )
    }

    private fun buildWeeklyReport(sessions: List<WatchSessionEntity>): WeeklyReportUiState {
        val byDate = sessions.groupBy { it.dateKey }
        val days = (-6..0).map { offset ->
            val cal = Calendar.getInstance().apply {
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

    private fun isInBootCurfewGrace(): Boolean {
        val graceUntil = bootCurfewGraceUntilElapsedMs
        return graceUntil > 0L && android.os.SystemClock.elapsedRealtime() < graceUntil
    }

    private fun recordTrustedClockIfNeeded(nowMillis: Long) {
        val cal = Calendar.getInstance().apply { timeInMillis = nowMillis }
        val year = cal.get(Calendar.YEAR)
        if (year !in MIN_TRUSTED_YEAR..MAX_TRUSTED_YEAR) return
        val prev = prefs.lastTrustedClockMillis
        val prevCorruptedFuture = prev > 0L &&
            Calendar.getInstance().apply { timeInMillis = prev }.get(Calendar.YEAR) > MAX_TRUSTED_YEAR
        if (prev <= 0L || prevCorruptedFuture || nowMillis - prev >= TRUSTED_CLOCK_SAVE_INTERVAL_MS) {
            prefs.lastTrustedClockMillis = nowMillis
        }
    }

    private fun isSystemClockTrusted(nowMillis: Long): Boolean {
        val cal = Calendar.getInstance().apply { timeInMillis = nowMillis }
        if (cal.get(Calendar.YEAR) < MIN_TRUSTED_YEAR) return false
        if (android.os.Build.TIME > 0L && nowMillis < android.os.Build.TIME) return false
        val lastTrusted = prefs.lastTrustedClockMillis
        if (lastTrusted > 0L) {
            val lastTrustedYear = Calendar.getInstance().apply { timeInMillis = lastTrusted }.get(Calendar.YEAR)
            if (lastTrustedYear in MIN_TRUSTED_YEAR..MAX_TRUSTED_YEAR &&
                nowMillis + CLOCK_ROLLBACK_TOLERANCE_MS < lastTrusted
            ) {
                return false
            }
        }
        return true
    }

    private fun isCurfewActiveNow(cal: Calendar): Boolean {
        return isSystemClockTrusted(cal.timeInMillis) &&
            !isInBootCurfewGrace() &&
            isCurfewHour(cal.get(Calendar.HOUR_OF_DAY))
    }

    private fun isCurfewHour(hour24: Int): Boolean {
        return hour24 >= GuardPreferences.CURFEW_START_HOUR || hour24 < GuardPreferences.CURFEW_END_HOUR
    }

    private fun computeSecondsUntilCurfew(cal: Calendar): Int {
        if (!isSystemClockTrusted(cal.timeInMillis) || isInBootCurfewGrace()) return prefs.watchLimitSeconds
        val hour = cal.get(Calendar.HOUR_OF_DAY)
        if (isCurfewHour(hour)) return 0
        val minute = cal.get(Calendar.MINUTE)
        val second = cal.get(Calendar.SECOND)
        val secondsNow = hour * 3600 + minute * 60 + second
        val curfewSec = GuardPreferences.CURFEW_START_HOUR * 3600
        return (curfewSec - secondsNow).coerceAtLeast(0)
    }

    private fun startOfDayMillisOffset(offsetDays: Int): Long {
        return Calendar.getInstance().apply {
            add(Calendar.DAY_OF_YEAR, offsetDays)
            set(Calendar.HOUR_OF_DAY, 0)
            set(Calendar.MINUTE, 0)
            set(Calendar.SECOND, 0)
            set(Calendar.MILLISECOND, 0)
        }.timeInMillis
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

    private fun formatDateKey(millis: Long): String {
        return SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date(millis))
    }

    private fun formatClock(millis: Long): String {
        return SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date(millis))
    }

    private fun formatShortDate(millis: Long): String {
        return SimpleDateFormat("dd/MM", Locale.getDefault()).format(Date(millis))
    }

    companion object {
        private const val MAX_FAILED_ATTEMPTS = 5
        private const val COOLDOWN_MILLIS = 30_000L
        private const val UNINSTALL_AUTH_WINDOW_MS = 120_000L
        private const val MIN_TRUSTED_YEAR = 2024
        private const val MAX_TRUSTED_YEAR = 2035
        private const val BOOT_CURFEW_GRACE_MS = 60_000L
        private const val CLOCK_ROLLBACK_TOLERANCE_MS = 10 * 60_000L
        private const val TRUSTED_CLOCK_SAVE_INTERVAL_MS = 5 * 60_000L
    }
}
