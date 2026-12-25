package org.der.android.ui.account

import android.content.pm.PackageManager
import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import org.der.android.core.data.device.DeviceIdentity
import org.der.android.core.data.network.DerApi
import org.der.android.core.data.network.ServerUrlRepository
import timber.log.Timber
import javax.inject.Inject

/**
 * Backs [AboutDerScreen] -- app build info + the DER server's
 * self-reported health response. Non-blocking: renders what it
 * has even if the server is unreachable.
 */
@HiltViewModel
class AboutDerViewModel @Inject constructor(
    @ApplicationContext private val context: Context,
    private val api: DerApi,
    private val serverUrl: ServerUrlRepository,
    private val identity: DeviceIdentity,
) : ViewModel() {

    data class UiState(
        val appVersion: String = "",
        val buildType: String = "",
        val serverUrl: String = "",
        val serverVersion: String = "",
        val serverCommit: String = "",
        val dhis2Version: String = "",
        val serverBuildTime: String = "",
        val deviceId: String = "",
        val userAgent: String = "",
        val loading: Boolean = true,
        val serverError: String? = null,
    )

    private val _state = MutableStateFlow(UiState())
    val state: StateFlow<UiState> = _state.asStateFlow()

    init {
        _state.value = _state.value.copy(
            appVersion = readVersion(),
            buildType = if (org.der.android.BuildConfig.DEBUG) "debug" else "release",
            userAgent = identity.userAgent(),
        )
        viewModelScope.launch {
            _state.update { it.copy(deviceId = identity.deviceId().toString()) }
        }
        viewModelScope.launch {
            _state.update { it.copy(serverUrl = serverUrl.current()) }
            fetchHealth()
        }
    }

    private suspend fun fetchHealth() {
        runCatching { api.systemHealth() }
            .onSuccess { resp ->
                val body = resp.body()
                if (resp.isSuccessful && body != null) {
                    _state.update {
                        it.copy(
                            loading = false,
                            serverVersion = body.version.orEmpty(),
                            serverCommit = body.commit.orEmpty(),
                            dhis2Version = body.dhis2Reference?.version.orEmpty(),
                            serverBuildTime = body.buildTime.orEmpty(),
                            serverError = null,
                        )
                    }
                } else {
                    _state.update {
                        it.copy(loading = false, serverError = "HTTP ${resp.code()}")
                    }
                }
            }.onFailure { ex ->
                Timber.w(ex, "systemHealth failed")
                _state.update {
                    it.copy(loading = false,
                        serverError = ex.message ?: "Server unreachable")
                }
            }
    }

    private fun readVersion(): String = runCatching {
        val info = context.packageManager.getPackageInfo(context.packageName, 0)
        "${info.versionName} (${info.longVersionCode})"
    }.getOrElse { "unknown" }
}
