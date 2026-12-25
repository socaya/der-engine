package org.der.android.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavController
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import org.der.android.core.auth.BootstrapStateProvider.Stage
import org.der.android.core.domain.ProgramType
import org.der.android.feature.approvals.ApprovalsScreen
import org.der.android.feature.capture.CaptureScreen
import org.der.android.feature.capture.EventListScreen
import org.der.android.feature.capture.EventNewScreen
import org.der.android.feature.capture.TeiDetailScreen
import org.der.android.feature.capture.TrackerEnrolScreen
import org.der.android.feature.capture.TrackerSearchScreen
import org.der.android.feature.dashboard.DashboardScreen
import org.der.android.feature.dataentry.AggregateFormScreen
import org.der.android.feature.dataentry.DataEntryScreen
import org.der.android.feature.devices.DevicesScreen
import org.der.android.feature.devices.EnrolmentScreen
import org.der.android.feature.settings.SettingsScreen
import org.der.android.feature.workflow.WorkflowRunScreen
import org.der.android.feature.workflow.WorkflowScreen
import org.der.android.ui.home.HomeScreen
import org.der.android.ui.peers.PeersScreen
import org.der.android.ui.signin.SignInScreen
import org.der.android.ui.sync.SyncScreen

/**
 * Root nav graph. The [BootstrapStateProvider] drives a four-step
 * gate -- environment -> enrolment -> session -> unlock -- before
 * the operator lands on Home. The first three steps live outside
 * the main NavHost so the back stack is well-defined (there is no
 * "back from Home to SignIn"; the session invalidates and the gate
 * recomputes).
 */
