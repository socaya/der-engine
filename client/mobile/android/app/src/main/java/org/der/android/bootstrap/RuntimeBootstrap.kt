package org.der.android.bootstrap

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import org.der.android.core.auth.BootstrapStateProvider
import org.der.android.core.auth.BootstrapStateProvider.Stage
import org.der.android.core.p2p.PeerMesh
import org.der.android.core.sync.WorkflowHandoffReceiver
import timber.log.Timber
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Wires the DER peer runtime to the bootstrap gate.
 *
 * Previously `WebRtcPeerMesh.start()` was only invoked when the
 * operator navigated to the Peers or Dashboard screens, and
 * `WorkflowHandoffReceiver.start()` was never invoked at all --
 * so a peer-carried run-advance frame arriving before the operator
 * visited those screens was silently lost. This bootstrap observes
 * the gate and keeps the mesh + receiver lifecycle aligned with the
 * app's "are we past enrolment yet?" state:
 *
 *   - Stage >= NeedSignIn   -> start mesh + receiver (idempotent).
 *   - Stage back to NeedEnvironment / NeedEnrolment / Loading
 *                           -> stop the receiver + leave the mesh
 *                              running (it polls with cached auth;
 *                              shutting it down just to restart it
 *                              a second later is churn).
 *
 * Call [install] once, from `Application.onCreate()`.
 */
@Singleton
class RuntimeBootstrap @Inject constructor(
    private val bootstrap: BootstrapStateProvider,
    private val mesh: PeerMesh,
    private val receiver: WorkflowHandoffReceiver,
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var meshStarted = false
    private var receiverStarted = false

    fun install() {
        scope.launch {
            bootstrap.stage.collect { stage ->
                // Mesh runs from sign-in onwards, continuously. The
                // earlier version excluded NeedEnrolment +
                // NeedDeviceAuthSetup, which caused the mesh to
                // start -> stop -> start as the gate transitioned
                // through those stages on a fresh install. The
                // broker polls 401 harmlessly when the session is
                // mid-flow; keeping the mesh up the whole way
                // avoids re-joining the LAN mDNS group twice.
                val enrolled = when (stage) {
                    is Stage.NeedSignIn,
                    is Stage.NeedEnrolment,
                    is Stage.NeedDeviceAuthSetup,
                    is Stage.NeedUnlock,
                    is Stage.Ready -> true
                    is Stage.Loading,
                    is Stage.NeedEnvironment -> false
                }
                if (enrolled) ensureStarted() else ensureStoppedForTeardown(stage)
            }
        }
    }

    private suspend fun ensureStarted() {
        if (!meshStarted) {
            runCatching { mesh.start() }
                .onSuccess { meshStarted = true }
                .onFailure { Timber.w(it, "mesh start failed") }
        }
        if (!receiverStarted) {
            runCatching { receiver.start() }
                .onSuccess { receiverStarted = true }
                .onFailure { Timber.w(it, "workflow-handoff receiver start failed") }
        }
    }

    private suspend fun ensureStoppedForTeardown(stage: Stage) {
        // Only hard-teardown when the operator has actively rebound
        // environments. Transient pre-enrolment visits (first boot,
        // enrolment pending) leave the mesh alone -- it's a no-op
        // until the session materialises anyway.
        if (stage !is Stage.NeedEnvironment) return
        if (receiverStarted) {
            receiver.stop()
            receiverStarted = false
        }
        if (meshStarted) {
            runCatching { mesh.stop() }
                .onFailure { Timber.w(it, "mesh stop failed") }
            meshStarted = false
        }
    }
}
