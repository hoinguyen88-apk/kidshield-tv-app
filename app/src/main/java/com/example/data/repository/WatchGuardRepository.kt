package com.example.data.repository

import android.content.Context
import android.net.VpnService
import android.os.Build
import android.os.PowerManager
import android.os.SystemClock
import com.example.data.local.GuardPreferences
import com.example.data.local.SecurityVaultDao
import com.example.data.local.SecurityVaultEntity
import com.example.data.local.WatchDao
import com.example.data.model.DeviceRole
import com.example.data.model.GuardState
import com.example.data.model.LockReason
import com.example.data.model.PinVerifyResult
import com.example.data.model.WatchMode
import com.example.data.model.WeeklyReportUiState
import com.example.data.security.PinCryptoHelper
import com.example.domain.LockPolicyDecision
import com.example.domain.LockPolicyEngine
import com.example.domain.LockPolicyInput
import com.example.domain.PolicyTransitionEffect
import com.example.remote.LanNetworkResolver
import com.example.remote.TvRemoteServer
import com.example.service.BreakUnlockAlarmScheduler
import com.example.service.GuardWatchdogScheduler
import com.example.service.KidShieldVpnService
import com.example.service.TvLockOverlayController
import com.example.service.TvPowerController
import com.example.service.WatchGuardForegroundService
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
    private val securityVaultDao: SecurityVaultDao? = null,
    private val wallClockProvider: () -> Long = { System.currentTimeMillis() },
    private val elapsedRealtimeProvider: () -> Long = { SystemClock.elapsedRealtime() },
    private val buildTimeProvider: () -> Long = { Build.TIME },
    private val displayInteractiveProvider: (() -> Boolean)? = null
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val mutex = Mutex()
    private val sessionTracker = WatchSessionTracker(prefs, watchDao)

    @Volatile
    private var latestWeeklySnapshot: WeeklyReportUiState = WeeklyReportUiState()

    @Volatile
    private var activeServerPort: Int = TvRemoteServer.DEFAULT_PORT

    @Volatile
    internal var bootCurfewGraceUntilElapsedMs: Long = 0L
        private set

    private var isParentUnlockedInApp: Boolean = false
    private var cachedKidsRemainingSeconds: Int = prefs.kidsRemainingSeconds
    private var ticksSinceLastRemainingFlush: Int = 0
    private var lastCountdownAnchorMs: Long = 0L
    private var countdownRemainderMs: Long = 0L

    @Volatile
    private var activeParentMessage: String = ""

    @Volatile
    private var parentMessageExpiresAtElapsedMs: Long = 0L

    @Volatile
    private var hasInitialized: Boolean = false

    private val _guardState = MutableStateFlow(evaluateAndBuildState(consumeCountdown = false).first)
    val guardState: StateFlow<GuardState> = _guardState.asStateFlow()

    init {
        scope.launch {
            mutex.withLock {
                if (!hasInitialized) {
                    restoreOrEvaluateStateLocked(isBoot = false)
                }
            }
        }
    }

    fun observeWeeklyReport(): Flow<WeeklyReportUiState> {
        val sevenDaysAgoMillis = WeeklyReportBuilder.startOfDayMillisOffset(-6, wallClockProvider())
        return watchDao.observeSessionsSince(sevenDaysAgoMillis).map { sessions ->
            WeeklyReportBuilder.build(sessions, wallClockProvider()).also { latestWeeklySnapshot = it }
        }
    }

    fun getWeeklyReportSnapshot(): WeeklyReportUiState = latestWeeklySnapshot

    fun updateServerPort(port: Int) {
        activeServerPort = port
        _guardState.value = _guardState.value.copy(
            tvServerPort = port,
            tvLocalIp = LanNetworkResolver.getLocalIpv4Address()
        )
    }

    fun refreshVpnPermissionState() {
        _guardState.value = _guardState.value.copy(
            isVpnPermissionGranted = VpnService.prepare(context) == null
        )
    }

    fun refreshDeviceAdminState() {
        _guardState.value = _guardState.value.copy(
            isDeviceAdminActive = TvPowerController.isDeviceAdminActive(context)
        )
    }

    fun refreshOverlayPermissionState() {
        _guardState.value = _guardState.value.copy(
            isOverlayPermissionGranted = TvLockOverlayController.canDrawOverlays(context)
        )
    }

    fun refreshBatteryOptimizationState() {
        _guardState.value = _guardState.value.copy(
            isIgnoringBatteryOptimizations = checkIgnoringBatteryOptimizations()
        )
    }

    fun shouldBlockNetworkNowFromPolicy(): Boolean {
        return evaluateDecisionOnly(consumeCountdown = false).shouldBlockNetwork
    }

    suspend fun flushRemainingSecondsNow(resetElapsedAnchor: Boolean = false) = mutex.withLock {
        if (prefs.deviceRole == DeviceRole.TV_GUARD) {
            prefs.kidsRemainingSeconds = cachedKidsRemainingSeconds
            ticksSinceLastRemainingFlush = 0
            if (resetElapsedAnchor) {
                resetCountdownAnchor()
            }
        }
    }

    suspend fun onTick() {
        mutex.withLock {
            if (!hasInitialized) {
                restoreOrEvaluateStateLocked(isBoot = false)
            }
            val nowMillis = wallClockProvider()
            val (state, decision) = evaluateAndBuildState(consumeCountdown = true)

            if (decision.effectiveRole == DeviceRole.PARENT_REMOTE) {
                resetCountdownAnchor()
                activeParentMessage = ""
                parentMessageExpiresAtElapsedMs = 0L
                if (sessionTracker.activeSessionId > 0L) {
                    sessionTracker.closeActive("PHONE_REMOTE", nowMillis)
                }
                sanitizePhonePreferences()
                TvPowerController.removeDeviceAdmin(context)
                GuardWatchdogScheduler.cancelAll(context)
                BreakUnlockAlarmScheduler.cancel(context)
                KidShieldVpnService.stopBlock(context)
                _guardState.value = state
                return@withLock
            }

            if (decision.shouldRepairTrustedClock) {
                prefs.lastTrustedClockMillis = nowMillis
            }
            if (decision.shouldResetParentUnlocked) {
                isParentUnlockedInApp = false
            }

            // Persist countdown changes & session ticks
            if (decision.consumedDeltaSeconds > 0) {
                cachedKidsRemainingSeconds = decision.remainingSeconds
                ticksSinceLastRemainingFlush += decision.consumedDeltaSeconds
                if (ticksSinceLastRemainingFlush >= 5 || decision.remainingSeconds <= 0) {
                    prefs.kidsRemainingSeconds = decision.remainingSeconds
                    ticksSinceLastRemainingFlush = 0
                }
                sessionTracker.ensureAndIncrement(WatchMode.KIDS, nowMillis, decision.consumedDeltaSeconds)
            } else if (decision.effectiveMode == WatchMode.FAMILY) {
                resetCountdownAnchor()
                sessionTracker.ensureAndIncrement(WatchMode.FAMILY, nowMillis, 1)
            }

            // Apply anchor updates strictly from LockPolicyEngine
            if (decision.effectiveMode == WatchMode.KIDS &&
                !decision.isKidsLockedOut &&
                !decision.isTimerPaused &&
                !decision.isTvStandbyBlackout &&
                !decision.isCurfewActive &&
                isDisplayInteractive()
            ) {
                lastCountdownAnchorMs = decision.nextCountdownAnchorMs
                countdownRemainderMs = decision.nextCountdownRemainderMs
            } else {
                resetCountdownAnchor()
                if (decision.isTimerPaused && ticksSinceLastRemainingFlush > 0) {
                    prefs.kidsRemainingSeconds = decision.remainingSeconds
                    ticksSinceLastRemainingFlush = 0
                }
                if (decision.isTimerPaused) {
                    sessionTracker.closeActive("PAUSED", nowMillis)
                }
            }

            persistDecisionFields(decision)
            if (decision.transitionEffect == PolicyTransitionEffect.BREAK_COOLDOWN_EXPIRED) {
                cachedKidsRemainingSeconds = decision.remainingSeconds
                ticksSinceLastRemainingFlush = 0
            }

            handleTransitionEffects(decision, nowMillis)
            _guardState.value = state.copy(isParentUnlockedInApp = isParentUnlockedInApp)

            if (!decision.shouldBlockNetwork &&
                (KidShieldVpnService.isBlockingActive ||
                    KidShieldVpnService.hasOpenTunnel() ||
                    KidShieldVpnService.hasActiveSystemVpn(context))
            ) {
                KidShieldVpnService.stopBlock(context)
            }
        }
    }

    suspend fun onBootCompleted(applyCurfewGrace: Boolean = true) {
        mutex.withLock {
            bootCurfewGraceUntilElapsedMs = if (applyCurfewGrace) {
                elapsedRealtimeProvider() + LockPolicyEngine.BOOT_CURFEW_GRACE_MS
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
            // TIME_SET clears cold-boot 60s grace immediately
            bootCurfewGraceUntilElapsedMs = 0L
            val nowMillis = wallClockProvider()
            val buildTime = buildTimeProvider()
            if (LockPolicyEngine.isYearInTrustedRange(nowMillis) &&
                (buildTime <= 0L || nowMillis >= buildTime)
            ) {
                prefs.lastTrustedClockMillis = nowMillis
            }
        }
        onTick()
    }

    suspend fun onTvWakeFromStandby() {
        mutex.withLock {
            resetCountdownAnchor()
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
        hasInitialized = true
        val nowMillis = wallClockProvider()
        syncSecurityVaultLocked()
        cachedKidsRemainingSeconds = prefs.kidsRemainingSeconds
        ticksSinceLastRemainingFlush = 0
        resetCountdownAnchor()
        sessionTracker.closeStaleOnRestore(if (isBoot) "BOOT_LOCKED" else "PAUSED", nowMillis)

        if (prefs.deviceRole == DeviceRole.PARENT_REMOTE) {
            sanitizePhonePreferences()
            TvPowerController.removeDeviceAdmin(context)
            GuardWatchdogScheduler.cancelAll(context)
            BreakUnlockAlarmScheduler.cancel(context)
            KidShieldVpnService.stopBlock(context)
            _guardState.value = evaluateAndBuildState(consumeCountdown = false).first
            return
        }

        if (isBoot) {
            if (prefs.isTvStandbyBlackout) {
                prefs.activeMode = WatchMode.KIDS
                prefs.isTimerPaused = true
                isParentUnlockedInApp = false
            } else {
                if (prefs.isTimerPaused) prefs.isTimerPaused = false
                if (prefs.lockToKidsOnBoot) {
                    prefs.activeMode = WatchMode.KIDS
                    isParentUnlockedInApp = false
                }
            }
        }

        val (state, decision) = evaluateAndBuildState(consumeCountdown = false)
        if (decision.shouldRepairTrustedClock) {
            prefs.lastTrustedClockMillis = nowMillis
        }
        if (decision.shouldResetParentUnlocked) {
            isParentUnlockedInApp = false
        }
        persistDecisionFields(decision)
        if (decision.transitionEffect == PolicyTransitionEffect.BREAK_COOLDOWN_EXPIRED) {
            cachedKidsRemainingSeconds = decision.remainingSeconds
        }
        when (decision.transitionEffect) {
            PolicyTransitionEffect.CLEARED_UNSYNCED_CURFEW -> KidShieldVpnService.stopBlock(context)
            PolicyTransitionEffect.ENTERED_CURFEW -> BreakUnlockAlarmScheduler.scheduleBreakEnd(
                context, LockPolicyEngine.computeNextCurfewEndMillis(nowMillis)
            )
            PolicyTransitionEffect.ENTERED_ONE_HOUR_LIMIT,
            PolicyTransitionEffect.EXITED_CURFEW_TO_ACTIVE_BREAK -> BreakUnlockAlarmScheduler.scheduleBreakEnd(
                context, decision.breakUnlockAtMillis
            )
            PolicyTransitionEffect.BREAK_COOLDOWN_EXPIRED -> if (!decision.isTvStandbyBlackout) {
                TvPowerController.restoreAudioAfterLockout(context, prefs)
                BreakUnlockAlarmScheduler.cancel(context)
            }
            PolicyTransitionEffect.EXITED_CURFEW_TO_UNLOCKED -> {
                TvPowerController.restoreAudioAfterLockout(context, prefs)
                BreakUnlockAlarmScheduler.cancel(context)
            }
            PolicyTransitionEffect.NONE -> if (decision.effectiveMode == WatchMode.FAMILY) {
                TvPowerController.restoreAudioAfterLockout(context, prefs)
                BreakUnlockAlarmScheduler.cancel(context)
            }
        }
        _guardState.value = state.copy(isParentUnlockedInApp = isParentUnlockedInApp)
    }

    private suspend fun handleTransitionEffects(decision: LockPolicyDecision, nowMillis: Long) {
        when (decision.transitionEffect) {
            PolicyTransitionEffect.CLEARED_UNSYNCED_CURFEW,
            PolicyTransitionEffect.EXITED_CURFEW_TO_UNLOCKED -> onExitedLockoutEffectsLocked()
            PolicyTransitionEffect.EXITED_CURFEW_TO_ACTIVE_BREAK -> {
                BreakUnlockAlarmScheduler.scheduleBreakEnd(context, decision.breakUnlockAtMillis)
            }
            PolicyTransitionEffect.ENTERED_CURFEW -> {
                sessionTracker.closeActive("CURFEW_21H", nowMillis)
                onEnteredLockoutEffectsLocked(LockPolicyEngine.computeNextCurfewEndMillis(nowMillis))
            }
            PolicyTransitionEffect.ENTERED_ONE_HOUR_LIMIT -> {
                sessionTracker.closeActive("LIMIT_1H", nowMillis)
                onEnteredLockoutEffectsLocked(decision.breakUnlockAtMillis)
            }
            PolicyTransitionEffect.BREAK_COOLDOWN_EXPIRED -> if (!decision.isTvStandbyBlackout) {
                onExitedLockoutEffectsLocked()
            }
            PolicyTransitionEffect.NONE -> Unit
        }
    }

    private fun onEnteredLockoutEffectsLocked(alarmUnlockAtMillis: Long = 0L) {
        if (!prefs.isTvDevice || prefs.deviceRole != DeviceRole.TV_GUARD) return
        isParentUnlockedInApp = false
        TvPowerController.muteForLockout(context, prefs)
        if (alarmUnlockAtMillis > wallClockProvider()) {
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
        prefs.savePinCredentialsAtomic(hash, salt, nextCount, wallClockProvider(), source)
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
        val now = wallClockProvider()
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
        sessionTracker.closeActive("ROLE_CHANGED", wallClockProvider())
        prefs.deviceRole = role
        if (prefs.deviceRole == DeviceRole.PARENT_REMOTE) {
            prefs.tvServerEnabled = false
            sanitizePhonePreferences()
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
        sessionTracker.closeActive("SWITCHED_MODE", wallClockProvider())
        resetCountdownAnchor()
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
        sessionTracker.closeActive("SWITCHED_MODE", wallClockProvider())
        resetCountdownAnchor()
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
        sessionTracker.closeActive("GRANTED_NEW_SESSION", wallClockProvider())
        resetCountdownAnchor()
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
        sessionTracker.closeActive("REMOTE_POWER_OFF", wallClockProvider())
        resetCountdownAnchor()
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
        resetCountdownAnchor()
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
        resetCountdownAnchor()
        val newPaused = !prefs.isTimerPaused
        prefs.isTimerPaused = newPaused
        if (newPaused) {
            sessionTracker.closeActive("PAUSED", wallClockProvider())
            TvPowerController.muteForLockout(context, prefs)
        } else {
            TvPowerController.restoreAudioAfterLockout(context, prefs)
        }
        refreshSnapshotLocked()
        syncTvEnforcementImmediatelyLocked()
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
            prefs.uninstallAuthorizedUntilMillis = wallClockProvider() + UNINSTALL_AUTH_WINDOW_MS
            TvPowerController.removeDeviceAdmin(context)
        } else {
            prefs.uninstallAuthorizedUntilMillis = 0L
        }
        persistSecurityVaultToRoomLocked()
        refreshSnapshotLocked()
    }

    suspend fun preparePinVerifiedUninstall() = mutex.withLock {
        prefs.uninstallAuthorizedUntilMillis = wallClockProvider() + UNINSTALL_AUTH_WINDOW_MS
        prefs.uninstallProtectionEnabled = false
        TvPowerController.removeDeviceAdmin(context)
        GuardWatchdogScheduler.cancelAll(context)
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
        val now = wallClockProvider()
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
        scope.launch { mutex.withLock { persistSecurityVaultToRoomLocked() } }
    }

    fun clearLastRemotePairToken() {
        prefs.lastRemotePairToken = ""
        _guardState.value = _guardState.value.copy(lastRemotePairToken = "")
        scope.launch { mutex.withLock { persistSecurityVaultToRoomLocked() } }
    }

    fun getPairingCode(): String = prefs.pairingCode
    fun getOrEnsurePairToken(): String = prefs.tvPairToken
    fun isValidPairToken(token: String?): Boolean = !token.isNullOrBlank() && token == prefs.tvPairToken

    suspend fun regeneratePairingCode() = mutex.withLock {
        prefs.regeneratePairingCode()
        persistSecurityVaultToRoomLocked()
        refreshSnapshotLocked()
    }

    suspend fun lockParentPanel() = mutex.withLock {
        isParentUnlockedInApp = false
        refreshSnapshotLocked()
    }

    private fun evaluateDecisionOnly(consumeCountdown: Boolean): LockPolicyDecision {
        val nowMillis = wallClockProvider()
        return LockPolicyEngine.evaluate(
            LockPolicyInput(
                isTvDevice = prefs.isTvDevice,
                deviceRole = prefs.deviceRole,
                activeMode = prefs.activeMode,
                kidsRemainingSeconds = cachedKidsRemainingSeconds,
                watchLimitSeconds = prefs.watchLimitSeconds,
                breakDurationSeconds = prefs.breakDurationSeconds,
                isKidsLockedOut = prefs.isKidsLockedOut,
                lockReason = prefs.lockReason,
                isTimerPaused = prefs.isTimerPaused,
                isTvStandbyBlackout = prefs.isTvStandbyBlackout,
                breakUnlockAtMillis = prefs.breakUnlockAtMillis,
                nowMillis = nowMillis,
                buildTimeMillis = buildTimeProvider(),
                lastTrustedClockMillis = prefs.lastTrustedClockMillis,
                nowElapsedMs = elapsedRealtimeProvider(),
                bootCurfewGraceUntilElapsedMs = bootCurfewGraceUntilElapsedMs,
                isUninstallAuthorized = prefs.isUninstallAuthorizedNow(nowMillis),
                isDisplayInteractive = isDisplayInteractive(),
                lastCountdownAnchorMs = lastCountdownAnchorMs,
                countdownRemainderMs = countdownRemainderMs,
                shouldConsumeCountdown = consumeCountdown
            )
        )
    }

    fun showParentMessage(
        rawMessage: String,
        durationMs: Long = DEFAULT_PARENT_MESSAGE_DURATION_MS
    ): Boolean {
        if (!prefs.isTvDevice || prefs.deviceRole != DeviceRole.TV_GUARD) return false
        val cleaned = sanitizeParentMessage(rawMessage)
        if (cleaned.isEmpty()) return false
        val expiresAt = elapsedRealtimeProvider() + durationMs.coerceAtLeast(1_000L)
        activeParentMessage = cleaned
        parentMessageExpiresAtElapsedMs = expiresAt
        _guardState.value = _guardState.value.copy(
            parentBannerMessage = cleaned,
            parentBannerExpiresAtElapsedMs = expiresAt
        )
        syncTvEnforcementImmediatelyLocked()
        return true
    }

    private fun evaluateAndBuildState(consumeCountdown: Boolean): Pair<GuardState, LockPolicyDecision> {
        val nowMillis = wallClockProvider()
        val nowElapsed = elapsedRealtimeProvider()
        val decision = evaluateDecisionOnly(consumeCountdown)
        val isTvGuard = decision.effectiveRole == DeviceRole.TV_GUARD
        val cooldownLeft = ((prefs.pinCooldownUntilMillis - nowMillis) / 1000L).toInt().coerceAtLeast(0)
        val currentMsg = activeParentMessage
        val currentExpires = parentMessageExpiresAtElapsedMs
        val liveParentMessage = if (isTvGuard && currentMsg.isNotEmpty() && nowElapsed < currentExpires) {
            currentMsg
        } else {
            if (currentMsg.isNotEmpty()) {
                activeParentMessage = ""
                parentMessageExpiresAtElapsedMs = 0L
            }
            ""
        }
        val liveParentExpires = if (liveParentMessage.isNotEmpty()) currentExpires else 0L
        val state = GuardState(
            deviceRole = decision.effectiveRole,
            activeMode = decision.effectiveMode,
            isPinConfigured = prefs.isPinConfigured,
            kidsRemainingSeconds = decision.remainingSeconds,
            sessionLimitSeconds = prefs.watchLimitSeconds,
            watchLimitMinutes = prefs.watchLimitMinutes,
            breakDurationMinutes = prefs.breakDurationMinutes,
            breakRemainingSeconds = decision.breakRemainingSeconds,
            isKidsLockedOut = decision.isKidsLockedOut,
            lockReason = decision.lockReason,
            isTimerPaused = decision.isTimerPaused,
            isNetworkBlocked = decision.shouldBlockNetwork,
            isVpnPermissionGranted = VpnService.prepare(context) == null,
            isOverlayPermissionGranted = TvLockOverlayController.canDrawOverlays(context),
            autoSleepOnLockout = prefs.autoSleepOnLockout,
            requirePinForPairedPhone = prefs.requirePinForPairedPhone,
            curfewStartHour = LockPolicyEngine.CURFEW_START_HOUR,
            curfewEndHour = LockPolicyEngine.CURFEW_END_HOUR,
            shuffledKeypadEnabled = prefs.shuffledKeypadEnabled,
            lockToKidsOnBoot = prefs.lockToKidsOnBoot,
            currentHour24 = decision.currentHour24,
            currentClockFormatted = WeeklyReportBuilder.formatClock(nowMillis),
            secondsUntilCurfew = decision.secondsUntilCurfew,
            effectiveRemainingSeconds = decision.effectiveRemainingSeconds,
            activeSessionDurationSeconds = sessionTracker.activeSessionDurationSeconds,
            isParentUnlockedInApp = isParentUnlockedInApp,
            pinCooldownRemainingSeconds = cooldownLeft,
            isTvDevice = prefs.isTvDevice,
            tvServerEnabled = isTvGuard && prefs.tvServerEnabled,
            tvLocalIp = LanNetworkResolver.getLocalIpv4Address(),
            tvServerPort = activeServerPort,
            pairingCode = prefs.pairingCode,
            isDeviceAdminActive = TvPowerController.isDeviceAdminActive(context),
            isTvStandbyBlackout = decision.isTvStandbyBlackout,
            lastRemoteTvHost = prefs.lastRemoteTvHost,
            lastRemoteTvPort = prefs.lastRemoteTvPort,
            lastRemotePairToken = prefs.lastRemotePairToken,
            pinChangeCount = prefs.pinChangeCount,
            lastPinChangedAtMillis = prefs.lastPinChangedAtMillis,
            lastPinChangedSource = prefs.lastPinChangedSource,
            parentOwnerName = prefs.parentOwnerName,
            uninstallProtectionEnabled = isTvGuard && prefs.uninstallProtectionEnabled,
            lastUnauthorizedDisableAttemptMillis = if (isTvGuard) prefs.lastUnauthorizedDisableAttemptMillis else 0L,
            isIgnoringBatteryOptimizations = checkIgnoringBatteryOptimizations(),
            showOneMinuteWarning = decision.shouldShowOneMinuteWarning,
            parentBannerMessage = liveParentMessage,
            parentBannerExpiresAtElapsedMs = liveParentExpires
        )
        return state to decision
    }

    private fun persistDecisionFields(decision: LockPolicyDecision) {
        if (prefs.isKidsLockedOut != decision.isKidsLockedOut) prefs.isKidsLockedOut = decision.isKidsLockedOut
        if (prefs.lockReason != decision.lockReason) prefs.lockReason = decision.lockReason
        if (prefs.isTimerPaused != decision.isTimerPaused) prefs.isTimerPaused = decision.isTimerPaused
        if (prefs.breakUnlockAtMillis != decision.breakUnlockAtMillis) prefs.breakUnlockAtMillis = decision.breakUnlockAtMillis
        if (decision.transitionEffect == PolicyTransitionEffect.BREAK_COOLDOWN_EXPIRED ||
            decision.transitionEffect == PolicyTransitionEffect.ENTERED_ONE_HOUR_LIMIT ||
            decision.transitionEffect == PolicyTransitionEffect.EXITED_CURFEW_TO_UNLOCKED
        ) {
            prefs.kidsRemainingSeconds = decision.remainingSeconds
        }
    }

    private fun sanitizePhonePreferences() {
        prefs.isKidsLockedOut = false
        prefs.lockReason = LockReason.NONE
        prefs.breakUnlockAtMillis = 0L
        prefs.isTimerPaused = false
        prefs.isTvStandbyBlackout = false
        prefs.isAudioMutedByLockout = false
        if (prefs.uninstallProtectionEnabled) prefs.uninstallProtectionEnabled = false
    }

    private fun refreshSnapshotLocked() {
        _guardState.value = evaluateAndBuildState(consumeCountdown = false).first
    }

    private fun resetCountdownAnchor() {
        lastCountdownAnchorMs = 0L
        countdownRemainderMs = 0L
    }

    private fun syncTvEnforcementImmediatelyLocked() {
        if (prefs.isTvDevice && prefs.deviceRole == DeviceRole.TV_GUARD) {
            WatchGuardForegroundService.syncOverlayImmediately(context)
        } else {
            KidShieldVpnService.stopBlock(context)
        }
    }

    private fun isDisplayInteractive(): Boolean {
        displayInteractiveProvider?.let { return it() }
        val pm = context.getSystemService(Context.POWER_SERVICE) as? PowerManager ?: return true
        return runCatching { pm.isInteractive }.getOrDefault(true)
    }

    private fun checkIgnoringBatteryOptimizations(): Boolean {
        val pm = context.getSystemService(Context.POWER_SERVICE) as? PowerManager ?: return false
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            runCatching { pm.isIgnoringBatteryOptimizations(context.packageName) }.getOrDefault(false)
        } else {
            true
        }
    }

    private suspend fun syncSecurityVaultLocked() {
        if (!prefs.isUserUnlocked) return
        val dao = securityVaultDao ?: return
        val vault = runCatching { dao.getVault() }.getOrNull()
        if (vault != null) {
            if (!prefs.isPinConfigured && !vault.pinHashBase64.isNullOrBlank() && !vault.pinSaltBase64.isNullOrBlank()) {
                prefs.savePinCredentialsAtomic(
                    vault.pinHashBase64, vault.pinSaltBase64,
                    vault.pinChangeCount, vault.lastPinChangedAtMillis, vault.lastPinChangedSource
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
                if (vault.pairingCode.length == 6) prefs.pairingCode = vault.pairingCode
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
                    updatedAtMillis = wallClockProvider()
                )
            )
        }
    }

    companion object {
        private const val MAX_FAILED_ATTEMPTS = 5
        private const val COOLDOWN_MILLIS = 30_000L
        private const val UNINSTALL_AUTH_WINDOW_MS = 120_000L
        const val MAX_PARENT_MESSAGE_LENGTH = 140
        const val DEFAULT_PARENT_MESSAGE_DURATION_MS = 20_000L

        fun sanitizeParentMessage(raw: String): String {
            return raw.replace(Regex("[\\r\\n\\t]+"), " ")
                .replace(Regex("\\s+"), " ")
                .trim()
                .take(MAX_PARENT_MESSAGE_LENGTH)
        }
    }
}
