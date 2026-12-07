@file:OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)

package com.aihost.cohost

import android.Manifest
import android.accessibilityservice.AccessibilityServiceInfo
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.PowerManager
import android.provider.Settings as AndroidSettings
import android.view.WindowManager
import android.view.accessibility.AccessibilityManager
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import java.io.File

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        setContent { MaterialTheme(colorScheme = darkColorScheme()) { App() } }
    }
    override fun onResume() { super.onResume(); HostState.resumeTick.value++ }
}

// ---------- permission helpers ----------
fun micGranted(c: Context) = ContextCompat.checkSelfPermission(c, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
fun overlayGranted(c: Context) = AndroidSettings.canDrawOverlays(c)
fun batteryOk(c: Context) = (c.getSystemService(Context.POWER_SERVICE) as PowerManager).isIgnoringBatteryOptimizations(c.packageName)
fun a11yEnabled(c: Context): Boolean {
    val am = c.getSystemService(Context.ACCESSIBILITY_SERVICE) as AccessibilityManager
    return am.getEnabledAccessibilityServiceList(AccessibilityServiceInfo.FEEDBACK_ALL_MASK)
        .any { it.resolveInfo.serviceInfo.packageName == c.packageName }
}
fun openSettings(c: Context, i: Intent) {
    try { c.startActivity(i) } catch (e: Exception) { Toast.makeText(c, "Can't open that settings screen on this device", Toast.LENGTH_LONG).show() }
}
fun pkgUri(c: Context): Uri = Uri.parse("package:${c.packageName}")

fun goLive(c: Context) {
    if (!micGranted(c)) { Toast.makeText(c, "Grant the microphone permission first (Setup tab)", Toast.LENGTH_LONG).show(); return }
    Brain.clearAll()
    ContextCompat.startForegroundService(c, Intent(c, LiveService::class.java))
}
fun stopLive(c: Context) { c.stopService(Intent(c, LiveService::class.java)); HostState.live.value = false }

// ---------- root ----------
@Composable
fun App() {
    val ctx = LocalContext.current
    val view = LocalView.current
    val live by HostState.live.collectAsState()
    var onboarded by remember { mutableStateOf(Host.settings.onboarded) }
    var panelOpen by remember { mutableStateOf(true) }

    LaunchedEffect(live) {
        val w = (ctx as ComponentActivity).window
        val c = WindowCompat.getInsetsController(w, view)
        if (live) c.hide(WindowInsetsCompat.Type.systemBars()) else c.show(WindowInsetsCompat.Type.systemBars())
    }
    BackHandler(enabled = live) { stopLive(ctx) }

    Box(Modifier.fillMaxSize().background(Color.Black)) {
        AvatarWeb(Modifier.fillMaxSize())
        when {
            !onboarded -> Onboarding { Host.settings.onboarded = true; onboarded = true }
            live -> {}
            panelOpen -> ControlPanel(onClose = { panelOpen = false }, onRedo = { onboarded = false })
            else -> Button(
                onClick = { panelOpen = true },
                modifier = Modifier.align(Alignment.TopStart).statusBarsPadding().padding(8.dp)
            ) { Text("☰ Menu") }
        }
    }
}

// ---------- onboarding ----------
@Composable
fun Onboarding(onDone: () -> Unit) {
    val ctx = LocalContext.current
    val tick by HostState.resumeTick.collectAsState()
    var bump by remember { mutableIntStateOf(0) }
    val permLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { bump++ }
    val mic = remember(tick, bump) { micGranted(ctx) }
    val overlay = remember(tick, bump) { overlayGranted(ctx) }
    val a11y = remember(tick, bump) { a11yEnabled(ctx) }
    val battery = remember(tick, bump) { batteryOk(ctx) }

    Column(
        Modifier.fillMaxSize().background(Color(0xFF14121F)).statusBarsPadding().navigationBarsPadding()
            .verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Text("Quick setup · about 1 minute", fontSize = 22.sp, color = Color.White)
        Text("Tap each card, allow it, and come back. Everything stays on your phone.", color = Color.LightGray, fontSize = 13.sp)
        PermCard("1 · Microphone", "Lets your co-host hear panel guests (echo-safe, with barge-in).", mic, "Allow microphone") {
            val p = if (Build.VERSION.SDK_INT >= 33) arrayOf(Manifest.permission.RECORD_AUDIO, Manifest.permission.POST_NOTIFICATIONS)
            else arrayOf(Manifest.permission.RECORD_AUDIO)
            permLauncher.launch(p)
        }
        PermCard("2 · Display over other apps", "Shows the floating host pill (Mute · Hype · Skip · Stop) on top of TikTok.", overlay, "Open overlay settings") {
            openSettings(ctx, Intent(AndroidSettings.ACTION_MANAGE_OVERLAY_PERMISSION, pkgUri(ctx)))
        }
        PermCard("3 · Accessibility (TikTok reader)", "Reads gifts and comments from TikTok LIVE on-device. Android 13+: if the toggle is greyed out, first open App info → ⋮ menu → \"Allow restricted settings\".", a11y, "Open accessibility settings") {
            openSettings(ctx, Intent(AndroidSettings.ACTION_ACCESSIBILITY_SETTINGS))
        }
        OutlinedButton(onClick = { openSettings(ctx, Intent(AndroidSettings.ACTION_APPLICATION_DETAILS_SETTINGS, pkgUri(ctx))) }) { Text("Open App info (restricted settings)") }
        PermCard("4 · Battery optimisation off", "Keeps the host alive during long streams.", battery, "Exempt from battery limits") {
            openSettings(ctx, Intent(AndroidSettings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, pkgUri(ctx)))
        }
        Button(onClick = onDone, modifier = Modifier.fillMaxWidth()) { Text("Continue to studio") }
    }
}

@Composable
fun PermCard(title: String, desc: String, done: Boolean, btn: String, onClick: () -> Unit) {
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text((if (done) "✔ " else "") + title, fontSize = 16.sp, color = if (done) Color(0xFF6BE675) else Color.White)
            Text(desc, fontSize = 12.sp, color = Color.LightGray)
            if (!done) Button(onClick = onClick) { Text(btn) }
        }
    }
}

