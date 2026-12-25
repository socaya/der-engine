package org.der.android.ui.apps

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import org.der.android.core.data.network.DerCookieJar
import org.der.android.core.data.network.ServerUrlRepository
import javax.inject.Inject

/**
 * Resolves the WebView viewer's final URL + session cookie by
 * combining the operator-bound DER base URL with the relative
 * path of the launched app, then pulling the DER_SESSION cookie
 * out of the OkHttp cookie jar so the embedded page loads
 * already authenticated.
 */
@HiltViewModel
class WebAppViewerViewModel @Inject constructor(
    private val serverUrl: ServerUrlRepository,
    private val cookieJar: DerCookieJar,
) : ViewModel() {

    data class UiState(
        val resolvedUrl: String? = null,
        val origin: String? = null,
        val sessionCookie: String? = null,
    )

    private val _state = MutableStateFlow(UiState())
    val state: StateFlow<UiState> = _state.asStateFlow()

    fun resolve(relativeUrl: String) {
        viewModelScope.launch {
            val base = serverUrl.current().trimEnd('/')
            val path = if (relativeUrl.startsWith("/")) relativeUrl else "/$relativeUrl"
            val full = "$base$path"
            val baseHttp = base.toHttpUrlOrNull()
            val origin = baseHttp?.let { "${it.scheme}://${it.host}" }
            val cookie = baseHttp?.let { url ->
                cookieJar.loadForRequest(url)
                    .firstOrNull { it.name == "DER_SESSION" }
                    ?.let { "${it.name}=${it.value}; Path=/; HttpOnly" }
            }
            _state.update {
                it.copy(resolvedUrl = full, origin = origin, sessionCookie = cookie)
            }
        }
    }
}
