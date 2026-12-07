# AI Co-Host — 3D AI co-host for TikTok Live panels (Android 10–16)

Kotlin + Jetpack Compose + Three.js/three-vrm (offline in a WebView). Every dependency is free/open-source (Apache/MIT/BSD). No paid SDKs, no Firebase, no cloud build fees.

## Get an APK — pick ONE route

### Route A: no installs at all (free GitHub Actions builds the APK for you)
1. Create a free GitHub account → New repository (public) → upload everything in this folder (drag & drop works).
2. Open the **Actions** tab → "Build APK" → wait ~6 min → download artifact **AICoHost-debug-apk** → unzip → `app-debug.apk`.
3. Copy the APK to your phone (USB / Drive / email), tap it, allow "Install unknown apps".

### Route B: Android Studio (free)
File → Open → select this folder → wait for Gradle sync → plug in phone (USB debugging on) → ▶ Run.
APK is also at `app/build/outputs/apk/debug/app-debug.apk` after Build → Build APK(s).

### Route C: command line
Needs JDK 17 + Android SDK (set `ANDROID_HOME`; platform 36 + build-tools).
`./gradlew assembleDebug`  (Windows: `gradlew.bat assembleDebug`) → `app/build/outputs/apk/debug/app-debug.apk`
Install over USB: `adb install -r app/build/outputs/apk/debug/app-debug.apk`

## First run (≈1 min)
Onboarding cards → Microphone, Display-over-apps, Accessibility (Android 13+: App info → ⋮ → *Allow restricted settings* first), Battery exemption.
Then the **Test** tab works fully offline: Guest Question, Fast Chat, Rose, Lion x5 (5 s combo debounce), Barge-In test.
**Setup** tab → download the free Vosk speech model (~40 MB) so the host can hear guests.
**AI** tab → paste free keys (Gemini / Groq / OpenRouter) — they rotate on rate limits — and/or an Ollama URL (`http://PC-IP:11434`) for unlimited local mode. With no keys it uses built-in offline lines.
**GO LIVE** hides the controls (full-screen 9:16 avatar) and shows the draggable pill: Mute · Hype · Skip · Stop.

## How to use with TikTok
Keep the avatar visible: Android split-screen with TikTok, or share this app's screen into the Live / multi-guest. The accessibility reader only looks at TikTok's window (`com.zhiliaoapp.musically`, `com.ss.android.ugc.trill`). Gift/comment heuristics (`ScreenParser.kt`) may need tuning to your TikTok version. Use headphones for the cleanest echo-free hearing.

## Layout
- `assets/web/index.html` — Three.js + three-vrm avatar: procedural blink / saccades / breathing / sway, listening nods, emotion tags, pinch/drag camera, backgrounds, safe-zone overlay
- `Brain.kt` queues, combo debouncer, sandbox · `LlmRouter.kt` provider rotation · `TtsEngine.kt` TTS→PCM lip-sync
- `EarEngine.kt` AEC/NS + VAD + barge-in + Vosk · `TikTokLiveAccessibilityService.kt` + `ScreenParser.kt` · `LiveService.kt` mic service + pill

## Licences / notes
Three.js (MIT), three-vrm (MIT), Vosk (Apache-2.0), AndroidX/Compose (Apache-2.0). Bundled `AvatarSample_A/B.vrm` are VRoid's free sample avatars; their embedded licence field says "Other" — check VRoid's terms before commercial use, or load your own CC0 model with **Load .glb/.vrm**. Review TikTok's terms before automating anything on a live stream.
