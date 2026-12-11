package com.example.ui.components

import android.annotation.SuppressLint
import android.graphics.Bitmap
import android.os.Handler
import android.os.Looper
import android.view.ViewGroup
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.ArrowForward
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.BookmarkAdd
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Public
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import com.example.R
import com.example.domain.WebBrowserAndScraperEngine
import com.example.os.BrowserSessionState
import com.example.os.LumenBrowserController
import com.example.os.LumenBrowserHost
import com.example.ui.theme.LocalLumenColors
import com.example.ui.theme.LumenCoral
import com.example.ui.theme.LumenCyan
import kotlinx.coroutines.launch

@SuppressLint("SetJavaScriptEnabled")
@Composable
fun LumenWebBrowserSheet(
    controller: LumenBrowserController,
    state: BrowserSessionState,
    onScrapeToDocs: (String) -> Unit,
    onAskLunaAboutPage: (String, String) -> Unit,
    onClose: () -> Unit,
    modifier: Modifier = Modifier
) {
    if (!state.isOpen) return

    val ext = LocalLumenColors.current
    val context = LocalContext.current
    val mainHandler = remember { Handler(Looper.getMainLooper()) }
    val scope = rememberCoroutineScope()
    var addressText by remember { mutableStateOf(state.currentUrl) }

    LaunchedEffect(state.currentUrl) {
        if (state.currentUrl.isNotBlank() && state.currentUrl != addressText) {
            addressText = state.currentUrl
        }
    }

    val webView = remember(context) {
        WebView(context).apply {
            layoutParams = ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
            settings.apply {
                javaScriptEnabled = true
                domStorageEnabled = true
                allowFileAccess = false
                allowContentAccess = false
                @Suppress("DEPRECATION")
                allowFileAccessFromFileURLs = false
                @Suppress("DEPRECATION")
                allowUniversalAccessFromFileURLs = false
                mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
                setSupportMultipleWindows(false)
                builtInZoomControls = true
                displayZoomControls = false
                loadWithOverviewMode = true
                useWideViewPort = true
            }
            webViewClient = object : WebViewClient() {
                override fun shouldOverrideUrlLoading(
                    view: WebView?,
                    request: WebResourceRequest?
                ): Boolean {
                    val target = request?.url?.toString().orEmpty()
                    val check = WebBrowserAndScraperEngine.validateUrlSyntax(target)
                    if (check.isFailure) {
                        controller.updateFromWebView(
                            errorMessage = check.exceptionOrNull()?.message ?: "Blocked unsafe navigation target"
                        )
                        return true
                    }
                    return false
                }

                override fun onPageStarted(view: WebView?, url: String?, favicon: Bitmap?) {
                    controller.updateFromWebView(
                        url = url,
                        isLoading = true,
                        progress = 12,
                        canGoBack = view?.canGoBack() == true,
                        canGoForward = view?.canGoForward() == true,
                        errorMessage = null
                    )
                }

                override fun onPageFinished(view: WebView?, url: String?) {
                    controller.updateFromWebView(
                        url = url,
                        title = view?.title,
                        isLoading = false,
                        progress = 100,
                        canGoBack = view?.canGoBack() == true,
                        canGoForward = view?.canGoForward() == true
                    )
                }

                override fun onReceivedError(
                    view: WebView?,
                    request: WebResourceRequest?,
                    error: WebResourceError?
                ) {
                    if (request?.isForMainFrame == true) {
                        controller.updateFromWebView(
                            isLoading = false,
                            errorMessage = error?.description?.toString() ?: "Failed to load page"
                        )
                    }
                }
            }
            webChromeClient = object : WebChromeClient() {
                override fun onProgressChanged(view: WebView?, newProgress: Int) {
                    controller.updateFromWebView(
                        progress = newProgress,
                        title = view?.title,
                        isLoading = newProgress < 100,
                        canGoBack = view?.canGoBack() == true,
                        canGoForward = view?.canGoForward() == true
                    )
                }
            }
        }
    }

    DisposableEffect(webView, controller) {
        val browserHost = object : LumenBrowserHost {
            override fun loadUrl(url: String) {
                mainHandler.post {
                    val normalized = WebBrowserAndScraperEngine.normalizeBrowserInputUrl(url)
                    val check = WebBrowserAndScraperEngine.validateUrlSyntax(normalized)
                    if (check.isSuccess) {
                        webView.loadUrl(normalized)
                    } else {
                        controller.updateFromWebView(errorMessage = check.exceptionOrNull()?.message ?: "Blocked unsafe URL")
                    }
                }
            }

            override fun goBack(): Boolean {
                val can = webView.canGoBack()
                if (can) mainHandler.post { webView.goBack() }
                return can
            }

            override fun goForward(): Boolean {
                val can = webView.canGoForward()
                if (can) mainHandler.post { webView.goForward() }
                return can
            }

            override fun reload() {
                mainHandler.post { webView.reload() }
            }

            override fun scrollBy(dyPx: Int) {
                mainHandler.post { webView.scrollBy(0, dyPx) }
            }

            override fun evaluateScript(script: String, onResult: (String?) -> Unit) {
                mainHandler.post {
                    webView.evaluateJavascript(script) { value ->
                        onResult(value)
                    }
                }
            }
        }
        controller.attachHost(browserHost)
        val initial = state.currentUrl
        if (initial.isNotBlank() && webView.url.isNullOrBlank()) {
            browserHost.loadUrl(initial)
        }
        onDispose {
            controller.detachHost(browserHost)
            runCatching {
                webView.stopLoading()
                webView.destroy()
            }
        }
    }

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.scrim.copy(alpha = 0.56f))
            .statusBarsPadding()
            .navigationBarsPadding()
            .padding(10.dp)
            .testTag("web_browser_sheet")
    ) {
        Surface(
            shape = RoundedCornerShape(24.dp),
            color = ext.glassSurfaceStrong,
            border = BorderStroke(1.dp, LumenCyan.copy(alpha = 0.42f)),
            modifier = Modifier.fillMaxSize()
        ) {
            Column(modifier = Modifier.fillMaxSize()) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Public,
                        contentDescription = null,
                        tint = LumenCyan,
                        modifier = Modifier.size(20.dp)
                    )
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = state.pageTitle.ifBlank { stringResource(R.string.browser_title) },
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Text(
                            text = state.currentUrl,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    OutlinedButton(
                        onClick = { onScrapeToDocs(state.currentUrl) },
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                        modifier = Modifier
                            .heightIn(min = 48.dp)
                            .testTag("browser_scrape_btn")
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.BookmarkAdd,
                            contentDescription = stringResource(R.string.browser_scrape_action),
                            modifier = Modifier.size(16.dp)
                        )
                        Spacer(Modifier.width(4.dp))
                        Text(
                            text = stringResource(R.string.browser_scrape_action),
                            style = MaterialTheme.typography.labelSmall
                        )
                    }
                    OutlinedButton(
                        onClick = {
                            scope.launch {
                                val dom = controller.extractDom()["dom_text"] as? String ?: state.lastDomText
                                onAskLunaAboutPage(state.currentUrl, dom)
                            }
                        },
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                        modifier = Modifier
                            .heightIn(min = 48.dp)
                            .testTag("browser_ask_luna_btn")
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.AutoAwesome,
                            contentDescription = "Ask Luna",
                            modifier = Modifier.size(16.dp)
                        )
                        Spacer(Modifier.width(4.dp))
                        Text(
                            text = "Ask Luna",
                            style = MaterialTheme.typography.labelSmall
                        )
                    }
                    IconButton(
                        onClick = onClose,
                        modifier = Modifier
                            .size(48.dp)
                            .testTag("browser_close_btn")
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Close,
                            contentDescription = stringResource(R.string.browser_close_cd)
                        )
                    }
                }

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 10.dp, vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    IconButton(
                        onClick = { scope.launch { controller.control("back") } },
                        enabled = state.canGoBack,
                        modifier = Modifier
                            .size(48.dp)
                            .testTag("browser_back_btn")
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                            contentDescription = stringResource(R.string.browser_back_cd)
                        )
                    }
                    IconButton(
                        onClick = { scope.launch { controller.control("forward") } },
                        enabled = state.canGoForward,
                        modifier = Modifier
                            .size(48.dp)
                            .testTag("browser_forward_btn")
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Rounded.ArrowForward,
                            contentDescription = stringResource(R.string.browser_forward_cd)
                        )
                    }
                    IconButton(
                        onClick = {
                            if (state.isLoading) {
                                webView.stopLoading()
                            } else {
                                scope.launch { controller.control("reload") }
                            }
                        },
                        modifier = Modifier
                            .size(48.dp)
                            .testTag("browser_reload_btn")
                    ) {
                        Icon(
                            imageVector = if (state.isLoading) Icons.Rounded.Stop else Icons.Rounded.Refresh,
                            contentDescription = stringResource(
                                if (state.isLoading) R.string.browser_stop_cd else R.string.browser_reload_cd
                            )
                        )
                    }
                    OutlinedTextField(
                        value = addressText,
                        onValueChange = { addressText = it },
                        placeholder = { Text(stringResource(R.string.browser_url_hint), style = MaterialTheme.typography.bodySmall) },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Go),
                        keyboardActions = KeyboardActions(
                            onGo = {
                                val normalized = WebBrowserAndScraperEngine.normalizeBrowserInputUrl(addressText)
                                controller.openUrl(normalized)
                            }
                        ),
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier
                            .weight(1f)
                            .testTag("browser_url_input")
                    )
                    Button(
                        onClick = {
                            val normalized = WebBrowserAndScraperEngine.normalizeBrowserInputUrl(addressText)
                            controller.openUrl(normalized)
                        },
                        contentPadding = PaddingValues(horizontal = 12.dp),
                        modifier = Modifier
                            .heightIn(min = 48.dp)
                            .testTag("browser_go_btn")
                    ) {
                        Text(stringResource(R.string.browser_go), style = MaterialTheme.typography.labelMedium)
                    }
                }

                if (state.isLoading) {
                    LinearProgressIndicator(
                        progress = { (state.progress / 100f).coerceIn(0.05f, 1f) },
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(3.dp),
                        color = LumenCyan
                    )
                }

                state.errorMessage?.takeIf { it.isNotBlank() }?.let { err ->
                    Surface(
                        color = LumenCoral.copy(alpha = 0.14f),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(
                            text = err,
                            color = LumenCoral,
                            style = MaterialTheme.typography.labelSmall,
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp)
                        )
                    }
                }

                AndroidView(
                    factory = { webView },
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f)
                )
            }
        }
    }
}
