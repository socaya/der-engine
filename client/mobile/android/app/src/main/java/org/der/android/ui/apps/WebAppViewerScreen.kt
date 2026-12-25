package org.der.android.ui.apps

import android.view.ViewGroup
import android.webkit.CookieManager
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.ArrowBack
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.viewinterop.AndroidView
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle

/**
 * Compose WebView viewer for DHIS2 custom apps + any other
 * DER-hosted web URL. Resolves the target URL against the bound
 * DER server, stamps the current `DER_SESSION` cookie into the
 * system WebView CookieManager so the embedded app loads already
 * authenticated, and renders the page in a lightweight scaffold
 * with a Back button.
 *
 * Only talks to the bound DER origin -- the Android client is
 * never a direct DHIS2 client; even "DHIS2 apps" are DER-hosted.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun WebAppViewerScreen(
    relativeUrl: String,
    label: String,
    onBack: () -> Unit,
    viewModel: WebAppViewerViewModel = hiltViewModel(),
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    LaunchedEffect(relativeUrl) { viewModel.resolve(relativeUrl) }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(label) },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.Outlined.ArrowBack, contentDescription = "Back")
                    }
                },
            )
        },
    ) { padding ->
        Box(modifier = Modifier.fillMaxSize()) {
            val url = state.resolvedUrl
            if (url == null) {
                Box(
                    modifier = Modifier.fillMaxSize(),
                    contentAlignment = Alignment.Center,
                ) { CircularProgressIndicator() }
                return@Box
            }
            // Stamp the DER_SESSION cookie BEFORE loadUrl so the
            // first request already carries auth. The WebView uses
            // the system-level CookieManager, so we don't have to
            // pump cookies via WebViewClient interception.
            val context = LocalContext.current
            var webView: WebView? by remember { mutableStateOf(null) }
            LaunchedEffect(url, state.sessionCookie) {
                val cm = CookieManager.getInstance()
                cm.setAcceptCookie(true)
                state.sessionCookie?.let { cookie ->
                    cm.setCookie(state.origin ?: url, cookie)
                }
                cm.flush()
            }
            AndroidView(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(padding),
                factory = { ctx ->
                    WebView(ctx).apply {
                        layoutParams = ViewGroup.LayoutParams(
                            ViewGroup.LayoutParams.MATCH_PARENT,
                            ViewGroup.LayoutParams.MATCH_PARENT,
                        )
                        settings.javaScriptEnabled = true
                        settings.domStorageEnabled = true
                        settings.databaseEnabled = true
                        settings.loadWithOverviewMode = true
                        settings.useWideViewPort = true
                        webViewClient = WebViewClient()
                        CookieManager.getInstance().setAcceptThirdPartyCookies(this, true)
                        webView = this
                        loadUrl(url)
                    }
                },
                update = { view ->
                    if (view.url != url) view.loadUrl(url)
                },
            )
        }
    }
}
