package com.aihost.cohost

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.drawable.GradientDrawable
import android.os.IBinder
import android.provider.Settings
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.app.ServiceCompat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

/** Foreground (microphone) service: runs the ear + the draggable floating host pill. */
class LiveService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private val ear = EarEngine()
    private var pill: View? = null
    private lateinit var wm: WindowManager

    override fun onBind(i: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val nm = getSystemService(NOTIFICATION_SERVICE) as NotificationManager
        nm.createNotificationChannel(NotificationChannel("live", "Live host", NotificationManager.IMPORTANCE_LOW))
        val n = Notification.Builder(this, "live")
            .setSmallIcon(R.drawable.ic_launcher)
            .setContentTitle("AI Co-Host is live")
            .setContentText("Listening for your panel guests")
            .setOngoing(true).build()
        try {
            ServiceCompat.startForeground(this, 1, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE)
        } catch (e: Exception) {
            HostState.log("Cannot start mic service: ${e.message}")
            HostState.live.value = false
            stopSelf(); return START_NOT_STICKY
        }
        HostState.live.value = true
        ear.start()
        addPill()
        return START_NOT_STICKY
    }

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    private fun addPill() {
        if (pill != null) return
        if (!Settings.canDrawOverlays(this)) { HostState.log("Overlay permission missing: floating pill not shown"); return }
        wm = getSystemService(WINDOW_SERVICE) as WindowManager
        val lp = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT, WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT
        ).apply { gravity = Gravity.TOP or Gravity.START; x = dp(12); y = dp(140) }

        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            background = GradientDrawable().apply { cornerRadius = dp(26).toFloat(); setColor(0xE6101018.toInt()) }
            setPadding(dp(6), dp(4), dp(6), dp(4))
        }
        fun label(text: String, click: (() -> Unit)?) = TextView(this).apply {
            this.text = text; setTextColor(Color.WHITE); textSize = 12f; gravity = Gravity.CENTER
            setPadding(dp(9), dp(8), dp(9), dp(8))
            if (click != null) setOnClickListener { click() }
        }
        val grip = label("⋮⋮", null)
        var sx = 0; var sy = 0; var tx = 0f; var ty = 0f
        grip.setOnTouchListener { _, e ->
            when (e.action) {
                MotionEvent.ACTION_DOWN -> { sx = lp.x; sy = lp.y; tx = e.rawX; ty = e.rawY }
                MotionEvent.ACTION_MOVE -> {
                    lp.x = sx + (e.rawX - tx).toInt(); lp.y = sy + (e.rawY - ty).toInt()
                    runCatching { wm.updateViewLayout(row, lp) }
                }
            }
            true
        }
        val mic = label("🎤 Mute") { HostState.micMuted.value = !HostState.micMuted.value }
        val hype = label("🔥 Hype") { Brain.hypeOrLaugh() }
        val skip = label("⏭ Skip") { Brain.skip() }
        val stop = label("⏹ Stop") { HostState.live.value = false; stopSelf() }
        listOf(grip, mic, hype, skip, stop).forEach { row.addView(it) }
        scope.launch { HostState.micMuted.collect { mic.text = if (it) "🔇 Unmute" else "🎤 Mute" } }
        try { wm.addView(row, lp); pill = row } catch (e: Exception) { HostState.log("Pill failed: ${e.message}") }
    }

    override fun onDestroy() {
        HostState.live.value = false
        ear.stop()
        pill?.let { p -> runCatching { wm.removeView(p) } }
        pill = null
        Brain.skip()
        scope.cancel()
        super.onDestroy()
    }
}
