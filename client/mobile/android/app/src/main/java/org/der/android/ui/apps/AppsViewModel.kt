package org.der.android.ui.apps

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import org.der.android.core.data.network.AppCatalogueEntryDto
import org.der.android.core.data.network.DerApi
import timber.log.Timber
import javax.inject.Inject

/**
 * Loads the Apps tab's merged catalogue. Native DER apps come from
 * [NativeAppRegistry]; installed DHIS2 custom apps come from
 * `/edge-api/v1/apps`. The list is a flat stream of [AppEntry]
 * records; the screen renders a grid without caring about origin.
 *
 * When the DER server is unreachable, the native tiles still render
 * so the operator can continue working with the built-in DER apps.
 */
@HiltViewModel
class AppsViewModel @Inject constructor(
    private val api: DerApi,
) : ViewModel() {

    data class UiState(
        val entries: List<AppEntry> = emptyList(),
        val loading: Boolean = true,
        val error: String? = null,
    )

    private val _state = MutableStateFlow(UiState())
    val state: StateFlow<UiState> = _state.asStateFlow()

    init {
        refresh()
    }

    fun refresh() {
        _state.update { it.copy(loading = true, error = null) }
        viewModelScope.launch {
            val native = NativeAppRegistry.all().map { it.toEntry() }
            val dhis2 = fetchDhis2().map { it.toEntry() }
            _state.update {
                it.copy(
                    entries = (native + dhis2).distinctBy { e -> e.key },
                    loading = false,
                )
            }
        }
    }

    private suspend fun fetchDhis2(): List<AppCatalogueEntryDto> = runCatching {
        val resp = api.listApps()
        if (resp.isSuccessful) resp.body()?.apps.orEmpty() else emptyList()
    }.getOrElse {
        Timber.w(it, "listApps failed")
        _state.update { s -> s.copy(error = "Can't load installed apps right now.") }
        emptyList()
    }

    private fun NativeApp.toEntry(): AppEntry = AppEntry(
        key = key,
        label = label,
        subtitle = subtitle,
        kind = AppEntry.Kind.Native(route = route, icon = icon),
    )

    private fun AppCatalogueEntryDto.toEntry(): AppEntry {
        // Native route override (e.g. a known DHIS2 shortname that
        // we render with a Compose screen). Falls back to a WebView
        // when no native implementation exists.
        val nativeOverride = NativeAppRegistry.routeFor(appKey)
        return AppEntry(
            key = appKey,
            label = displayName,
            subtitle = "DHIS2 app · v$version",
            kind = if (nativeOverride != null) {
                // We own a native Compose screen for this shortname;
                // use our icon rather than the server's URL so the
                // tile looks consistent with the built-in DER apps.
                AppEntry.Kind.Native(
                    route = nativeOverride.route,
                    icon = nativeOverride.icon,
                )
            } else {
                AppEntry.Kind.Web(
                    url = launchUrl ?: "/dhis-web-$appKey/",
                    iconUrl = iconUrl,
                )
            },
        )
    }
}
