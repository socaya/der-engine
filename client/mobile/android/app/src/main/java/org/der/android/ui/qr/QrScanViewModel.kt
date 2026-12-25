package org.der.android.ui.qr

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.launch
import org.der.android.core.auth.BootstrapStateProvider
import org.der.android.core.data.network.ServerUrlRepository
import javax.inject.Inject

/**
 * Applies a scanned QR payload. Phase MVP only handles a bare DER
 * server URL -- the admin-UI enrolment QR is planned to carry a
 * compact JSON payload (server URL + optional enrolment hint); the
 * JSON path lands in a follow-up once the server emits it.
 *
 * If the device is already bound to a different DER server, we
 * rebind first (which clears session + device identity + journals)
 * so the new environment sees a fresh enrolment candidate.
 */
@HiltViewModel
class QrScanViewModel @Inject constructor(
    private val serverUrl: ServerUrlRepository,
    private val bootstrap: BootstrapStateProvider,
) : ViewModel() {

    fun apply(payload: String) {
        viewModelScope.launch {
            if (serverUrl.isBound()) {
                bootstrap.rebindEnvironment()
            }
            serverUrl.set(payload)
        }
    }
}
