package com.aihost.cohost

import android.accessibilityservice.AccessibilityService
import android.graphics.Rect
import android.os.SystemClock
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo

/** Reads TikTok LIVE on-screen text on-device. No network, no screen capture, scoped to TikTok packages. */
class TikTokLiveAccessibilityService : AccessibilityService() {
    private var last = 0L

    private fun isTikTok(p: String?) = p != null && (p.contains("musically") || p.contains("ugc.trill") || p.contains("tiktok"))

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if (event == null || !HostState.live.value) return
        if (!isTikTok(event.packageName?.toString())) return
        val now = SystemClock.uptimeMillis()
        if (now - last < 500) return
        last = now
        try {
            val root = windows.mapNotNull { it.root }.firstOrNull { isTikTok(it.packageName?.toString()) }
                ?: rootInActiveWindow?.takeIf { isTikTok(it.packageName?.toString()) }
                ?: return
            val bounds = Rect(); root.getBoundsInScreen(bounds)
            val nodes = ArrayList<TextNode>()
            collect(root, nodes, 0)
            if (nodes.isNotEmpty()) ScreenParser.process(nodes, bounds.top, bounds.bottom)
        } catch (e: Exception) {
            HostState.log("A11y read error: ${e.message}")
        }
    }

    private fun collect(n: AccessibilityNodeInfo?, out: MutableList<TextNode>, depth: Int) {
        if (n == null || depth > 40 || out.size > 600) return
        val t = n.text?.toString()
        if (!t.isNullOrBlank()) {
            val r = Rect(); n.getBoundsInScreen(r)
            out += TextNode(t, r.left, r.top, r.bottom)
        }
        for (i in 0 until n.childCount) collect(n.getChild(i), out, depth + 1)
    }

    override fun onInterrupt() {}
}
