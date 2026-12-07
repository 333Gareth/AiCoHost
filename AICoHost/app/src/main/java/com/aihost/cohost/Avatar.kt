package com.aihost.cohost

import android.webkit.WebView
import org.json.JSONObject

/** Kotlin → JavaScript bridge to the WebView avatar renderer. */
object Avatar {
    @Volatile var web: WebView? = null
    const val BASE = "https://appassets.androidplatform.net"

    fun js(code: String) {
        val w = web ?: return
        w.post { w.evaluateJavascript(code, null) }
    }
    fun mouth(level: Float, zcr: Float) = js("window.host&&host.mouth($level,$zcr)")
    fun emotion(tag: String) = js("window.host&&host.emotion(${JSONObject.quote(tag)})")
    fun listening(on: Boolean) = js("window.host&&host.listening($on)")
    fun guestLevel(l: Float) = js("window.host&&host.guestLevel($l)")
    fun background(n: String) = js("window.host&&host.background(${JSONObject.quote(n)})")
    fun safeZone(on: Boolean) = js("window.host&&host.safeZone($on)")
    fun resetCam() = js("window.host&&host.resetCam()")

    fun loadFromSettings() {
        val a = Host.settings.avatar
        val url = when {
            a.startsWith("asset:") -> "$BASE/assets/${a.removePrefix("asset:")}"
            a.startsWith("custom:") -> "$BASE/custom/${a.removePrefix("custom:")}"
            else -> "$BASE/assets/avatars/AvatarSample_A.vrm"
        }
        js("window.host&&host.loadModel(${JSONObject.quote(url)})")
    }

    fun applyAll() {
        loadFromSettings()
        background(HostState.background.value)
        safeZone(HostState.safeZone.value)
    }
}
