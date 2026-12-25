package org.der.android.bootstrap

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import org.der.android.core.auth.BootstrapStateProvider
import org.der.android.core.auth.DeviceAuthRepository
import org.der.android.core.data.device.DeviceIdentity
import org.der.android.core.data.network.DerApi
import timber.log.Timber
import javax.inject.Inject
import javax.inject.Singleton

/**
 * PR-D2 client half: when the native handheld is sitting in a PIN
 * lockout cooldown, periodically GET `/edge-api/v1/devices/{id}` to
 * see whether an admin has pushed an unlock reset from the DER
 * server. The admin-UI "Reset device unlock" action stamps
 * `edge_device.unlock_reset_at = now()`; this watcher picks up the
 * fresh timestamp and clears the local lockout counter so the
 * operator can try their PIN again without waiting out the
 * 10-minute cooldown.
 *
 * Polls only while locked, so the usual gate traffic is unchanged.
 * Call [install] once from `Application.onCreate()`.
 */
@Singleton
class DeviceUnlockResetWatcher @Inject constructor(
    private val deviceAuth: DeviceAuthRepository,
    private val identity: DeviceIdentity,
    private val api: DerApi,
    private val bootstrap: BootstrapStateProvider,
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    fun install() {
        scope.launch {
            deviceAuth.config.collectLatest { cfg ->
                // Poll only while locked out. On unlock the Flow
                // emits a new config and this collector cancels
                // the previous polling loop automatically via
                // collectLatest.
                if (!cfg.isLocked()) return@collectLatest
                val stage = bootstrap.stage.value
                if (stage is BootstrapStateProvider.Stage.NeedEnvironment
                    || stage is BootstrapStateProvider.Stage.Loading) {
                    return@collectLatest
                }
                pollWhileLocked()
            }
        }
    }

    private suspend fun pollWhileLocked() {
        while (true) {
            val cfg = deviceAuth.current()
            if (!cfg.isLocked()) return
            runCatching {
                val deviceId = identity.deviceId().toString()
                val resp = api.getDevice(deviceId)
                val body = if (resp.isSuccessful) resp.body() else null
                if (body != null) {
                    val cleared = deviceAuth.applyServerResetIfNewer(body.unlockResetAt)
                    if (cleared) {
                        Timber.i("admin-initiated unlock reset cleared local lockout")
                        return
                    }
                }
            }.onFailure { Timber.w(it, "unlock-reset poll failed") }
            delay(POLL_INTERVAL_MS)
        }
    }

    companion object {
        /** 30s cadence -- a 10-minute lockout gives ~20 polls, low
         *  enough to feel responsive without hammering the server. */
        const val POLL_INTERVAL_MS: Long = 30_000
    }
}
