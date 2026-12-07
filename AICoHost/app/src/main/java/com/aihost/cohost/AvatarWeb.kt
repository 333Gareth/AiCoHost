package com.aihost.cohost

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Color
import android.os.Handler
import android.os.Looper
import android.webkit.JavascriptInterface
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.viewinterop.AndroidView
import androidx.webkit.WebViewAssetLoader
import java.io.File

class AvatarBridge {
    @JavascriptInterface fun ready() { Handler(Looper.getMainLooper()).post { Avatar.applyAll() } }
    @JavascriptInterface fun log(s: String) { HostState.log("Avatar: $s") }
}

@Composable
fun AvatarWeb(modifier: Modifier) {
    val bg by HostState.background.collectAsState()
    val sz by HostState.safeZone.collectAsState()
    LaunchedEffect(bg) { Avatar.background(bg) }
    LaunchedEffect(sz) { Avatar.safeZone(sz) }
    AndroidView(modifier = modifier, factory = { c -> createWebView(c) }, onRelease = { Avatar.web = null; it.destroy() })
}

@SuppressLint("SetJavaScriptEnabled")
private fun createWebView(c: Context): WebView {
    val custom = File(c.filesDir, "custom").apply { mkdirs() }
    val loader = WebViewAssetLoader.Builder().setDomain("appassets.androidplatform.net")
        .addPathHandler("/assets/", WebViewAssetLoader.AssetsPathHandler(c))
        .addPathHandler("/custom/", WebViewAssetLoader.InternalStoragePathHandler(c, custom))
        .build()
    return WebView(c).apply {
        setBackgroundColor(Color.TRANSPARENT)
        settings.javaScriptEnabled = true
        settings.domStorageEnabled = true
        settings.mediaPlaybackRequiresUserGesture = false
        settings.allowFileAccess = false
        settings.allowContentAccess = false
        addJavascriptInterface(AvatarBridge(), "AndroidBridge")
        webViewClient = object : WebViewClient() {
            override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse? {
                val path = request.url.path ?: ""
                if (path.startsWith("/assets/") && path.endsWith(".js")) {
                    // guarantee a JS MIME type so ES modules always load
                    return try { WebResourceResponse("text/javascript", "utf-8", c.assets.open(path.removePrefix("/assets/"))) } catch (e: Exception) { null }
                }
                return loader.shouldInterceptRequest(request.url)
            }
        }
        Avatar.web = this
        loadUrl("https://appassets.androidplatform.net/assets/web/index.html")
    }
}