// ---------- control panel ----------
@Composable
fun ControlPanel(onClose: () -> Unit, onRedo: () -> Unit) {
    val ctx = LocalContext.current
    var tab by remember { mutableIntStateOf(0) }
    Box(Modifier.fillMaxSize()) {
        Surface(
            modifier = Modifier.align(Alignment.BottomCenter).fillMaxWidth().heightIn(max = 430.dp),
            color = Color(0xEE101018), shape = RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp)
        ) {
            Column(Modifier.navigationBarsPadding().padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    listOf("Test", "AI", "Avatar", "Setup").forEachIndexed { i, n ->
                        FilterChip(selected = tab == i, onClick = { tab = i }, label = { Text(n) })
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(onClick = { goLive(ctx) }, modifier = Modifier.weight(1f),
                        colors = ButtonDefaults.buttonColors(containerColor = Color(0xFFE5254E))) { Text("● GO LIVE") }
                    OutlinedButton(onClick = onClose) { Text("Hide") }
                }
                Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    when (tab) {
                        0 -> TestTab()
                        1 -> AiTab()
                        2 -> AvatarTab()
                        else -> SetupTab(onRedo)
                    }
                }
            }
        }
    }
}

@Composable
fun TestTab() {
    val log by HostState.log.collectAsState()
    val muted by HostState.micMuted.collectAsState()
    val speaking by HostState.speaking.collectAsState()
    Text("Fake-stream sandbox — works offline, no keys needed", fontSize = 12.sp, color = Color.LightGray)
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Button(onClick = { Brain.simGuest() }) { Text("Simulate Guest Question") }
        Button(onClick = { Brain.simFastChat() }) { Text("Simulate Fast Chat") }
        Button(onClick = { Brain.simRose() }) { Text("Send Test Rose") }
        Button(onClick = { Brain.simLion() }) { Text("Send Test Lion x5") }
        Button(onClick = { Brain.simBarge() }) { Text("Test Barge-In Interrupt") }
        OutlinedButton(onClick = { Brain.hypeOrLaugh() }) { Text("Hype / Laugh") }
        OutlinedButton(onClick = { Brain.skip() }) { Text("Skip speech") }
    }
    Row(verticalAlignment = Alignment.CenterVertically) {
        Switch(checked = muted, onCheckedChange = { HostState.micMuted.value = it })
        Text("  Mic muted", fontSize = 13.sp)
        Text(if (speaking) "   🔊 speaking" else "", fontSize = 13.sp, color = Color(0xFF6BE675))
    }
    log.takeLast(6).forEach { Text(it, fontSize = 11.sp, color = Color.Gray) }
}

@Composable
fun Field(label: String, init: String, secret: Boolean = false, onChange: (String) -> Unit) {
    var v by remember { mutableStateOf(init) }
    OutlinedTextField(
        value = v, onValueChange = { v = it; onChange(it) }, label = { Text(label) }, singleLine = true,
        modifier = Modifier.fillMaxWidth(),
        visualTransformation = if (secret) PasswordVisualTransformation() else VisualTransformation.None
    )
}

