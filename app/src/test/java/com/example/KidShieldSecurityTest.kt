package com.example

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.example.data.local.GuardPreferences
import com.example.data.local.WatchDao
import com.example.data.local.WatchSessionEntity
import com.example.data.model.DeviceRole
import com.example.data.model.GuardState
import com.example.data.model.LockReason
import com.example.data.model.PinVerifyResult
import com.example.data.model.WatchMode
import com.example.data.repository.WatchGuardRepository
import com.example.data.security.PinCryptoHelper
import com.example.domain.LockPolicyEngine
import com.example.ui.PinAction
import com.example.ui.PinModalState
import com.example.ui.shouldAutoDismissPinModal
import java.util.Calendar
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class KidShieldSecurityTest {

    private class FakeWatchDao : WatchDao {
        private val sessions = mutableListOf<WatchSessionEntity>()
        private val flow = MutableStateFlow<List<WatchSessionEntity>>(emptyList())
        private var nextId = 1L

        override fun observeSessionsSince(sinceMillis: Long): Flow<List<WatchSessionEntity>> = flow
        override suspend fun getSessionById(id: Long): WatchSessionEntity? = sessions.firstOrNull { it.id == id }
        override suspend fun insertSession(session: WatchSessionEntity): Long {
            val id = nextId++
            sessions.add(0, session.copy(id = id))
            flow.value = sessions.toList()
            return id
        }
        override suspend fun updateSession(session: WatchSessionEntity) {
            val idx = sessions.indexOfFirst { it.id == session.id }
            if (idx >= 0) {
                sessions[idx] = session
                flow.value = sessions.toList()
            }
        }
        override suspend fun closeStaleActiveSessions(reason: String, endedAt: Long, excludeId: Long) {
            for (i in sessions.indices) {
                val s = sessions[i]
                if (s.endReason == "ACTIVE" && s.id != excludeId) {
                    sessions[i] = s.copy(endReason = reason, endedAtMillis = endedAt)
                }
            }
            flow.value = sessions.toList()
        }
        override suspend fun deleteAll() {
            sessions.clear()
            flow.value = emptyList()
        }
    }

    private fun timeOf(year: Int, month: Int, day: Int, hour: Int, minute: Int = 0): Long {
        return Calendar.getInstance().apply {
            set(year, month - 1, day, hour, minute, 0)
            set(Calendar.MILLISECOND, 0)
        }.timeInMillis
    }

    private val daytimeMillis: Long = timeOf(2026, 6, 15, 14, 0)
    private val buildMillis: Long = timeOf(2025, 1, 1, 0, 0)

    private fun makeTvRepo(
        context: Context,
        prefs: GuardPreferences,
        wallClock: () -> Long = { daytimeMillis },
        elapsedClock: () -> Long = { 100_000L },
        displayInteractive: () -> Boolean = { true }
    ): WatchGuardRepository {
        return WatchGuardRepository(
            context = context,
            prefs = prefs,
            watchDao = FakeWatchDao(),
            wallClockProvider = wallClock,
            elapsedRealtimeProvider = elapsedClock,
            buildTimeProvider = { buildMillis },
            displayInteractiveProvider = displayInteractive
        )
    }

    @Test
    fun `pin hashing and verification requires exact 8-digit match`() {
        val pin = "48291057"
        val (hash, salt) = PinCryptoHelper.hashPin(pin)
        assertTrue(PinCryptoHelper.verifyPin(pin, hash, salt))
        assertFalse(PinCryptoHelper.verifyPin("48291058", hash, salt))
        assertFalse(PinCryptoHelper.verifyPin("4829105", hash, salt))
    }

    @Test
    fun `masked visual digest never exposes plaintext digits and changes with nonce`() {
        val nonceA = PinCryptoHelper.generateSessionNonce()
        val nonceB = PinCryptoHelper.generateSessionNonce()
        val digestA = PinCryptoHelper.computeMaskedVisualDigest("1234", nonceA)
        val digestB = PinCryptoHelper.computeMaskedVisualDigest("1234", nonceB)
        assertFalse(digestA.contains("1234"))
        assertNotEquals(digestA, digestB)
        assertEquals((0..9).toSet(), PinCryptoHelper.generateShuffledDigits().toSet())
    }

    @Test
    fun `default mode is kids and lockout persists across preference re-instantiation`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val prefs1 = GuardPreferences(context)
        assertEquals(WatchMode.KIDS, prefs1.activeMode)
        assertEquals(3600, prefs1.kidsRemainingSeconds)

        prefs1.kidsRemainingSeconds = 0
        prefs1.isKidsLockedOut = true
        prefs1.lockReason = LockReason.ONE_HOUR_LIMIT

        val prefs2 = GuardPreferences(context)
        assertEquals(WatchMode.KIDS, prefs2.activeMode)
        assertEquals(0, prefs2.kidsRemainingSeconds)
        assertTrue(prefs2.isKidsLockedOut)
        assertEquals(LockReason.ONE_HOUR_LIMIT, prefs2.lockReason)
    }

    @Test
    fun `phone defaults to parent remote role and never blocks network`() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val prefs = GuardPreferences(context)
        assertFalse(prefs.isTvDevice)
        assertEquals(DeviceRole.PARENT_REMOTE, prefs.deviceRole)

        prefs.deviceRole = DeviceRole.TV_GUARD
        prefs.isKidsLockedOut = true
        prefs.activeMode = WatchMode.KIDS
        val repo = WatchGuardRepository(context, prefs, FakeWatchDao())
        repo.setDeviceRole(DeviceRole.TV_GUARD)
        repo.onTick()

        val state = repo.guardState.value
        assertEquals(DeviceRole.PARENT_REMOTE, state.deviceRole)
        assertFalse(state.isNetworkBlocked)
        assertFalse(state.isKidsLockedOut)
        assertFalse(state.tvServerEnabled)
    }

    @Test
    fun `tv guard auto unlocks and restores network after break cooldown expires`() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        var elapsed = 10_000L
        val prefs = GuardPreferences(context, forceTvDeviceForTest = true).apply {
            activeMode = WatchMode.KIDS
            watchLimitMinutes = 60
            breakDurationMinutes = 60
            kidsRemainingSeconds = 0
            isKidsLockedOut = true
            lockReason = LockReason.ONE_HOUR_LIMIT
            breakUnlockAtMillis = daytimeMillis - 1000L
        }
        val repo = makeTvRepo(context, prefs, elapsedClock = { elapsed })
        repo.onTick()

        val state = repo.guardState.value
        assertEquals(WatchMode.KIDS, state.activeMode)
        assertFalse(state.isKidsLockedOut)
        assertFalse(state.isNetworkBlocked)
        assertEquals(LockReason.NONE, state.lockReason)
        assertEquals(3600, state.kidsRemainingSeconds)

        // Advance real elapsed time by 2s (anchor was set on unlock tick at 10_000ms) -> 3598
        elapsed += 2_000L
        repo.onTick()
        assertEquals(3598, repo.guardState.value.kidsRemainingSeconds)
        elapsed += 1_000L
        repo.onTick()
        assertEquals(3597, repo.guardState.value.kidsRemainingSeconds)
    }

    @Test
    fun `switching tv back to kids mode resets expired session and rotates token on code regen`() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val prefs = GuardPreferences(context, forceTvDeviceForTest = true).apply {
            activeMode = WatchMode.FAMILY
            kidsRemainingSeconds = 0
            isKidsLockedOut = true
            lockReason = LockReason.ONE_HOUR_LIMIT
        }
        val repo = makeTvRepo(context, prefs)
        val initialToken = repo.getOrEnsurePairToken()
        assertTrue(repo.isValidPairToken(initialToken))

        repo.regeneratePairingCode()
        val rotatedToken = repo.getOrEnsurePairToken()
        assertNotEquals(initialToken, rotatedToken)
        assertFalse(repo.isValidPairToken(initialToken))
        assertTrue(repo.isValidPairToken(rotatedToken))

        repo.switchToKidsMode(resetIfLocked = true)
        val state = repo.guardState.value
        assertEquals(WatchMode.KIDS, state.activeMode)
        assertFalse(state.isKidsLockedOut)
        assertFalse(state.isNetworkBlocked)
        assertEquals(prefs.watchLimitSeconds, state.kidsRemainingSeconds)
    }

    @Test
    fun `tv child role toggles network off when 1h limit expires using real elapsed time`() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        var elapsed = 50_000L
        val prefs = GuardPreferences(context, forceTvDeviceForTest = true).apply {
            activeMode = WatchMode.KIDS
            watchLimitMinutes = 60
            breakDurationMinutes = 60
            kidsRemainingSeconds = 2
            isKidsLockedOut = false
            lockReason = LockReason.NONE
            breakUnlockAtMillis = 0L
        }
        val repo = makeTvRepo(context, prefs, elapsedClock = { elapsed })
        repo.setupPin("12345678", source = "test")
        assertTrue(repo.guardState.value.isParentUnlockedInApp)

        // First tick anchors at 50_000ms (0s subtracted)
        repo.onTick()
        assertEquals(2, repo.guardState.value.kidsRemainingSeconds)
        assertFalse(repo.guardState.value.isNetworkBlocked)

        // Advance 1s -> 1s left
        elapsed += 1_000L
        repo.onTick()
        assertEquals(1, repo.guardState.value.kidsRemainingSeconds)
        assertFalse(repo.guardState.value.isKidsLockedOut)

        // Advance 1s -> 0s left -> locked out & parent unlocked flag reset!
        elapsed += 1_000L
        repo.onTick()
        assertTrue(repo.guardState.value.isKidsLockedOut)
        assertTrue(repo.guardState.value.isNetworkBlocked)
        assertEquals(LockReason.ONE_HOUR_LIMIT, repo.guardState.value.lockReason)
        assertTrue(repo.guardState.value.breakRemainingSeconds > 0)
        assertFalse(repo.guardState.value.isParentUnlockedInApp)

        // Switching to Family immediately restores network
        repo.switchToFamilyMode()
        assertEquals(WatchMode.FAMILY, repo.guardState.value.activeMode)
        assertFalse(repo.guardState.value.isNetworkBlocked)
        assertFalse(repo.guardState.value.isKidsLockedOut)
    }

    @Test
    fun `entering 21_00 curfew resets parent unlocked flag so overlay and mute always fire`() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        var wall = timeOf(2026, 6, 15, 20, 59)
        val prefs = GuardPreferences(context, forceTvDeviceForTest = true).apply {
            activeMode = WatchMode.KIDS
            watchLimitMinutes = 60
            kidsRemainingSeconds = 1800
            isKidsLockedOut = false
            lockReason = LockReason.NONE
        }
        val repo = makeTvRepo(context, prefs, wallClock = { wall })
        repo.setupPin("12345678", source = "test")
        assertTrue(repo.guardState.value.isParentUnlockedInApp)

        // Cross into 21:00 curfew
        wall = timeOf(2026, 6, 15, 21, 0)
        repo.onTick()

        assertTrue(repo.guardState.value.isKidsLockedOut)
        assertEquals(LockReason.BEDTIME_CURFEW, repo.guardState.value.lockReason)
        assertTrue(repo.guardState.value.isNetworkBlocked)
        assertFalse(repo.guardState.value.isParentUnlockedInApp)
    }

    @Test
    fun `cold boot applies 60s curfew grace while package replace does not and TIME_SET clears grace`() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val night = timeOf(2026, 6, 15, 22, 0)
        var elapsed = 10_000L
        val prefs = GuardPreferences(context, forceTvDeviceForTest = true).apply {
            activeMode = WatchMode.KIDS
            watchLimitMinutes = 60
            kidsRemainingSeconds = 1800
            isKidsLockedOut = false
            lockReason = LockReason.NONE
            lastTrustedClockMillis = 0L
        }
        val repo = makeTvRepo(context, prefs, wallClock = { night }, elapsedClock = { elapsed })

        // Cold boot -> 60s grace applied -> no curfew lock yet
        repo.onBootCompleted(applyCurfewGrace = true)
        assertEquals(elapsed + LockPolicyEngine.BOOT_CURFEW_GRACE_MS, repo.bootCurfewGraceUntilElapsedMs)
        assertFalse(repo.guardState.value.isKidsLockedOut)

        // TIME_SET clears grace immediately -> curfew engages on tick
        repo.onSystemTimeChanged()
        assertEquals(0L, repo.bootCurfewGraceUntilElapsedMs)
        assertTrue(repo.guardState.value.isKidsLockedOut)
        assertEquals(LockReason.BEDTIME_CURFEW, repo.guardState.value.lockReason)

        // Reset and simulate MY_PACKAGE_REPLACED -> NO 60s grace wait
        prefs.isKidsLockedOut = false
        prefs.lockReason = LockReason.NONE
        repo.onBootCompleted(applyCurfewGrace = false)
        assertEquals(0L, repo.bootCurfewGraceUntilElapsedMs)
        assertTrue(repo.guardState.value.isKidsLockedOut)
    }

    @Test
    fun `pin change counter increments on subsequent changes and updates verification`() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val prefs = GuardPreferences(context, forceTvDeviceForTest = true).apply {
            pinHashBase64 = null
            pinSaltBase64 = null
            pinChangeCount = 0
            lastPinChangedAtMillis = 0L
            lastPinChangedSource = ""
        }
        val repo = makeTvRepo(context, prefs)
        assertTrue(repo.setupPin("11223344", source = "Thiết lập lần đầu trên TV"))
        assertEquals(0, repo.guardState.value.pinChangeCount)
        assertEquals(PinVerifyResult.Success, repo.verifyPin("11223344"))

        assertTrue(repo.setupPin("55667788", source = "Đổi PIN trên TV"))
        assertEquals(1, repo.guardState.value.pinChangeCount)
        assertTrue(repo.verifyPin("11223344") is PinVerifyResult.WrongPin)
        assertEquals(PinVerifyResult.Success, repo.verifyPin("55667788"))

        assertTrue(repo.setupPin("87654321", source = "Đặt lại từ Điện thoại"))
        assertEquals(2, repo.guardState.value.pinChangeCount)
        assertEquals(PinVerifyResult.Success, repo.verifyPin("87654321"))
    }

    @Test
    fun `pin credentials scrub legacy runtime prefs and survive security pref wipe via atomic backup`() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val storageContext = context.createDeviceProtectedStorageContext()
        val runtimePrefs = storageContext.getSharedPreferences("kidshield_guard_prefs", Context.MODE_PRIVATE)
        runtimePrefs.edit()
            .putString("pin_hash", "stale_legacy_hash")
            .putString("pin_salt", "stale_legacy_salt")
            .commit()

        val prefs = GuardPreferences(context, forceTvDeviceForTest = true)
        val repo = makeTvRepo(context, prefs)
        assertTrue(repo.setupPin("24681357", source = "Thiết lập từ Điện thoại"))

        assertFalse(runtimePrefs.contains("pin_hash"))
        assertFalse(runtimePrefs.contains("pin_salt"))

        prefs.activeMode = WatchMode.FAMILY
        prefs.watchLimitMinutes = 45

        // Clear real GuardPreferences.SECURITY_PREFS_NAME to confirm atomic backup restores PIN
        storageContext.getSharedPreferences(GuardPreferences.SECURITY_PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .clear()
            .commit()

        val restoredPrefs = GuardPreferences(context, forceTvDeviceForTest = true)
        val restoredRepo = makeTvRepo(context, restoredPrefs)
        assertTrue(restoredPrefs.isPinConfigured)
        assertEquals(PinVerifyResult.Success, restoredRepo.verifyPin("24681357"))
        assertTrue(restoredRepo.verifyPin("11112222") is PinVerifyResult.WrongPin)
    }

    @Test
    fun `remote client parses qr payload and resolves subnet summary safely`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val client = com.example.remote.TvRemoteClient(context)
        val payload = client.parseQrPairingPayload("kidshield://pair?host=192.168.1.45&port=8745&code=539204")
        assertEquals("192.168.1.45", payload?.host)
        assertEquals(8745, payload?.port)
        assertEquals("539204", payload?.code)
        assertTrue(client.getScannedSubnetSummary().isNotBlank())
        assertTrue(client.getLocalSubnetPrefix().endsWith("."))
        val lanIps = com.example.remote.TvRemoteServer.getLanIpv4Addresses()
        assertFalse(lanIps.any { it.startsWith("10.88.") || it.startsWith("127.") })
    }

    @Test
    fun `uninstall protection persists across security prefs wipe and prepares pin verified uninstall`() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val storageContext = context.createDeviceProtectedStorageContext()
        val prefs = GuardPreferences(context, forceTvDeviceForTest = true).apply {
            activeMode = WatchMode.KIDS
            isKidsLockedOut = true
            lockReason = LockReason.ONE_HOUR_LIMIT
        }
        val repo = makeTvRepo(context, prefs)
        assertTrue(repo.setupPin("13572468", source = "Thiết lập PIN thử nghiệm"))
        repo.setUninstallProtectionEnabled(true)
        assertTrue(repo.guardState.value.uninstallProtectionEnabled)

        storageContext.getSharedPreferences(GuardPreferences.SECURITY_PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .clear()
            .commit()

        val restoredPrefs = GuardPreferences(context, forceTvDeviceForTest = true)
        assertTrue(restoredPrefs.uninstallProtectionEnabled)
        assertFalse(restoredPrefs.isUninstallAuthorizedNow())

        val restoredRepo = makeTvRepo(context, restoredPrefs)
        restoredRepo.preparePinVerifiedUninstall()

        assertFalse(restoredPrefs.uninstallProtectionEnabled)
        assertFalse(restoredRepo.guardState.value.uninstallProtectionEnabled)
        assertTrue(restoredPrefs.isUninstallAuthorizedNow(daytimeMillis))
        assertFalse(restoredRepo.guardState.value.isKidsLockedOut)
        assertFalse(restoredRepo.guardState.value.isNetworkBlocked)
    }

    @Test
    fun `device admin disable requested blocks on tv without pin verification and ignores phones`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val receiver = com.example.service.KidShieldDeviceAdminReceiver()

        val phonePrefs = GuardPreferences(context, forceTvDeviceForTest = false).apply {
            uninstallProtectionEnabled = false
            lastUnauthorizedDisableAttemptMillis = 0L
        }
        val phoneRepo = WatchGuardRepository(context, phonePrefs, FakeWatchDao())
        runBlocking { phoneRepo.setUninstallProtectionEnabled(true) }
        assertFalse(phoneRepo.guardState.value.uninstallProtectionEnabled)

        val phoneWarning = receiver.onDisableRequested(
            context,
            android.content.Intent(android.app.admin.DeviceAdminReceiver.ACTION_DEVICE_ADMIN_DISABLE_REQUESTED)
        )
        assertFalse(phoneWarning.toString().contains("PIN 8"))
        assertEquals(0L, phonePrefs.lastUnauthorizedDisableAttemptMillis)

        val tvPrefs = GuardPreferences(context, forceTvDeviceForTest = true).apply {
            uninstallProtectionEnabled = true
            uninstallAuthorizedUntilMillis = 0L
            lastUnauthorizedDisableAttemptMillis = 0L
        }
        val tvRepo = makeTvRepo(context, tvPrefs)
        tvRepo.recordUnauthorizedDisableAttempt()
        assertTrue(tvPrefs.lastUnauthorizedDisableAttemptMillis > 0L)
        assertTrue(tvRepo.guardState.value.lastUnauthorizedDisableAttemptMillis > 0L)
    }

    @Test
    fun `flushRemainingSecondsNow persists countdown and resets anchor on screen off`() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        var elapsed = 100_000L
        val prefs = GuardPreferences(context, forceTvDeviceForTest = true).apply {
            activeMode = WatchMode.KIDS
            watchLimitMinutes = 60
            kidsRemainingSeconds = 1200
            isKidsLockedOut = false
            lockReason = LockReason.NONE
            isTimerPaused = false
            isTvStandbyBlackout = false
        }
        val repo = makeTvRepo(context, prefs, elapsedClock = { elapsed })
        repo.onTick() // anchors at 100_000ms
        elapsed += 2_000L
        repo.onTick() // subtracts 2s -> 1198
        assertEquals(1198, repo.guardState.value.kidsRemainingSeconds)

        // Simulate SCREEN_OFF flush & reset anchor
        repo.flushRemainingSecondsNow(resetElapsedAnchor = true)
        assertEquals(1198, prefs.kidsRemainingSeconds)

        // 10 minutes pass while screen was off -> waking up MUST NOT subtract 600s!
        elapsed += 600_000L
        repo.onTick() // re-anchors cleanly with 0s subtracted
        assertEquals(1198, repo.guardState.value.kidsRemainingSeconds)

        // 1s of active watching after wake -> 1197
        elapsed += 1_000L
        repo.onTick()
        assertEquals(1197, repo.guardState.value.kidsRemainingSeconds)
    }

    @Test
    fun `watchdog scheduler arms heartbeat and job on tv and cancels on phone`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val jobScheduler = context.getSystemService(Context.JOB_SCHEDULER_SERVICE) as android.app.job.JobScheduler
        val alarmManager = context.getSystemService(Context.ALARM_SERVICE) as android.app.AlarmManager
        val shadowAlarmManager = org.robolectric.Shadows.shadowOf(alarmManager)

        val tvPrefs = GuardPreferences(context, forceTvDeviceForTest = true).apply {
            activeMode = WatchMode.KIDS
            uninstallAuthorizedUntilMillis = 0L
        }
        assertEquals(
            com.example.service.GuardWatchdogScheduler.KIDS_HEARTBEAT_INTERVAL_MS,
            com.example.service.GuardWatchdogScheduler.recommendedHeartbeatIntervalMs(tvPrefs)
        )
        tvPrefs.activeMode = WatchMode.FAMILY
        assertEquals(
            com.example.service.GuardWatchdogScheduler.FAMILY_HEARTBEAT_INTERVAL_MS,
            com.example.service.GuardWatchdogScheduler.recommendedHeartbeatIntervalMs(tvPrefs)
        )

        com.example.service.GuardWatchdogScheduler.ensureAllArmed(context)
        assertFalse(jobScheduler.allPendingJobs.any { it.id == com.example.service.GuardWatchdogScheduler.JOB_ID_WATCHDOG })
        assertEquals(0, shadowAlarmManager.scheduledAlarms.size)
    }

    @Test
    fun `tv initial mode-switching pin automatically enables shared uninstall protection while phone stays off`() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val storageContext = context.createDeviceProtectedStorageContext()
        storageContext.getSharedPreferences(GuardPreferences.SECURITY_PREFS_NAME, Context.MODE_PRIVATE)
            .edit().clear().commit()
        context.filesDir.resolve("kidshield_pin_vault.json").delete()
        storageContext.filesDir.resolve("kidshield_pin_vault.json").delete()

        val tvPrefs = GuardPreferences(context, forceTvDeviceForTest = true)
        assertTrue(tvPrefs.uninstallProtectionEnabled)
        val tvRepo = makeTvRepo(context, tvPrefs)
        assertTrue(tvRepo.setupPin("88776655", source = "Thiết lập lần đầu trên TV"))
        assertTrue(tvRepo.guardState.value.uninstallProtectionEnabled)
        assertEquals(PinVerifyResult.Success, tvRepo.verifyPin("88776655"))

        val phonePrefs = GuardPreferences(context, forceTvDeviceForTest = false)
        val phoneRepo = WatchGuardRepository(context, phonePrefs, FakeWatchDao())
        assertFalse(phoneRepo.guardState.value.uninstallProtectionEnabled)
    }

    @Test
    fun `tv reboot clears stale timer pause so tv keeps internet after power cycle`() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val prefs = GuardPreferences(context, forceTvDeviceForTest = true).apply {
            activeMode = WatchMode.KIDS
            watchLimitMinutes = 60
            kidsRemainingSeconds = 2400
            isKidsLockedOut = false
            lockReason = LockReason.NONE
            isTimerPaused = true
            isTvStandbyBlackout = false
        }
        val repo = makeTvRepo(context, prefs)
        repo.onBootCompleted()
        assertFalse(prefs.isTimerPaused)
        assertFalse(repo.guardState.value.isTimerPaused)
        assertFalse(repo.guardState.value.isNetworkBlocked)
    }

    @Test
    fun `tv wake from standby clears stale pause but keeps remote standby blackout locked`() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val prefs = GuardPreferences(context, forceTvDeviceForTest = true).apply {
            activeMode = WatchMode.KIDS
            watchLimitMinutes = 60
            kidsRemainingSeconds = 2400
            isKidsLockedOut = false
            lockReason = LockReason.NONE
            isTimerPaused = true
            isTvStandbyBlackout = false
        }
        val repo = makeTvRepo(context, prefs)
        repo.onTvWakeFromStandby()
        assertFalse(prefs.isTimerPaused)
        assertFalse(repo.guardState.value.isNetworkBlocked)

        prefs.isTvStandbyBlackout = true
        prefs.isTimerPaused = true
        repo.onTvWakeFromStandby()
        assertTrue(prefs.isTimerPaused)
        assertTrue(repo.guardState.value.isTvStandbyBlackout)
        assertTrue(repo.guardState.value.isNetworkBlocked)
    }

    @Test
    fun `clock rollback clears false bedtime curfew and far-future break timestamp is clamped`() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val rollbackPrefs = GuardPreferences(context, forceTvDeviceForTest = true).apply {
            activeMode = WatchMode.KIDS
            kidsRemainingSeconds = 3000
            isKidsLockedOut = true
            lockReason = LockReason.BEDTIME_CURFEW
            isTimerPaused = false
            isTvStandbyBlackout = false
            lastTrustedClockMillis = daytimeMillis + 365L * 24 * 60 * 60 * 1000L
        }
        val rollbackRepo = makeTvRepo(context, rollbackPrefs)
        rollbackRepo.onTick()
        assertFalse(rollbackPrefs.isKidsLockedOut)
        assertEquals(LockReason.NONE, rollbackRepo.guardState.value.lockReason)
        assertFalse(rollbackRepo.guardState.value.isNetworkBlocked)

        val clampPrefs = GuardPreferences(context, forceTvDeviceForTest = true).apply {
            activeMode = WatchMode.KIDS
            watchLimitMinutes = 60
            breakDurationMinutes = 60
            kidsRemainingSeconds = 0
            isKidsLockedOut = true
            lockReason = LockReason.ONE_HOUR_LIMIT
            breakUnlockAtMillis = daytimeMillis + 7L * 24 * 60 * 60 * 1000L
            lastTrustedClockMillis = 0L
        }
        val clampRepo = makeTvRepo(context, clampPrefs)
        clampRepo.onTick()
        val maxExpected = daytimeMillis + (clampPrefs.breakDurationSeconds + 120) * 1000L
        assertTrue(clampPrefs.breakUnlockAtMillis in 1..maxExpected)
    }

    @Test
    fun `pin modal opened while unlocked never auto dismisses on tv ticks`() {
        val unlockedTv = GuardState(
            deviceRole = DeviceRole.TV_GUARD,
            isTvDevice = true,
            isKidsLockedOut = false,
            isTvStandbyBlackout = false
        )
        val lockedTv = unlockedTv.copy(isKidsLockedOut = true)
        val openedWhileUnlocked = PinModalState(isVisible = true, action = PinAction.VERIFY_TO_FAMILY, openedWhileLockedOut = false)
        assertFalse(shouldAutoDismissPinModal(openedWhileUnlocked, unlockedTv))

        val openedWhileLocked = PinModalState(isVisible = true, action = PinAction.VERIFY_TO_FAMILY, openedWhileLockedOut = true)
        assertFalse(shouldAutoDismissPinModal(openedWhileLocked, lockedTv))
        assertTrue(shouldAutoDismissPinModal(openedWhileLocked, unlockedTv))

        assertTrue(shouldAutoDismissPinModal(openedWhileLocked.copy(action = PinAction.VERIFY_WAKE_LOCAL_TV), unlockedTv))
        assertFalse(shouldAutoDismissPinModal(openedWhileLocked.copy(isRemoteVerification = true), unlockedTv))
        assertFalse(shouldAutoDismissPinModal(openedWhileLocked, unlockedTv.copy(isTvDevice = false)))
    }

    @Test
    fun `corrupted far future trusted clock is ignored and repaired on tick`() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val farFuture = timeOf(2099, 1, 1, 12, 0)
        val prefs = GuardPreferences(context, forceTvDeviceForTest = true).apply {
            activeMode = WatchMode.KIDS
            watchLimitMinutes = 60
            kidsRemainingSeconds = 3600
            isKidsLockedOut = false
            lockReason = LockReason.NONE
            lastTrustedClockMillis = farFuture
        }
        val repo = makeTvRepo(context, prefs)
        repo.onTick()
        val savedYear = Calendar.getInstance().apply { timeInMillis = prefs.lastTrustedClockMillis }.get(Calendar.YEAR)
        assertTrue(savedYear in 2024..2035)
    }

    @Test
    fun `grantNewKidsOneHourSession resets parent unlocked flag so future lockout alerts fire`() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val prefs = GuardPreferences(context, forceTvDeviceForTest = true).apply {
            activeMode = WatchMode.KIDS
            watchLimitMinutes = 60
            kidsRemainingSeconds = 60
            isKidsLockedOut = false
            lockReason = LockReason.NONE
            lastTrustedClockMillis = 0L
        }
        val repo = makeTvRepo(context, prefs)
        repo.setupPin("12345678", source = "test")
        assertTrue(repo.guardState.value.isParentUnlockedInApp)
        repo.grantNewKidsOneHourSession()
        assertFalse(repo.guardState.value.isParentUnlockedInApp)
    }

    @Test
    fun `showParentMessage sanitizes truncates expires on tv guard and ignores phone role`() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        var elapsed = 10_000L

        val phonePrefs = GuardPreferences(context, forceTvDeviceForTest = false)
        val phoneRepo = WatchGuardRepository(context, phonePrefs, FakeWatchDao(), elapsedRealtimeProvider = { elapsed })
        assertFalse(phoneRepo.showParentMessage("Xin chào bé"))
        assertEquals("", phoneRepo.guardState.value.parentBannerMessage)

        val tvPrefs = GuardPreferences(context, forceTvDeviceForTest = true).apply {
            activeMode = WatchMode.KIDS
            watchLimitMinutes = 60
            kidsRemainingSeconds = 1200
            isKidsLockedOut = false
            lockReason = LockReason.NONE
        }
        val tvRepo = makeTvRepo(context, tvPrefs, elapsedClock = { elapsed })
        assertFalse(tvRepo.showParentMessage("   \n\t  "))

        val longRaw = "Con ơi   \n  đi ngủ thôi! " + "a".repeat(200)
        assertTrue(tvRepo.showParentMessage(longRaw, durationMs = 20_000L))
        val displayed = tvRepo.guardState.value.parentBannerMessage
        assertFalse(displayed.contains("\n"))
        assertTrue(displayed.startsWith("Con ơi đi ngủ thôi!"))
        assertEquals(WatchGuardRepository.MAX_PARENT_MESSAGE_LENGTH, displayed.length)

        // Still active at +19s
        elapsed += 19_000L
        tvRepo.onTick()
        assertEquals(displayed, tvRepo.guardState.value.parentBannerMessage)

        // Expires at +20s
        elapsed += 1_000L
        tvRepo.onTick()
        assertEquals("", tvRepo.guardState.value.parentBannerMessage)
    }

    @Test
    fun `buildTvBannerContent prioritizes parent message and distinguishes curfew warning`() {
        val base = GuardState(
            deviceRole = DeviceRole.TV_GUARD,
            isTvDevice = true,
            parentOwnerName = "Bố Hội",
            kidsRemainingSeconds = 1200,
            secondsUntilCurfew = 45,
            effectiveRemainingSeconds = 45,
            showOneMinuteWarning = true
        )
        val curfewBanner = com.example.ui.components.buildTvBannerContent(base)!!
        assertFalse(curfewBanner.isParentMessage)
        assertTrue(curfewBanner.message.contains("21:00"))
        assertEquals("Còn 00:45", curfewBanner.countdownBadge)

        val watchBanner = com.example.ui.components.buildTvBannerContent(
            base.copy(kidsRemainingSeconds = 30, secondsUntilCurfew = 3600, effectiveRemainingSeconds = 30)
        )!!
        assertFalse(watchBanner.isParentMessage)
        assertTrue(watchBanner.message.contains("hết giờ xem"))
        assertEquals("Còn 00:30", watchBanner.countdownBadge)

        val msgBanner = com.example.ui.components.buildTvBannerContent(
            base.copy(parentBannerMessage = "Ăn cơm thôi con ơi!")
        )!!
        assertTrue(msgBanner.isParentMessage)
        assertEquals("LỜI NHẮN TỪ BỐ HỘI", msgBanner.badgeLabel)
        assertEquals("Ăn cơm thôi con ơi!", msgBanner.message)
        assertEquals("Còn 00:45", msgBanner.countdownBadge)
    }
}
