package com.example

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.example.data.local.GuardPreferences
import com.example.data.local.WatchDao
import com.example.data.local.WatchSessionEntity
import com.example.data.model.DeviceRole
import com.example.data.model.LockReason
import com.example.data.model.WatchMode
import com.example.data.repository.WatchGuardRepository
import com.example.data.security.PinCryptoHelper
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

        override suspend fun getSessionById(id: Long): WatchSessionEntity? {
            return sessions.firstOrNull { it.id == id }
        }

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

        // Simulate 1-hour limit reached and device rebooting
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

        // Even if stale lockout flags or setDeviceRole(TV_GUARD) occurred on a phone, it remains PARENT_REMOTE and never blocks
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
        val hour = Calendar.getInstance().get(Calendar.HOUR_OF_DAY)
        val isCurfew = hour >= GuardPreferences.CURFEW_START_HOUR || hour < GuardPreferences.CURFEW_END_HOUR
        if (isCurfew) return@runBlocking

        val context = ApplicationProvider.getApplicationContext<Context>()
        val prefs = GuardPreferences(context, forceTvDeviceForTest = true).apply {
            activeMode = WatchMode.KIDS
            watchLimitMinutes = 60
            breakDurationMinutes = 60
            kidsRemainingSeconds = 0
            isKidsLockedOut = true
            lockReason = LockReason.ONE_HOUR_LIMIT
            breakUnlockAtMillis = System.currentTimeMillis() - 1000L
        }
        val repo = WatchGuardRepository(context, prefs, FakeWatchDao())
        repo.onTick()

        val state = repo.guardState.value
        assertEquals(WatchMode.KIDS, state.activeMode)
        assertFalse(state.isKidsLockedOut)
        assertFalse(state.isNetworkBlocked)
        assertEquals(LockReason.NONE, state.lockReason)
        assertEquals(3599, state.kidsRemainingSeconds)
    }

    @Test
    fun `switching tv back to kids mode resets expired session and rotates token on code regen`() = runBlocking {
        val hour = Calendar.getInstance().get(Calendar.HOUR_OF_DAY)
        val isCurfew = hour >= GuardPreferences.CURFEW_START_HOUR || hour < GuardPreferences.CURFEW_END_HOUR

        val context = ApplicationProvider.getApplicationContext<Context>()
        val prefs = GuardPreferences(context, forceTvDeviceForTest = true).apply {
            activeMode = WatchMode.FAMILY
            kidsRemainingSeconds = 0
            isKidsLockedOut = true
            lockReason = LockReason.ONE_HOUR_LIMIT
        }
        val repo = WatchGuardRepository(context, prefs, FakeWatchDao())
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
        if (!isCurfew) {
            assertFalse(state.isKidsLockedOut)
            assertFalse(state.isNetworkBlocked)
            assertEquals(prefs.watchLimitSeconds, state.kidsRemainingSeconds)
        }
    }

    @Test
    fun `tv child role toggles network off when 1h limit expires and restores on family or break end`() = runBlocking {
        val hour = Calendar.getInstance().get(Calendar.HOUR_OF_DAY)
        val isCurfew = hour >= GuardPreferences.CURFEW_START_HOUR || hour < GuardPreferences.CURFEW_END_HOUR
        if (isCurfew) return@runBlocking

        val context = ApplicationProvider.getApplicationContext<Context>()
        val prefs = GuardPreferences(context, forceTvDeviceForTest = true).apply {
            activeMode = WatchMode.KIDS
            watchLimitMinutes = 60
            breakDurationMinutes = 60
            kidsRemainingSeconds = 2
            isKidsLockedOut = false
            lockReason = LockReason.NONE
            breakUnlockAtMillis = 0L
        }
        val repo = WatchGuardRepository(context, prefs, FakeWatchDao())

        // Tick 1: 2 -> 1s remaining, network stays open
        repo.onTick()
        assertFalse(repo.guardState.value.isNetworkBlocked)
        assertFalse(repo.guardState.value.isKidsLockedOut)

        // Tick 2: 1 -> 0s remaining, 1-hour limit reached -> network blocked
        repo.onTick()
        assertTrue(repo.guardState.value.isKidsLockedOut)
        assertTrue(repo.guardState.value.isNetworkBlocked)
        assertEquals(LockReason.ONE_HOUR_LIMIT, repo.guardState.value.lockReason)
        assertTrue(repo.guardState.value.breakRemainingSeconds > 0)

        // Switching to Family immediately restores network
        repo.switchToFamilyMode()
        assertEquals(WatchMode.FAMILY, repo.guardState.value.activeMode)
        assertFalse(repo.guardState.value.isNetworkBlocked)
        assertFalse(repo.guardState.value.isKidsLockedOut)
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
        val repo = WatchGuardRepository(context, prefs, FakeWatchDao())

        assertTrue(repo.setupPin("11223344", source = "Thiết lập lần đầu trên TV"))
        assertEquals(0, repo.guardState.value.pinChangeCount)
        assertEquals("Thiết lập lần đầu trên TV", repo.guardState.value.lastPinChangedSource)
        assertEquals(com.example.data.model.PinVerifyResult.Success, repo.verifyPin("11223344"))

        assertTrue(repo.setupPin("55667788", source = "Đổi PIN trên TV"))
        assertEquals(1, repo.guardState.value.pinChangeCount)
        assertEquals("Đổi PIN trên TV", repo.guardState.value.lastPinChangedSource)
        assertTrue(repo.verifyPin("11223344") is com.example.data.model.PinVerifyResult.WrongPin)
        assertEquals(com.example.data.model.PinVerifyResult.Success, repo.verifyPin("55667788"))

        assertTrue(repo.setupPin("87654321", source = "Đặt lại từ Điện thoại"))
        assertEquals(2, repo.guardState.value.pinChangeCount)
        assertEquals("Đặt lại từ Điện thoại", repo.guardState.value.lastPinChangedSource)
        assertEquals(com.example.data.model.PinVerifyResult.Success, repo.verifyPin("87654321"))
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
        val repo = WatchGuardRepository(context, prefs, FakeWatchDao())
        assertTrue(repo.setupPin("24681357", source = "Thiết lập từ Điện thoại"))

        // Legacy runtime prefs must no longer retain old pin_hash/pin_salt
        assertFalse(runtimePrefs.contains("pin_hash"))
        assertFalse(runtimePrefs.contains("pin_salt"))

        // Subsequent non-PIN preference updates must not erase the backed-up PIN
        prefs.activeMode = WatchMode.FAMILY
        prefs.watchLimitMinutes = 45

        // Simulate security prefs cache loss and ensure atomic backup restores exact PIN
        storageContext.getSharedPreferences("kidshield_security_vault_prefs", Context.MODE_PRIVATE)
            .edit()
            .clear()
            .commit()

        val restoredPrefs = GuardPreferences(context, forceTvDeviceForTest = true)
        val restoredRepo = WatchGuardRepository(context, restoredPrefs, FakeWatchDao())
        assertTrue(restoredPrefs.isPinConfigured)
        assertEquals(com.example.data.model.PinVerifyResult.Success, restoredRepo.verifyPin("24681357"))
        assertTrue(restoredRepo.verifyPin("11112222") is com.example.data.model.PinVerifyResult.WrongPin)
    }
}
