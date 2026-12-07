package com.aihost.cohost

import android.annotation.SuppressLint
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.media.audiofx.AcousticEchoCanceler
import android.media.audiofx.NoiseSuppressor
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import org.json.JSONObject
import org.vosk.Recognizer
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/**
 * 16 kHz mono capture with hardware AEC + noise suppression, energy VAD,
 * echo gating while the avatar speaks, and barge-in (>350 ms of loud guest speech).
 */
class EarEngine {
    private var job: Job? = null

    @SuppressLint("MissingPermission")
    fun start() {
        if (job != null) return
        job = CoroutineScope(Dispatchers.IO).launch {
            val sr = 16000
            val minBuf = AudioRecord.getMinBufferSize(sr, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
            val rec = try {
                AudioRecord(MediaRecorder.AudioSource.VOICE_COMMUNICATION, sr, AudioFormat.CHANNEL_IN_MONO,
                    AudioFormat.ENCODING_PCM_16BIT, max(minBuf, 8192))
            } catch (e: Exception) { HostState.log("Mic init failed: ${e.message}"); return@launch }
            if (rec.state != AudioRecord.STATE_INITIALIZED) { HostState.log("Mic unavailable (another app may hold it)"); rec.release(); return@launch }
            val aec = if (AcousticEchoCanceler.isAvailable()) AcousticEchoCanceler.create(rec.audioSessionId)?.also { it.setEnabled(true) } else null
            val ns = if (NoiseSuppressor.isAvailable()) NoiseSuppressor.create(rec.audioSessionId)?.also { it.setEnabled(true) } else null
            HostState.log("Ear on · AEC=${aec != null} NS=${ns != null}")
            rec.startRecording()
            val buf = ShortArray(512)
            val pre = ArrayDeque<ShortArray>()
            var recognizer: Recognizer? = null
            var floor = 0.01f
            var loudMs = 0
            try {
                while (isActive) {
                    val n = rec.read(buf, 0, buf.size)
                    if (n <= 0) continue
                    if (HostState.micMuted.value) { loudMs = 0; continue }
                    if (recognizer == null) Vosk.model?.let { recognizer = Recognizer(it, 16000f) }
                    var sum = 0.0
                    for (i in 0 until n) { val v = buf[i] / 32768.0; sum += v * v }
                    val rms = sqrt(sum / n).toFloat()
                    val now = System.currentTimeMillis()
                    val speaking = HostState.speaking.value
                    val gated = speaking || now - HostState.lastSpeechEnd < 300
                    if (!gated && rms < floor * 2f) floor = floor * 0.98f + rms * 0.02f
                    val thr = if (gated) max(Host.settings.barge, floor * 4f) else max(0.012f, floor * 2.5f)
                    loudMs = if (rms > thr) loudMs + 32 else max(0, loudMs - 64)
                    if (gated) {
                        pre.addLast(buf.copyOf(n)); while (pre.size > 20) pre.removeFirst()
                        if (speaking && loudMs > 350) {
                            Brain.bargeIn()
                            recognizer?.let { r -> for (f in pre) r.acceptWaveForm(f, f.size) }
                            pre.clear(); loudMs = 0
                        }
                    } else {
                        Avatar.guestLevel(min(1f, rms * 8f))
                        recognizer?.let { r ->
                            if (r.acceptWaveForm(buf, n)) {
                                val t = JSONObject(r.result).optString("text")
                                if (t.isNotBlank()) { HostState.log("Guest: $t"); Brain.guestSpeech(t) }
                            }
                        }
                    }
                }
            } finally {
                runCatching { rec.stop() }
                aec?.release(); ns?.release(); rec.release()
                recognizer?.close()
            }
        }
    }

    fun stop() { job?.cancel(); job = null }
}
