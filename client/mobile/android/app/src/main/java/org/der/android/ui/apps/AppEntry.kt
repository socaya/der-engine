package org.der.android.ui.apps

import androidx.compose.ui.graphics.vector.ImageVector

/**
 * One row in the Apps tab's catalogue. A unified type so the screen
 * doesn't care whether an entry is a DER-native Compose screen or a
 * web app being WebView'd.
 */
data class AppEntry(
    /** Stable identifier. For DHIS2 apps this is the `appKey`
     *  (e.g. "dhis-web-dashboard"); for native DER apps it's a
     *  local identifier (e.g. "der.capture"). */
    val key: String,
    val label: String,
    val subtitle: String,
    val kind: Kind,
) {
    sealed interface Kind {
        /** Render an existing DER Compose screen via the given
         *  navigation route. */
        data class Native(
            val route: String,
            val icon: ImageVector,
        ) : Kind

        /** Load [url] in the WebView viewer. [url] is a path
         *  relative to the DER server origin (e.g.
         *  "/dhis-web-dashboard/") -- the viewer resolves it
         *  against the bound `ServerUrlRepository.current()`. */
        data class Web(
            val url: String,
            val iconUrl: String?,
        ) : Kind
    }
}
