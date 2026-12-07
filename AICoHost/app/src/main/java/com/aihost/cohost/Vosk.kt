package com.aihost.cohost

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.util.zip.ZipInputStream

/** Offline speech-to-text (Vosk, Apache 2.0). The small English model (~40 MB) is downloaded once, free. */
object Vosk {
    private const val URL_MODEL = "https://alphacephei.com/vosk/models/vosk-model-small-en-us-0.15.zip"
    @Volatile var model: org.vosk.Model? = null
    private val dir get() = File(Host.app.filesDir, "vosk-model")
    fun installed() = File(dir, "am/final.mdl").exists()

    fun refreshState() {
        HostState.voskState.value = when {
            model != null -> "Speech model: ready ✔"
            installed() -> "Speech model: installed (loading…)"
            else -> "Speech model: not installed — download to let the AI hear guests"
        }
    }

    fun loadAsync() {
        if (model != null || !installed()) return
        CoroutineScope(Dispatchers.IO).launch {
            try { model = org.vosk.Model(dir.absolutePath) } catch (e: Throwable) { HostState.log("Vosk load failed: ${e.message}") }
            refreshState()
        }
    }

    suspend fun download() = withContext(Dispatchers.IO) {
        try {
            HostState.voskState.value = "Downloading speech model…"
            val tmp = File(Host.app.cacheDir, "vosk.zip")
            var conn = URL(URL_MODEL).openConnection() as HttpURLConnection
            conn.instanceFollowRedirects = true; conn.connectTimeout = 15000; conn.readTimeout = 30000
            val total = conn.contentLengthLong
            conn.inputStream.use { ins ->
                tmp.outputStream().use { out ->
                    val buf = ByteArray(64 * 1024); var done = 0L; var n: Int
                    while (ins.read(buf).also { n = it } > 0) {
                        out.write(buf, 0, n); done += n
                        if (total > 0) HostState.voskState.value = "Downloading speech model… ${done * 100 / total}%"
                    }
                }
            }
            HostState.voskState.value = "Unpacking…"
            dir.deleteRecursively(); dir.mkdirs()
            ZipInputStream(tmp.inputStream()).use { z ->
                var e = z.nextEntry
                while (e != null) {
                    val rel = e.name.substringAfter('/', "")
                    if (rel.isNotEmpty()) {
                        val f = File(dir, rel)
                        if (!f.canonicalPath.startsWith(dir.canonicalPath)) throw SecurityException("bad zip entry")
                        if (e.isDirectory) f.mkdirs() else { f.parentFile?.mkdirs(); f.outputStream().use { z.copyTo(it) } }
                    }
                    e = z.nextEntry
                }
            }
            tmp.delete()
            model = org.vosk.Model(dir.absolutePath)
        } catch (e: Throwable) {
            HostState.log("Speech model download failed: ${e.message}")
        }
        refreshState()
    }
}
