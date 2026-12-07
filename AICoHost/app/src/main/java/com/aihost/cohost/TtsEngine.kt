package com.aihost.cohost

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import android.os.Bundle
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.Locale
import kotlin.coroutines.resume
import kotlin.math.abs
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Android TextToSpeech rendered to a WAV, then played through AudioTrack so the real PCM
 * drives lip-sync (RMS = jaw opening, zero-crossing rate = vowel shape).
 */
class TtsEngine(private val ctx: Context) {
    private var tts: TextToSpeech? = null
    @Volatile private var ready = false
    @Volatile private var track: AudioTrack? = null

    init {
        tts = TextToSpeech(ctx) { st ->
            if (st == TextToSpeech.SUCCESS) { tts?.language = Locale.US; ready = true }
            else HostState.log("Android TTS failed to start")
        }
    }

    fun stop() {
        runCatching { track?.pause(); track?.flush() }
        runCatching { tts?.stop() }
    }

    suspend fun speak(text: String, onLevel: (Float, Float) -> Unit) {
        if (text.isBlank()) return
        if (!ready) { delay(400); if (!ready) return }
        val t = tts ?: return
        t.setSpeechRate(Host.settings.rate); t.setPitch(Host.settings.pitch)
        val file = File(ctx.cacheDir, "tts_${System.nanoTime()}.wav")
        val id = "u${System.nanoTime()}"
        try {
            val ok = withTimeoutOrNull(15_000) {
                suspendCancellableCoroutine<Boolean> { cont ->
                    t.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                        override fun onStart(utteranceId: String?) {}
                        override fun onDone(utteranceId: String?) { if (utteranceId == id && cont.isActive) cont.resume(true) }
                        @Deprecated("Deprecated in Java")
                        override fun onError(utteranceId: String?) { if (utteranceId == id && cont.isActive) cont.resume(false) }
                        override fun onError(utteranceId: String?, errorCode: Int) { if (utteranceId == id && cont.isActive) cont.resume(false) }
                    })
                    val r = t.synthesizeToFile(text, Bundle(), file, id)
                    if (r != TextToSpeech.SUCCESS && cont.isActive) cont.resume(false)
                    cont.invokeOnCancellation { runCatching { t.stop() } }
                }
            } ?: false
            if (!ok || !file.exists() || file.length() < 64 || !play(file, onLevel)) fallback(t, text, onLevel)
        } finally {
            file.delete()
        }
    }

    private suspend fun fallback(t: TextToSpeech, text: String, onLevel: (Float, Float) -> Unit) {
        t.speak(text, TextToSpeech.QUEUE_FLUSH, null, "fb${System.nanoTime()}")
        delay(250)
        val start = System.nanoTime()
        try {
            while (t.isSpeaking) {
                val ph = (System.nanoTime() - start) / 1e9
                onLevel((0.35 + 0.3 * sin(ph * 14)).toFloat().coerceIn(0f, 1f), 0.3f)
                delay(40)
            }
        } finally {
            t.stop()
        }
    }

    private suspend fun play(file: File, onLevel: (Float, Float) -> Unit): Boolean = withContext(Dispatchers.IO) {
        val b = file.readBytes()
        if (b.size < 44) return@withContext false
        val bb = ByteBuffer.wrap(b).order(ByteOrder.LITTLE_ENDIAN)
        val ch = bb.getShort(22).toInt()
        val sr = bb.getInt(24)
        val bits = bb.getShort(34).toInt()
        if (bits != 16 || ch !in 1..2 || sr < 8000) return@withContext false
        var pos = 12; var dataStart = -1; var dataLen = 0
        while (pos + 8 <= b.size) {
            val cid = String(b, pos, 4, Charsets.US_ASCII)
            val len = bb.getInt(pos + 4)
            if (cid == "data") {
                dataStart = pos + 8
                dataLen = if (len <= 0 || len > b.size - dataStart) b.size - dataStart else len
                break
            }
            pos += 8 + len.coerceAtLeast(0)
        }
        if (dataStart < 0 || dataLen < 200) return@withContext false
        val sh = ShortArray(dataLen / 2) { bb.getShort(dataStart + it * 2) }
        val mask = if (ch == 1) AudioFormat.CHANNEL_OUT_MONO else AudioFormat.CHANNEL_OUT_STEREO
        val minBuf = AudioTrack.getMinBufferSize(sr, mask, AudioFormat.ENCODING_PCM_16BIT)
        val at = AudioTrack.Builder()
            .setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA)
                .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build())
            .setAudioFormat(AudioFormat.Builder().setSampleRate(sr).setChannelMask(mask)
                .setEncoding(AudioFormat.ENCODING_PCM_16BIT).build())
            .setBufferSizeInBytes(minBuf.coerceAtLeast(2048))
            .setTransferMode(AudioTrack.MODE_STREAM).build()
        track = at
        try {
            at.play()
            val frame = (sr * 20 / 1000) * ch
            var i = 0
            while (i < sh.size) {
                currentCoroutineContext().ensureActive()
                val n = minOf(frame, sh.size - i)
                var sum = 0.0; var zc = 0
                for (k in i until i + n) {
                    val v = sh[k].toDouble(); sum += v * v
                    if (k > i && (sh[k] >= 0) != (sh[k - 1] >= 0)) zc++
                }
                val rms = sqrt(sum / n).toFloat()
                at.write(sh, i, n)
                onLevel((rms / 8000f).coerceIn(0f, 1f), (zc.toFloat() / n * ch / 0.25f).coerceIn(0f, 1f))
                i += n
            }
            at.stop()
            val total = sh.size / ch
            var waited = 0
            while (at.playbackHeadPosition < total && waited < 1500) { delay(20); waited += 20 }
        } finally {
            track = null
            runCatching { at.release() }
        }
        true
    }
}