@Composable
fun DerApp(
    initialDeepLink: String? = null,
    viewModel: SessionGateViewModel = hiltViewModel(),
) {
    val stage by viewModel.stage.collectAsStateWithLifecycle()
    when (val s = stage) {
        Stage.Loading -> SplashBox()
        Stage.NeedEnvironment -> org.der.android.ui.environment.EnvironmentPickScreen(
            onScanQr = { /* deferred -- QR override surface is reachable from Settings */ },
            onBound = { viewModel.recheckEnrolment() },
        )
        is Stage.NeedEnrolment -> {
            EnrolmentScreen(
                onApproved = { viewModel.recheckEnrolment() },
                onSignedOut = { viewModel.rebindEnvironment() },
            )
        }
        Stage.NeedDeviceAuthSetup -> {
            // Mandatory post-enrolment unlock-method setup. The
            // screen flips viewModel.state.done once biometric or
            // PIN is persisted; the gate flow then re-renders
            // automatically via DeviceAuthRepository.config.
            org.der.android.ui.deviceauth.DeviceAuthSetupScreen(
                onDone = { /* gate auto-recomputes to NeedSignIn */ },
            )
        }
        is Stage.NeedUnlock -> {
            // Gated outside the NavHost so a deep-link cannot land
            // the operator on a feature screen before unlock.
            org.der.android.ui.unlock.UnlockScreen(
                factor = s.factor,
                onUnlocked = { /* gate auto-recomputes via markUnlocked */ },
                onSignOut = { viewModel.signOut() },
            )
        }
        Stage.NeedSignIn, is Stage.Ready -> {
            val nav = rememberNavController()
            val start = when (s) {
                Stage.NeedSignIn -> DerRoute.SignIn.path
                is Stage.Ready -> DerRoute.Home.path
                else -> DerRoute.Home.path
            }
            // Honor cold-start deep-link once the nav graph is set
            // up. We pin the launcher at Home first so Back still
            // goes to a sensible place.
            androidx.compose.runtime.LaunchedEffect(initialDeepLink, start) {
                if (!initialDeepLink.isNullOrBlank()
                    && start == DerRoute.Home.path
                    && initialDeepLink in DEEP_LINK_ALLOW) {
                    nav.navigate(initialDeepLink)
                }
            }
            // Bottom-nav spec shared by every post-gate top-level
            // screen. Tapping a tab replaces the current destination
            // with popUpTo-based clearing so the back stack stays
            // shallow.
            fun bottomNavFor(current: org.der.android.ui.shell.BottomTab) =
                org.der.android.ui.shell.BottomNavSpec(
                    selected = current,
                    onSelect = { tab ->
                        val route = when (tab) {
                            org.der.android.ui.shell.BottomTab.HOME -> DerRoute.Home.path
                            org.der.android.ui.shell.BottomTab.APPS -> DerRoute.Apps.path
                            org.der.android.ui.shell.BottomTab.WORKFLOW -> DerRoute.Workflow.path
                            org.der.android.ui.shell.BottomTab.SETTINGS -> DerRoute.Settings.path
                        }
                        if (tab != current) {
                            nav.navigate(route) {
                                popUpTo(DerRoute.Home.path) { inclusive = false }
                                launchSingleTop = true
                            }
                        }
                    },
                )

            NavHost(navController = nav, startDestination = start) {
                composable(DerRoute.SignIn.path) {
                    SignInScreen(
                        // Session flow auto-flips the gate; no manual nav.
                        onSignedIn = { },
                        // Server said 403 device-not-approved -- the gate
                        // re-renders the top-level Enrolment screen.
                        onDeviceNotApproved = { viewModel.recheckEnrolment() },
                    )
                }
                composable(DerRoute.Home.path) {
                    HomeScreen(
                        onNavigate = { route -> nav.navigate(route) },
                        // signOut clears the session; stage flips back to
                        // NeedSignIn and the gate re-renders the SignIn root.
                        onSignedOut = { viewModel.signOut() },
                        bottomNav = bottomNavFor(org.der.android.ui.shell.BottomTab.HOME),
                        onOpenAccount = { nav.navigate(DerRoute.Account.path) },
                        onOpenAbout = { nav.navigate(DerRoute.AboutDer.path) },
                    )
                }
                composable(DerRoute.Apps.path) {
                    org.der.android.ui.shell.DerAppShell(
                        onLauncherClick = { nav.replaceWith(DerRoute.Home) },
                        bottomNav = bottomNavFor(org.der.android.ui.shell.BottomTab.APPS),
                        onOpenAccount = { nav.navigate(DerRoute.Account.path) },
                        onOpenAbout = { nav.navigate(DerRoute.AboutDer.path) },
                    ) { padding ->
                        androidx.compose.foundation.layout.Box(
                            modifier = Modifier.padding(padding),
                        ) {
                            org.der.android.ui.apps.AppsScreen(
                                onNavigateNative = { route -> nav.navigate(route) },
                                onOpenWebApp = { url, label ->
                                    nav.navigate(DerRoute.WebApp.pathFor(url, label))
                                },
                            )
                        }
                    }
                }
                composable(
                    route = DerRoute.WebApp.pattern,
                    arguments = listOf(
                        navArgument("url") { type = NavType.StringType },
                        navArgument("label") { type = NavType.StringType },
                    ),
                ) { backStackEntry ->
                    val rawUrl = backStackEntry.arguments?.getString("url").orEmpty()
                    val label = backStackEntry.arguments?.getString("label").orEmpty()
                    org.der.android.ui.apps.WebAppViewerScreen(
                        relativeUrl = java.net.URLDecoder.decode(rawUrl, "UTF-8"),
                        label = java.net.URLDecoder.decode(label, "UTF-8"),
                        onBack = { nav.popBackStack() },
                    )
                }
                composable(DerRoute.DataEntry.path) {
                    DataEntryScreen(
                        onOpen = { id -> nav.navigate(DerRoute.DataEntryForm.pathFor(id)) },
                    )
                }
                composable(
                    route = DerRoute.DataEntryForm.pattern,
                    arguments = listOf(navArgument("id") { type = NavType.StringType }),
                ) {
                    AggregateFormScreen(onSaved = { nav.popBackStack() })
                }
                composable(DerRoute.Capture.path) {
                    CaptureScreen(
                        onOpen = { programId, type ->
                            val route = when (type) {
                                ProgramType.WITH_REGISTRATION ->
                                    DerRoute.TrackerSearch.pathFor(programId)
                                ProgramType.WITHOUT_REGISTRATION ->
                                    DerRoute.EventList.pathFor(programId)
                            }
                            nav.navigate(route)
                        },
                    )
                }
                composable(
                    route = DerRoute.TrackerSearch.pattern,
                    arguments = listOf(navArgument("programId") { type = NavType.StringType }),
                ) { backStackEntry ->
                    val programId = backStackEntry.arguments?.getString("programId").orEmpty()
                    val scanned by backStackEntry.savedStateHandle
                        .getStateFlow(SCAN_RESULT_KEY, "")
                        .collectAsStateWithLifecycle()
                    TrackerSearchScreen(
                        scanResult = scanned.takeIf { it.isNotBlank() },
                        onConsumeScanResult = {
                            backStackEntry.savedStateHandle[SCAN_RESULT_KEY] = ""
                        },
                        onEnrolNewPatient = {
                            nav.navigate(DerRoute.TrackerEnrol.pathFor(programId))
                        },
                        onOpenTei = { teiUid ->
                            nav.navigate(DerRoute.TeiDetail.pathFor(programId, teiUid))
                        },
                        onScanBarcode = {
                            nav.navigate(DerRoute.BarcodeScan.path)
                        },
                    )
                }
                composable(DerRoute.BarcodeScan.path) {
                    org.der.android.ui.scan.BarcodeScanScreen(
                        title = "Scan patient barcode",
                        onDecoded = { decoded ->
                            nav.previousBackStackEntry?.savedStateHandle
                                ?.set(SCAN_RESULT_KEY, decoded)
                            nav.popBackStack()
                        },
                        onDismiss = { nav.popBackStack() },
                    )
                }
                composable(
                    route = DerRoute.TrackerEnrol.pattern,
                    arguments = listOf(navArgument("programId") { type = NavType.StringType }),
                ) {
                    TrackerEnrolScreen(onEnrolled = { nav.popBackStack() })
                }
                composable(
                    route = DerRoute.TeiDetail.pattern,
                    arguments = listOf(
                        navArgument("programId") { type = NavType.StringType },
                        navArgument("teiUid") { type = NavType.StringType },
                    ),
                ) { backStackEntry ->
                    val programId = backStackEntry.arguments?.getString("programId").orEmpty()
                    TeiDetailScreen(
                        onAddStageEvent = {
                            nav.navigate(DerRoute.EventNew.pathFor(programId))
                        },
                    )
                }
                composable(
                    route = DerRoute.EventList.pattern,
                    arguments = listOf(navArgument("programId") { type = NavType.StringType }),
                ) { backStackEntry ->
                    val programId = backStackEntry.arguments?.getString("programId").orEmpty()
                    EventListScreen(
                        onNewEvent = { nav.navigate(DerRoute.EventNew.pathFor(programId)) },
                        onOpenEvent = { eventUid ->
                            nav.navigate(DerRoute.EventEdit.pathFor(programId, eventUid))
                        },
                    )
                }
                composable(
                    route = DerRoute.EventNew.pattern,
                    arguments = listOf(navArgument("programId") { type = NavType.StringType }),
                ) { EventNewScreen(onSaved = { nav.popBackStack() }) }
                composable(
                    route = DerRoute.EventEdit.pattern,
                    arguments = listOf(
                        navArgument("programId") { type = NavType.StringType },
                        navArgument("eventUid") { type = NavType.StringType },
                    ),
                ) { EventNewScreen(onSaved = { nav.popBackStack() }) }
                composable(DerRoute.Workflow.path) {
                    org.der.android.ui.shell.DerAppShell(
                        onLauncherClick = { nav.replaceWith(DerRoute.Home) },
                        bottomNav = bottomNavFor(org.der.android.ui.shell.BottomTab.WORKFLOW),
                        onOpenAccount = { nav.navigate(DerRoute.Account.path) },
                        onOpenAbout = { nav.navigate(DerRoute.AboutDer.path) },
                    ) { padding ->
                        androidx.compose.foundation.layout.Box(
                            modifier = Modifier.padding(padding),
                        ) {
                            WorkflowScreen(
                                onOpenStep = { runId, stepId ->
                                    nav.navigate(DerRoute.WorkflowRun.pathFor(runId, stepId))
                                },
                                onOpenHistory = { runId ->
                                    nav.navigate(DerRoute.WorkflowContributions.pathFor(runId))
                                },
                            )
                        }
                    }
                }
                composable(
                    route = DerRoute.WorkflowRun.pattern,
                    arguments = listOf(
                        navArgument("runId") { type = NavType.StringType },
                        navArgument("stepId") { type = NavType.StringType },
                    ),
                ) { WorkflowRunScreen(onDone = { nav.popBackStack() }) }
                composable(
                    route = DerRoute.WorkflowContributions.pattern,
                    arguments = listOf(
                        navArgument("runId") { type = NavType.StringType },
                    ),
                ) { org.der.android.feature.workflow.WorkflowContributionsScreen() }
                composable(DerRoute.Dashboard.path) {
                    org.der.android.ui.shell.DerAppShell(
                        onLauncherClick = { nav.replaceWith(DerRoute.Home) },
                    ) { padding ->
                        androidx.compose.foundation.layout.Box(
                            modifier = Modifier.padding(padding),
                        ) { DashboardScreen() }
                    }
                }
                composable(DerRoute.Approvals.path) { ApprovalsScreen() }
                composable(DerRoute.Peers.path) { PeersScreen() }
                composable(DerRoute.Sync.path) { SyncScreen() }
                composable(DerRoute.Devices.path) { DevicesScreen() }
                composable(DerRoute.Settings.path) {
                    val context = androidx.compose.ui.platform.LocalContext.current
                    org.der.android.ui.shell.DerAppShell(
                        onLauncherClick = { nav.replaceWith(DerRoute.Home) },
                        bottomNav = bottomNavFor(org.der.android.ui.shell.BottomTab.SETTINGS),
                        onOpenAccount = { nav.navigate(DerRoute.Account.path) },
                        onOpenAbout = { nav.navigate(DerRoute.AboutDer.path) },
                    ) { padding ->
                        androidx.compose.foundation.layout.Box(
                            modifier = Modifier.padding(padding),
                        ) {
                            SettingsScreen(
                                // LocalDataWiper clears every store, so
                                // the gate auto-flips to NeedEnvironment
                                // and this NavHost branch unmounts.
                                onWiped = { },
                                onFeedback = { payload ->
                                    org.der.android.ui.settings.FeedbackComposer.launch(
                                        context = context,
                                        appVersion = payload.appVersion,
                                        deviceId = payload.deviceId,
                                        userAgent = payload.userAgent,
                                        username = payload.username,
                                        pendingCaptures = payload.pendingCaptures,
                                        serverUrl = payload.serverUrl,
                                    )
                                },
                                onScanQr = { nav.navigate(DerRoute.QrScan.path) },
                            )
                        }
                    }
                }
                composable(DerRoute.QrScan.path) {
                    val vm: org.der.android.ui.qr.QrScanViewModel = hiltViewModel()
                    org.der.android.ui.qr.QrScanScreen(
                        onDecoded = { payload ->
                            vm.apply(payload)
                            nav.popBackStack()
                        },
                        onCancel = { nav.popBackStack() },
                    )
                }
                composable(DerRoute.Account.path) {
                    org.der.android.ui.account.AccountPreferencesScreen(
                        onBack = { nav.popBackStack() },
                        onChangePassword = { nav.navigate(DerRoute.ChangePassword.path) },
                        onOpenAppearance = { nav.navigate(DerRoute.Settings.path) },
                        onOpenSecurity = { nav.navigate(DerRoute.Settings.path) },
                        onOpenAbout = { nav.navigate(DerRoute.AboutDer.path) },
                        onOpenNetworkStatus = { nav.navigate(DerRoute.NetworkStatus.path) },
                        onOpenDhis2Status = { nav.navigate(DerRoute.Dhis2Status.path) },
                        onOpenStorage = { nav.navigate(DerRoute.DerStorage.path) },
                        onOpenScheduledEvents = { nav.navigate(DerRoute.ScheduledEvents.path) },
                        onOpenSessionDetails = { nav.navigate(DerRoute.SessionDetails.path) },
                        onOpenHelp = { nav.navigate(DerRoute.Help.path) },
                    )
                }
                composable(DerRoute.ChangePassword.path) {
                    org.der.android.ui.account.ChangePasswordScreen(
                        onBack = { nav.popBackStack() },
                        onDone = { nav.popBackStack() },
                    )
                }
                composable(DerRoute.AboutDer.path) {
                    org.der.android.ui.account.AboutDerScreen(
                        onBack = { nav.popBackStack() },
                    )
                }
                composable(DerRoute.NetworkStatus.path) {
                    org.der.android.ui.ops.NetworkStatusScreen(
                        onBack = { nav.popBackStack() },
                    )
                }
                composable(DerRoute.Dhis2Status.path) {
                    org.der.android.ui.ops.Dhis2StatusScreen(
                        onBack = { nav.popBackStack() },
                    )
                }
                composable(DerRoute.DerStorage.path) {
                    org.der.android.ui.ops.DerStorageScreen(
                        onBack = { nav.popBackStack() },
                    )
                }
                composable(DerRoute.ScheduledEvents.path) {
                    org.der.android.ui.ops.ScheduledEventsScreen(
                        onBack = { nav.popBackStack() },
                    )
                }
                composable(DerRoute.SessionDetails.path) {
                    org.der.android.ui.ops.SessionDetailsScreen(
                        onBack = { nav.popBackStack() },
                    )
                }
                composable(DerRoute.Help.path) {
                    org.der.android.ui.ops.HelpScreen(
                        onBack = { nav.popBackStack() },
                    )
                }
            }
        }
    }
}