@Composable
fun AiTab() {
    val s = Host.settings
    var mode by remember { mutableStateOf(s.mode) }
    var rate by remember { mutableStateOf(s.rate) }
    var pitch by remember { mutableStateOf(s.pitch) }
    Text("AI brain", fontSize = 14.sp)
    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        listOf("cloud" to "Cloud (rotate)", "ollama" to "Ollama only", "offline" to "Offline lines").forEach { (k, n) ->
            FilterChip(selected = mode == k, onClick = { mode = k; s.mode = k }, label = { Text(n, fontSize = 12.sp) })
        }
    }
    Field("Host name", s.hostName) { s.hostName = it }
    Field("Persona", s.persona) { s.persona = it }
    Text("Free keys (no card): aistudio.google.com · console.groq.com · openrouter.ai", fontSize = 11.sp, color = Color.Gray)
    Field("Gemini API key", s.geminiKey, true) { s.geminiKey = it.trim() }
    Field("Groq API key", s.groqKey, true) { s.groqKey = it.trim() }
    Field("OpenRouter API key", s.openRouterKey, true) { s.openRouterKey = it.trim() }
    Field("Gemini model", s.geminiModel) { s.geminiModel = it.trim() }
    Field("Groq model", s.groqModel) { s.groqModel = it.trim() }
    Field("OpenRouter model (:free)", s.openRouterModel) { s.openRouterModel = it.trim() }
    Text("Local unlimited mode: run Ollama on your PC (OLLAMA_HOST=0.0.0.0) and enter http://PC-IP:11434", fontSize = 11.sp, color = Color.Gray)
    Field("Ollama URL", s.ollamaUrl) { s.ollamaUrl = it.trim() }
    Field("Ollama model", s.ollamaModel) { s.ollamaModel = it.trim() }
    Text("Voice speed ${"%.2f".format(rate)}", fontSize = 12.sp)
    Slider(value = rate, onValueChange = { rate = it; s.rate = it }, valueRange = 0.6f..1.6f)
    Text("Voice pitch ${"%.2f".format(pitch)}", fontSize = 12.sp)
    Slider(value = pitch, onValueChange = { pitch = it; s.pitch = it }, valueRange = 0.6f..1.5f)
}

@Composable
fun AvatarTab() {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val s = Host.settings
    val bg by HostState.background.collectAsState()
    val safe by HostState.safeZone.collectAsState()
    var av by remember { mutableStateOf(s.avatar) }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) scope.launch(Dispatchers.IO) {
            try {
                val dir = File(ctx.filesDir, "custom").apply { mkdirs() }
                dir.listFiles()?.forEach { it.delete() }
                val out = File(dir, "avatar_${System.currentTimeMillis()}.glb")
                ctx.contentResolver.openInputStream(uri)?.use { i -> out.outputStream().use { i.copyTo(it) } }
                s.avatar = "custom:${out.name}"; av = s.avatar
                Avatar.loadFromSettings()
            } catch (e: Exception) { HostState.log("Custom avatar failed: ${e.message}") }
        }
    }
    Text("Avatar (pinch to zoom, drag to reposition on the stage)", fontSize = 12.sp, color = Color.LightGray)
    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        listOf("asset:avatars/AvatarSample_A.vrm" to "Avatar A", "asset:avatars/AvatarSample_B.vrm" to "Avatar B").forEach { (k, n) ->
            FilterChip(selected = av == k, onClick = { av = k; s.avatar = k; Avatar.loadFromSettings() }, label = { Text(n) })
        }
        OutlinedButton(onClick = { picker.launch(arrayOf("*/*")) }) { Text("Load .glb/.vrm") }
    }
    Text("Background", fontSize = 12.sp, color = Color.LightGray)
    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        listOf("studio" to "Blurred studio", "room" to "Cozy room", "#000000" to "Black", "#0b1d3a" to "Navy", "#ff3b6b" to "Pink", "green" to "Green screen").forEach { (k, n) ->
            FilterChip(selected = bg == k, onClick = { HostState.background.value = k }, label = { Text(n, fontSize = 12.sp) })
        }
    }
    Row(verticalAlignment = Alignment.CenterVertically) {
        Switch(checked = safe, onCheckedChange = { HostState.safeZone.value = it })
        Text("  TikTok Live safe-zone overlay", fontSize = 13.sp)
    }
    OutlinedButton(onClick = { Avatar.resetCam() }) { Text("Reset camera") }
}

@Composable
fun SetupTab(onRedo: () -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val vosk by HostState.voskState.collectAsState()
    val tick by HostState.resumeTick.collectAsState()
    var barge by remember { mutableStateOf(Host.settings.barge) }
    val a11y = remember(tick) { a11yEnabled(ctx) }
    Text(vosk, fontSize = 13.sp)
    Button(onClick = { scope.launch { Vosk.download() } }) { Text("Download free speech model (~40 MB)") }
    Text("Barge-in loudness ${"%.3f".format(barge)} (raise if the avatar interrupts itself)", fontSize = 12.sp)
    Slider(value = barge, onValueChange = { barge = it; Host.settings.barge = it }, valueRange = 0.02f..0.2f)
    Text(if (a11y) "✔ TikTok reader (accessibility) is ON" else "TikTok reader is OFF", fontSize = 13.sp,
        color = if (a11y) Color(0xFF6BE675) else Color(0xFFFFB74D))
    OutlinedButton(onClick = onRedo) { Text("Run permission setup again") }
    Text("Tip: keep the avatar visible (split-screen with TikTok, or share this app's screen into the Live). Headphones give the best echo-free hearing.", fontSize = 11.sp, color = Color.Gray)
}
