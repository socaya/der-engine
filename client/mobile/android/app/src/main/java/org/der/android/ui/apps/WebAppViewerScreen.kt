package org.der.android.ui.apps

import android.graphics.Bitmap
import android.view.ViewGroup
import android.webkit.CookieManager
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.viewinterop.AndroidView
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import org.der.android.design.DerLoadingState
import org.der.android.design.DerSubScreenScaffold

/**
 * Compose WebView viewer for DER-hosted DHIS2 custom apps.
 * Stamps the current `DER_SESSION` cookie before loading and shows a
 * sleek linear progress bar + reload action.
 */
@Composable
fun WebAppViewerScreen(
    relativeUrl: String,
    label: String,
    onBack: () -> Unit,
    viewModel: WebAppViewerViewModel = hiltViewModel(),
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    var webView: WebView? by remember { mutableStateOf(null) }
    var pageLoading by remember { mutableStateOf(true) }

    LaunchedEffect(relativeUrl) { viewModel.resolve(relativeUrl) }

    DerSubScreenScaffold(
        title = label,
        subtitle = "Edge web app",
        onBack = onBack,
        actions = {
            IconButton(onClick = { webView?.reload() }, enabled = webView != null) {
                Icon(Icons.Outlined.Refresh, contentDescription = "Reload page")
            }
        },
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding),
        ) {
            if (pageLoading && state.resolvedUrl != null) {
                LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
            }
            Box(modifier = Modifier.fillMaxSize()) {
                val url = state.resolvedUrl
                if (url == null) {
                    DerLoadingState(
                        message = "Preparing app session…",
                        modifier = Modifier.fillMaxSize(),
                    )
                    return@Box
                }
                LaunchedEffect(url, state.sessionCookie) {
                    val cm = CookieManager.getInstance()
                    cm.setAcceptCookie(true)
                    state.sessionCookie?.let { cookie ->
                        cm.setCookie(state.origin ?: url, cookie)
                    }
                    cm.flush()
                }
                AndroidView(
                    modifier = Modifier.fillMaxSize(),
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
                            webViewClient = object : WebViewClient() {
                                override fun onPageStarted(
                                    view: WebView?,
                                    url: String?,
                                    favicon: Bitmap?,
                                ) {
                                    pageLoading = true
                                }

                                override fun onPageFinished(view: WebView?, url: String?) {
                                    pageLoading = false
                                }
                            }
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
}