/** Navigate to [route], clearing the current destination from the back stack. */
private fun NavController.replaceWith(route: DerRoute) {
    val current = currentDestination?.route
    navigate(route.path) {
        if (current != null) popUpTo(current) { inclusive = true }
    }
}

@Composable
private fun SplashBox() {
    Surface(modifier = Modifier.fillMaxSize()) {
        Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            CircularProgressIndicator()
        }
    }
}

/** Whitelist for notification-driven deep-link routes.
 *  Prevents a rogue intent from routing anywhere it pleases. */
private val DEEP_LINK_ALLOW = setOf(
    "workflow", "dashboard", "approvals", "sync", "capture", "data-entry",
)

/** Nav-level SavedStateHandle key for passing a scanned barcode
 *  back to the requesting screen. */
private const val SCAN_RESULT_KEY = "scanResult"

sealed class DerRoute(val path: String) {
    data object SignIn : DerRoute("sign-in")
    data object Home : DerRoute("home")
    data object Apps : DerRoute("apps")
    data object Account : DerRoute("account")
    data object ChangePassword : DerRoute("account/change-password")
    data object AboutDer : DerRoute("account/about")
    data object NetworkStatus : DerRoute("ops/network")
    data object Dhis2Status : DerRoute("ops/dhis2")
    data object DerStorage : DerRoute("ops/storage")
    data object ScheduledEvents : DerRoute("ops/scheduled-events")
    data object SessionDetails : DerRoute("ops/session")
    data object Help : DerRoute("ops/help")
    data object WebApp : DerRoute("apps/web/{url}/{label}") {
        const val pattern = "apps/web/{url}/{label}"
        fun pathFor(url: String, label: String): String {
            val u = java.net.URLEncoder.encode(url, "UTF-8")
            val l = java.net.URLEncoder.encode(label, "UTF-8")
            return "apps/web/$u/$l"
        }
    }

