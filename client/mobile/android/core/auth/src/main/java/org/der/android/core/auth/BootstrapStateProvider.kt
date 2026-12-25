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
 * right now?". The gate traverses four persistent signals in a
 * strict order:
 *
 *   1. **Environment**  -- has the operator picked a DER server?
 *                          (ServerUrlRepository.bound)
 *   2. **Enrolment**    -- is this device APPROVED against the
 *                          currently bound server?
 *                          (EnrolmentRepository.refreshStatus)
 *   3. **Session**      -- is there a cached signed-in session?
 *                          (SessionRepository.session)
 *   4. **Unlock**       -- does the operator want biometric gate
 *                          on each cold start, and have they
 *                          cleared it this session?
 *                          (BiometricPreference + in-memory flag)
 *
 * The first "no" determines the stage. The old
 * [SessionGateViewModel] only looked at steps 3+4, which is why
 * the app showed the sign-in screen before the operator had any
 * opportunity to tell it which DER to talk to.
 */
@Singleton
class BootstrapStateProvider @Inject constructor(
    private val serverUrl: ServerUrlRepository,
    private val enrolment: EnrolmentRepository,
    private val session: SessionRepository,
    private val biometric: BiometricPreference,
    private val identity: DeviceIdentity,
) {
    sealed interface Stage {
        /** First emission while the signals load. */
        data object Loading : Stage

        /** No bound server. Operator must pick / scan / type a URL. */
        data object NeedEnvironment : Stage

        /** Bound but device is not APPROVED on the current server.
         *  Covers PENDING, BLOCKED, UNENROLLED, UNKNOWN uniformly;
         *  the enrolment screen dispatches on the inner status. */
        data class NeedEnrolment(val status: EnrolmentStatus) : Stage

        /** Env + enrolment OK; need credentials. */
        data object NeedSignIn : Stage

        /** Env + enrolment + session OK; biometric gate pending. */
        data class NeedUnlock(val session: Session) : Stage

        /** Fully bootstrapped. Home + feature screens are reachable. */
        data class Ready(val session: Session) : Stage
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    /** Transient per-process flag -- reset on every cold start. */
    private val _unlocked = MutableStateFlow(false)

    /** Latest enrolment status against the currently bound server.
     *  `null` until the first [refreshEnrolment] completes.
     *  Re-fetched whenever [serverUrl.bound] flips. */
    private val _lastEnrolment = MutableStateFlow<EnrolmentStatus?>(null)

    val stage: StateFlow<Stage> =
        combine(
            serverUrl.bound,
            session.session,
            biometric.required,
            _unlocked,
            _lastEnrolment,
        ) { bound, sess, requireBiom, unlocked, enrolStatus ->
            when {
                !bound -> Stage.NeedEnvironment
                enrolStatus == null -> Stage.Loading
                // Offline returning user: cached session exists but
                // the enrolment GET failed (UNKNOWN). Trust the
                // cached auth -- a later real API call will 403 if
                // the server has actually revoked us, and the gate
                // recomputes on the next recheckEnrolment() call.
                enrolStatus == EnrolmentStatus.UNKNOWN && sess != null -> {
                    if (requireBiom && !unlocked) Stage.NeedUnlock(sess)
                    else Stage.Ready(sess)
                }
                enrolStatus != EnrolmentStatus.APPROVED -> Stage.NeedEnrolment(enrolStatus)
                sess == null -> Stage.NeedSignIn
                requireBiom && !unlocked -> Stage.NeedUnlock(sess)
                else -> Stage.Ready(sess)
            }
        }.stateIn(scope, SharingStarted.Eagerly, Stage.Loading)

    init {
        // On every (re)bind, (re)fetch enrolment status. On unbind,
        // clear it so the gate falls back to Loading / NeedEnvironment.
        scope.launch {
            serverUrl.bound.collectLatest { bound ->
                if (bound) {
                    _lastEnrolment.value = runCatching {
                        enrolment.enrolIfNeeded().status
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

    /** Called by the Unlock screen on biometric success. */
    fun markUnlocked() { _unlocked.value = true }

    /**
     * Sign out while keeping the env + enrolment binding. The gate
     * recomputes to [Stage.NeedSignIn] as soon as
     * [SessionRepository.session] emits null.
     */
    suspend fun signOut() {
        _unlocked.value = false
        session.signOut()
    }

    /** Called by the Enrolment screen (and the sign-in screen when
     *  the server replies 403 "device not approved") to force a
     *  fresh status fetch. */
    fun recheckEnrolment() {
        scope.launch {
            _lastEnrolment.value = runCatching { enrolment.refreshStatus().status }
                .getOrElse { EnrolmentStatus.UNKNOWN }
        }
    }

    /**
     * Rebind to a different DER environment. Wipes the device
     * identity (so the new edge sees a fresh UUID to enrol), clears
     * the session (cookies + persisted auth), and resets the
     * server-url binding so the gate falls back to NeedEnvironment.
     *
     * Call this when the operator picks "Change environment" from
     * Settings or scans a different QR.
     */
    suspend fun rebindEnvironment() {
        session.signOut()
        identity.wipe()
        serverUrl.reset()
        _lastEnrolment.value = null
        _unlocked.value = false
    }

    @Suppress("unused")
    protected fun finalize() {
        scope.cancel()
    }
}
