package org.der.android.ui.apps

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.Assignment
import androidx.compose.material.icons.outlined.Checklist
import androidx.compose.material.icons.outlined.Dashboard
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.Hub
import androidx.compose.material.icons.outlined.Route
import androidx.compose.material.icons.outlined.Sync
import androidx.compose.ui.graphics.vector.ImageVector
import org.der.android.ui.DerRoute

/**
 * Registry of (a) DER-native Android apps with their Compose
 * routes + icons, and (b) known DHIS2 app shortnames that have
 * native Android equivalents so taps from the installed-apps
 * catalogue route to the native screen instead of a WebView.
 *
 * The hybrid policy: a `dhis-web-*` app with a native entry here
 * renders with the Android Compose screen (consistent branding,
 * offline-first behavior); anything else falls through to the
 * WebView viewer.
 */
data class NativeApp(
    val key: String,
    val label: String,
    val subtitle: String,
    val route: String,
    val icon: ImageVector,
)

object NativeAppRegistry {

    /** DER-native apps always present in the Apps tab, regardless
     *  of what the installed-apps endpoint returns. Order drives
     *  the grid layout. */
    private val NATIVE: List<NativeApp> = listOf(
        NativeApp(
            key = "der.data-entry",
            label = "Data entry",
            subtitle = "Aggregate datasets",
            route = DerRoute.DataEntry.path,
            icon = Icons.AutoMirrored.Outlined.Assignment,
        ),
        NativeApp(
            key = "der.capture",
            label = "Capture",
            subtitle = "Tracker + events",
            route = DerRoute.Capture.path,
            icon = Icons.Outlined.Edit,
        ),
        NativeApp(
            key = "der.workflow",
            label = "Workflow",
            subtitle = "Service-point steps",
            route = DerRoute.Workflow.path,
            icon = Icons.Outlined.Route,
        ),
        NativeApp(
            key = "der.dashboard",
            label = "Dashboard",
            subtitle = "Sync · network · recent",
            route = DerRoute.Dashboard.path,
            icon = Icons.Outlined.Dashboard,
        ),
        NativeApp(
            key = "der.approvals",
            label = "Approvals",
            subtitle = "Supervisor queue + referrals",
            route = DerRoute.Approvals.path,
            icon = Icons.Outlined.Checklist,
        ),
        NativeApp(
            key = "der.peers",
            label = "Peers",
            subtitle = "Peer-to-peer mesh",
            route = DerRoute.Peers.path,
            icon = Icons.Outlined.Hub,
        ),
        NativeApp(
            key = "der.sync",
            label = "Sync",
            subtitle = "Pending captures + workers",
            route = DerRoute.Sync.path,
            icon = Icons.Outlined.Sync,
        ),
    )

    /**
     * Native-override map: DHIS2 appKeys whose Compose equivalents
     * we own. When an entry in the `/edge-api/v1/apps` catalogue
     * matches one of these keys, the Apps tab routes the tap to
     * the Compose screen instead of a WebView.
     */
    private val DHIS2_NATIVE_OVERRIDES: Map<String, NativeApp> = mapOf(
        "dhis-web-data-entry"          to NATIVE.first { it.key == "der.data-entry" },
        "dhis-web-aggregate-data-entry" to NATIVE.first { it.key == "der.data-entry" },
        "dhis-web-event-capture"       to NATIVE.first { it.key == "der.capture" },
        "dhis-web-tracker-capture"     to NATIVE.first { it.key == "der.capture" },
        "dhis-web-dashboard"           to NATIVE.first { it.key == "der.dashboard" },
        "dhis-web-approval"            to NATIVE.first { it.key == "der.approvals" },
    )

    fun all(): List<NativeApp> = NATIVE

    /** Native override for a DHIS2 appKey, or null if no native
     *  implementation exists. */
    fun routeFor(appKey: String): NativeApp? = DHIS2_NATIVE_OVERRIDES[appKey]
}
