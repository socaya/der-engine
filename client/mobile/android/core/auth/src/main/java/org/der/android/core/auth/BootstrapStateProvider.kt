package org.der.android.core.auth

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import org.der.android.core.data.device.DeviceIdentity
import org.der.android.core.data.network.ServerUrlRepository
import org.der.android.core.domain.EnrolmentStatus
import org.der.android.core.domain.Session
import timber.log.Timber
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Central decision maker for "what nav root should the app show
 * right now?". The gate traverses five persistent signals in a
 * strict order:
 *
 *   1. **Environment**       -- has the operator picked a DER server?
 *   2. **Enrolment**         -- is this device APPROVED against it?
 *   3. **Device auth setup** -- has the operator picked biometric/PIN?
 *   4. **Session**           -- is there a cached signed-in session?
 *   5. **Unlock**            -- biometric/PIN re-prompt on cold start
 *                               or after an idle timeout.
 *
 * The first "no" determines the stage. Device auth setup is
 * mandatory and lives between enrolment and sign-in so a CHW
 * cannot sign a stolen handheld into DER without going through a
 * local gate.
 */
@Singleton
class BootstrapStateProvider @Inject constructor(
    private val serverUrl: ServerUrlRepository,
    private val enrolment: EnrolmentRepository,
    private val session: SessionRepository,
    private val deviceAuth: DeviceAuthRepository,
    private val identity: DeviceIdentity,
) {
    sealed interface Stage {
        /** First emission while the signals load. */
        data object Loading : Stage

        /** No bound server. Operator must pick / scan / type a URL. */
        data object NeedEnvironment : Stage

        /** Bound but device is not APPROVED on the current server. */
        data class NeedEnrolment(val status: EnrolmentStatus) : Stage

        /** Enrolment is APPROVED but the operator hasn't picked a
         *  device-level unlock factor yet. Mandatory one-shot setup. */
        data object NeedDeviceAuthSetup : Stage

        /** Env + enrolment + device-auth configured; need credentials. */
        data object NeedSignIn : Stage

        /** Session cached; waiting for biometric/PIN unlock. */
        data class NeedUnlock(
            val session: Session,
            val factor: DeviceAuthRepository.Factor,
            val lockedUntilEpochMs: Long,
        ) : Stage

        /** Fully bootstrapped. Home + feature screens are reachable. */
        data class Ready(val session: Session) : Stage
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    /** Epoch-ms until which the app considers the device "unlocked"
     *  without re-prompting. 0 means "not unlocked right now". Set
     *  to `now + IDLE_WINDOW_MS` on every successful unlock. */
    private val _unlockedUntilMs = MutableStateFlow(0L)

    /** Latest enrolment status against the currently bound server.
     *  `null` until the first fetch completes. */
    private val _lastEnrolment = MutableStateFlow<EnrolmentStatus?>(null)

    val stage: StateFlow<Stage> =
        combine(
            serverUrl.bound,
            session.session,
            deviceAuth.config,
            _unlockedUntilMs,
            _lastEnrolment,
        ) { bound, sess, authConfig, unlockedUntil, enrolStatus ->
            val now = System.currentTimeMillis()
            val unlocked = unlockedUntil > now
            when {
                !bound -> Stage.NeedEnvironment
                // Sign-in has to come BEFORE enrolment -- the DER
                // server's /devices/enrol + /devices/{id} endpoints
                // require an authenticated EdgeUserPrincipal, so
                // without a session any enrolment check returns 401
                // and the gate would dead-lock on an infinite
                // "waiting for approval" loop. SessionRepository
                // .signIn calls enrolIfNeeded internally on success,
                // which seeds _lastEnrolment via the init collector.
                sess == null -> Stage.NeedSignIn
                enrolStatus == null -> Stage.Loading
                // Returning user whose cached session + enrolment
                // check went UNKNOWN (offline). Trust the cached
                // auth; a later real API call will 403 if the
                // server has actually revoked us.
                enrolStatus == EnrolmentStatus.UNKNOWN -> {
                    if (authConfig.factor == DeviceAuthRepository.Factor.NONE) {
                        Stage.NeedDeviceAuthSetup
                    } else if (!unlocked) {
                        Stage.NeedUnlock(sess, authConfig.factor, authConfig.lockedUntilEpochMs)
                    } else {
                        Stage.Ready(sess)
                    }
                }
                enrolStatus != EnrolmentStatus.APPROVED -> Stage.NeedEnrolment(enrolStatus)
                authConfig.factor == DeviceAuthRepository.Factor.NONE -> Stage.NeedDeviceAuthSetup
                !unlocked -> Stage.NeedUnlock(sess, authConfig.factor, authConfig.lockedUntilEpochMs)
                else -> Stage.Ready(sess)
            }
        }.stateIn(scope, SharingStarted.Eagerly, Stage.Loading)

    init {
        // Enrolment status is only meaningful once we hold a
        // session. Observe both (bound, session) and re-fetch
        // whenever either changes; drop the stored status when
        // either goes away so the gate reverts to Loading /
        // NeedEnvironment / NeedSignIn cleanly.
        scope.launch {
            combine(serverUrl.bound, session.session) { b, s -> b to s }
                .collectLatest { (bound, sess) ->
                    if (bound && sess != null) {
                        _lastEnrolment.value = runCatching {
                            enrolment.refreshStatus().status
                        }.getOrElse {
                            Timber.w(it, "bootstrap enrolment check threw")
                            EnrolmentStatus.UNKNOWN
                        }
                    } else {
                        _lastEnrolment.value = null
                    }
                }
        }
    }

    /** Called by the Unlock screen on a successful unlock
     *  (biometric success OR correct PIN). Extends the idle window
     *  by [IDLE_WINDOW_MS]; the gate stays [Stage.Ready] until that
     *  window elapses without a fresh touch. */
    fun markUnlocked() {
        _unlockedUntilMs.value = System.currentTimeMillis() + IDLE_WINDOW_MS
    }

    /** Called when the app returns to the foreground. If the idle
     *  window has lapsed the user is pushed back through the unlock
     *  gate; otherwise this is a no-op. */
    fun checkIdleTimeout() {
        if (_unlockedUntilMs.value <= System.currentTimeMillis()) {
            _unlockedUntilMs.value = 0L
        }
    }

    /** Force a re-lock, e.g. when the operator has explicitly
     *  backgrounded via a "lock now" action. */
    fun forceLock() {
        _unlockedUntilMs.value = 0L
    }

    suspend fun signOut() {
        _unlockedUntilMs.value = 0L
        session.signOut()
    }

    fun recheckEnrolment() {
        scope.launch {
            _lastEnrolment.value = runCatching { enrolment.refreshStatus().status }
                .getOrElse { EnrolmentStatus.UNKNOWN }
        }
    }

    /**
     * Rebind to a different DER environment. Wipes device identity,
     * session, bound URL, AND device-auth factor -- the new edge
     * will enrol a fresh UUID and the operator will re-pick a lock.
     */
    suspend fun rebindEnvironment() {
        session.signOut()
        identity.wipe()
        serverUrl.reset()
        deviceAuth.wipe()
        _lastEnrolment.value = null
        _unlockedUntilMs.value = 0L
    }

    @Suppress("unused")
    protected fun finalize() {
        scope.cancel()
    }

    companion object {
        /** How long a successful unlock keeps the session open
         *  before a backgrounding resume triggers a re-prompt. */
        val IDLE_WINDOW_MS: Long = 5 * 60 * 1_000  // 5 minutes
    }
}