    // Launcher tile destinations — paths match [LauncherTile.route].
    data object DataEntry : DerRoute("data-entry")
    data object DataEntryForm : DerRoute("data-entry/{id}") {
        const val pattern = "data-entry/{id}"
        fun pathFor(id: String) = "data-entry/$id"
    }
    data object Capture : DerRoute("capture")
    data object TrackerSearch : DerRoute("capture/tracker/{programId}") {
        const val pattern = "capture/tracker/{programId}"
        fun pathFor(programId: String) = "capture/tracker/$programId"
    }
    data object TrackerEnrol : DerRoute("capture/tracker/{programId}/enrol") {
        const val pattern = "capture/tracker/{programId}/enrol"
        fun pathFor(programId: String) = "capture/tracker/$programId/enrol"
    }
    data object TeiDetail : DerRoute("capture/tracker/{programId}/tei/{teiUid}") {
        const val pattern = "capture/tracker/{programId}/tei/{teiUid}"
        fun pathFor(programId: String, teiUid: String) =
            "capture/tracker/$programId/tei/$teiUid"
    }
    data object EventList : DerRoute("capture/event/{programId}") {
        const val pattern = "capture/event/{programId}"
        fun pathFor(programId: String) = "capture/event/$programId"
    }
    data object EventNew : DerRoute("capture/event/{programId}/new") {
        const val pattern = "capture/event/{programId}/new"
        fun pathFor(programId: String) = "capture/event/$programId/new"
    }
    data object EventEdit : DerRoute("capture/event/{programId}/edit/{eventUid}") {
        const val pattern = "capture/event/{programId}/edit/{eventUid}"
        fun pathFor(programId: String, eventUid: String) =
            "capture/event/$programId/edit/$eventUid"
    }
    data object Workflow : DerRoute("workflow")
    data object WorkflowRun : DerRoute("workflow/{runId}/{stepId}") {
        const val pattern = "workflow/{runId}/{stepId}"
        fun pathFor(runId: String, stepId: String) = "workflow/$runId/$stepId"
    }
    data object WorkflowContributions : DerRoute("workflow/{runId}/history") {
        const val pattern = "workflow/{runId}/history"
        fun pathFor(runId: String) = "workflow/$runId/history"
    }
    data object Dashboard : DerRoute("dashboard")
    data object Approvals : DerRoute("approvals")
    data object Peers : DerRoute("peers")
    data object Sync : DerRoute("sync")
    data object Devices : DerRoute("devices")
    data object Settings : DerRoute("settings")
    data object QrScan : DerRoute("settings/qr-scan")
    data object BarcodeScan : DerRoute("scan")
}
