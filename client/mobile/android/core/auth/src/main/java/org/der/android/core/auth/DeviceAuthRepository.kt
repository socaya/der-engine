package org.der.android.core.auth

import android.content.Context
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import javax.inject.Inject
import javax.inject.Singleton

private val Context.deviceAuthStore by preferencesDataStore(name = "der-device-auth")

/**
 * Device-level authentication factor storage + lockout bookkeeping.
 *
 * Replaces the opt-in `BiometricPreference` as the authority on
 * "has this device configured a lock yet?". The bootstrap gate
 * refuses to show the sign-in screen until this returns a
 * configured factor.
 *
 * Nothing in here crosses the network. The PIN hash + lockout state
 * are local to the handheld; a stolen phone cannot bypass the gate
 * by swapping DER servers.
 *
 * PIN lockout policy (user-selected): 5 wrong attempts triggers a
 * fixed-duration lockout. The user is informed how long they have
 * to wait. An operator admin tool (PR-D2) can reset the counter
 * remotely when the handheld is online.
 */
@Singleton
class DeviceAuthRepository @Inject constructor(
    @ApplicationContext private val context: Context,
) {

    enum class Factor { NONE, BIOMETRIC, PIN, BIOMETRIC_WITH_PIN_FALLBACK }

    data class Config(
        val factor: Factor,
        val pinConfigured: Boolean,
        val failedAttempts: Int,
        val lockedUntilEpochMs: Long,
    ) {
        /** True iff the device is currently inside a cooldown window. */
        fun isLocked(now: Long = System.currentTimeMillis()): Boolean =
            lockedUntilEpochMs > now

        /** Remaining cooldown in millis, or 0 if not locked. */
        fun lockoutRemainingMs(now: Long = System.currentTimeMillis()): Long =
            (lockedUntilEpochMs - now).coerceAtLeast(0)
    }

    val config: Flow<Config> = context.deviceAuthStore.data.map { prefs ->
        Config(
            factor = prefs[KEY_FACTOR]?.toFactorOrNull() ?: Factor.NONE,
            pinConfigured = prefs[KEY_PIN_HASH]?.isNotBlank() == true,
            failedAttempts = prefs[KEY_FAILED_ATTEMPTS] ?: 0,
            lockedUntilEpochMs = prefs[KEY_LOCKED_UNTIL] ?: 0L,
        )
    }

    suspend fun current(): Config = config.first()

    /** `true` once the operator has picked a factor. The bootstrap
     *  gate consults this to decide whether to render the setup
     *  screen or move on to sign-in. */
    suspend fun isConfigured(): Boolean = current().factor != Factor.NONE

    // ── setup ────────────────────────────────────────────────────────

    suspend fun enableBiometricOnly() {
        context.deviceAuthStore.edit { prefs ->
            prefs[KEY_FACTOR] = Factor.BIOMETRIC.name
            prefs.remove(KEY_PIN_HASH)
            prefs[KEY_FAILED_ATTEMPTS] = 0
            prefs[KEY_LOCKED_UNTIL] = 0L
        }
    }

    suspend fun enablePin(pin: String, fallbackForBiometric: Boolean = false) {
        require(pin.isNotEmpty()) { "PIN cannot be empty" }
        val hash = PinHasher.hash(pin)
        context.deviceAuthStore.edit { prefs ->
            prefs[KEY_FACTOR] =
                if (fallbackForBiometric) Factor.BIOMETRIC_WITH_PIN_FALLBACK.name
                else Factor.PIN.name
            prefs[KEY_PIN_HASH] = hash
            prefs[KEY_FAILED_ATTEMPTS] = 0
            prefs[KEY_LOCKED_UNTIL] = 0L
        }
    }

    /** Wipe stored factor + PIN hash. Called from the operator-
     *  initiated full wipe path (`LocalDataWiper`) and from
     *  `BootstrapStateProvider.rebindEnvironment`. */
    suspend fun wipe() {
        context.deviceAuthStore.edit { it.clear() }
    }

    // ── verify ───────────────────────────────────────────────────────

    /** Attempt result for a PIN entry. UI uses the sealed shape to
     *  decide whether to advance, show a "n attempts left" chip, or
     *  render the lockout countdown. */
    sealed interface AttemptResult {
        data object Success : AttemptResult
        data class Wrong(val attemptsRemaining: Int) : AttemptResult
        data class LockedOut(val remainingMs: Long) : AttemptResult
        data object NotConfigured : AttemptResult
    }

    suspend fun verifyPin(pin: String): AttemptResult {
        val now = System.currentTimeMillis()
        val prefs = context.deviceAuthStore.data.first()
        val hash = prefs[KEY_PIN_HASH]
            ?: return AttemptResult.NotConfigured
        val lockedUntil = prefs[KEY_LOCKED_UNTIL] ?: 0L
        if (lockedUntil > now) {
            return AttemptResult.LockedOut(lockedUntil - now)
        }
        if (PinHasher.verify(pin, hash)) {
            context.deviceAuthStore.edit {
                it[KEY_FAILED_ATTEMPTS] = 0
                it[KEY_LOCKED_UNTIL] = 0L
            }
            return AttemptResult.Success
        }
        // Wrong PIN: bump the counter + trip the cooldown at the
        // threshold.
        val newCount = (prefs[KEY_FAILED_ATTEMPTS] ?: 0) + 1
        return if (newCount >= MAX_ATTEMPTS) {
            val lockMs = now + LOCKOUT_MS
            context.deviceAuthStore.edit {
                it[KEY_FAILED_ATTEMPTS] = newCount
                it[KEY_LOCKED_UNTIL] = lockMs
            }
            AttemptResult.LockedOut(LOCKOUT_MS)
        } else {
            context.deviceAuthStore.edit { it[KEY_FAILED_ATTEMPTS] = newCount }
            AttemptResult.Wrong(attemptsRemaining = MAX_ATTEMPTS - newCount)
        }
    }

    /** Called on successful biometric unlock. Resets the PIN
     *  counter so a successful fingerprint also clears any prior
     *  "almost locked out" state. */
    suspend fun onBiometricSuccess() {
        context.deviceAuthStore.edit {
            it[KEY_FAILED_ATTEMPTS] = 0
            it[KEY_LOCKED_UNTIL] = 0L
        }
    }

    /** Admin-initiated lockout clear. The remote reset endpoint
     *  (PR-D2) calls this via a sync Flow when the server reports
     *  a reset for this device. */
    suspend fun clearLockout() {
        context.deviceAuthStore.edit {
            it[KEY_FAILED_ATTEMPTS] = 0
            it[KEY_LOCKED_UNTIL] = 0L
        }
    }

    /**
     * PR-D2: apply a server-reported unlock reset if the timestamp
     * has advanced past the last one we've already acted on. Called
     * by [org.der.android.bootstrap.DeviceUnlockResetWatcher] after
     * polling `/edge-api/v1/devices/{id}`.
     *
     * Returns `true` when the reset actually cleared a lockout (so
     * the caller can log / notify).
     */
    suspend fun applyServerResetIfNewer(serverTimestampIso: String?): Boolean {
        if (serverTimestampIso.isNullOrBlank()) return false
        val prefs = context.deviceAuthStore.data.first()
        val lastSeen = prefs[KEY_LAST_SEEN_RESET]
        if (lastSeen == serverTimestampIso) return false
        val wasLocked = (prefs[KEY_LOCKED_UNTIL] ?: 0L) > System.currentTimeMillis()
        context.deviceAuthStore.edit {
            it[KEY_LAST_SEEN_RESET] = serverTimestampIso
            it[KEY_FAILED_ATTEMPTS] = 0
            it[KEY_LOCKED_UNTIL] = 0L
        }
        return wasLocked
    }

    private fun String.toFactorOrNull(): Factor? =
        runCatching { Factor.valueOf(this) }.getOrNull()

    companion object {
        /** Attempts allowed before a lockout cooldown trips. */
        const val MAX_ATTEMPTS = 5

        /** Cooldown duration after the attempt threshold is hit. */
        const val LOCKOUT_MS: Long = 10 * 60 * 1_000  // 10 minutes

        private val KEY_FACTOR = stringPreferencesKey("factor")
        private val KEY_PIN_HASH = stringPreferencesKey("pin-hash")
        private val KEY_FAILED_ATTEMPTS = intPreferencesKey("failed-attempts")
        private val KEY_LOCKED_UNTIL = longPreferencesKey("locked-until-ms")
        /** Most recent server-reported unlock_reset_at we've already
         *  applied. Prevents a stale reset from clearing a fresh
         *  lockout that the operator just triggered. */
        private val KEY_LAST_SEEN_RESET = stringPreferencesKey("last-seen-reset")
    }
}
