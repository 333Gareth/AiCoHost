package com.aihost.cohost

import android.app.Application
import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlin.properties.ReadWriteProperty
import kotlin.reflect.KProperty

object HostState {
    val live = MutableStateFlow(false)
    val micMuted = MutableStateFlow(false)
    val speaking = MutableStateFlow(false)
    val log = MutableStateFlow<List<String>>(emptyList())
    val resumeTick = MutableStateFlow(0)
    val safeZone = MutableStateFlow(false)
    val background = MutableStateFlow("studio")
    val voskState = MutableStateFlow("Speech model: checking…")
    @Volatile var lastSpeechEnd = 0L

    fun log(msg: String) {
        log.value = (log.value + msg).takeLast(30)
    }
}

class Settings(ctx: Context) {
    private val sp = ctx.getSharedPreferences("cohost", Context.MODE_PRIVATE)

    private fun str(key: String, def: String = "") = object : ReadWriteProperty<Any?, String> {
        override fun getValue(thisRef: Any?, property: KProperty<*>) = sp.getString(key, def) ?: def
        override fun setValue(thisRef: Any?, property: KProperty<*>, value: String) { sp.edit().putString(key, value).apply() }
    }
    private fun flt(key: String, def: Float) = object : ReadWriteProperty<Any?, Float> {
        override fun getValue(thisRef: Any?, property: KProperty<*>) = sp.getFloat(key, def)
        override fun setValue(thisRef: Any?, property: KProperty<*>, value: Float) { sp.edit().putFloat(key, value).apply() }
    }
    private fun bool(key: String, def: Boolean) = object : ReadWriteProperty<Any?, Boolean> {
        override fun getValue(thisRef: Any?, property: KProperty<*>) = sp.getBoolean(key, def)
        override fun setValue(thisRef: Any?, property: KProperty<*>, value: Boolean) { sp.edit().putBoolean(key, value).apply() }
    }

    var geminiKey by str("geminiKey")
    var groqKey by str("groqKey")
    var openRouterKey by str("openRouterKey")
    var geminiModel by str("geminiModel", "gemini-2.0-flash")
    var groqModel by str("groqModel", "llama-3.1-8b-instant")
    var openRouterModel by str("openRouterModel", "meta-llama/llama-3.3-70b-instruct:free")
    var ollamaUrl by str("ollamaUrl")
    var ollamaModel by str("ollamaModel", "llama3")
    var mode by str("mode", "cloud") // cloud | ollama | offline
    var hostName by str("hostName", "Nova")
    var persona by str("persona", "Warm, quick-witted, a little cheeky, always supportive of the guests and viewers.")
    var avatar by str("avatar", "asset:avatars/AvatarSample_A.vrm")
    var rate by flt("rate", 1.05f)
    var pitch by flt("pitch", 1.0f)
    var barge by flt("barge", 0.05f)
    var onboarded by bool("onboarded", false)
}

object Host {
    lateinit var app: Application
    lateinit var settings: Settings
    lateinit var tts: TtsEngine
    val memory = SessionMemory()

    fun init(a: Application) {
        app = a
        settings = Settings(a)
        tts = TtsEngine(a)
        Brain.start()
    }
}

class CoHostApp : Application() {
    override fun onCreate() {
        super.onCreate()
        Host.init(this)
        Vosk.refreshState()
        Vosk.loadAsync()
    }
}

class SessionMemory {
    private val gifters = LinkedHashMap<String, Int>()
    private val commenters = LinkedHashMap<String, Int>()
    private val turns = ArrayDeque<Pair<String, String>>()

    @Synchronized fun addGift(user: String, count: Int) { gifters[user] = (gifters[user] ?: 0) + count }
    @Synchronized fun addComment(user: String) { commenters[user] = (commenters[user] ?: 0) + 1 }
    @Synchronized fun addTurn(speaker: String, text: String) {
        turns.addLast(speaker to text)
        while (turns.size > 10) turns.removeFirst()
    }
    @Synchronized fun turnsText(): String = turns.joinToString("\n") { "${it.first}: ${it.second}" }
    @Synchronized fun isRegular(user: String) = (commenters[user] ?: 0) >= 2
    @Synchronized fun isGifter(user: String) = gifters.containsKey(user)
    @Synchronized fun summary(): String {
        val g = gifters.entries.sortedByDescending { it.value }.take(3).joinToString { "${it.key} (${it.value})" }
        val c = commenters.entries.filter { it.value >= 2 }.sortedByDescending { it.value }.take(5).joinToString { it.key }
        return buildString {
            append("Top gifters: ").append(g.ifBlank { "none yet" }).append(". ")
            append("Recurring commenters: ").append(c.ifBlank { "none yet" }).append(".")
        }
    }
    @Synchronized fun reset() { gifters.clear(); commenters.clear(); turns.clear() }
}

object Emotion {
    data class Segment(val emotion: String?, val text: String)
    private val rx = Regex("\\[(LAUGH|SHOCKED|SMIRK|HYPED|THINKING|WINK)]", RegexOption.IGNORE_CASE)
    private val junk = Regex("[\\p{So}\\p{Cs}*_#`]|\\[[^\\]]{0,20}]")

    fun split(raw: String): List<Segment> {
        val out = ArrayList<Segment>()
        var emo: String? = null
        var idx = 0
        for (m in rx.findAll(raw)) {
            val chunk = raw.substring(idx, m.range.first)
            if (chunk.isNotBlank() || emo != null) out += Segment(emo, clean(chunk))
            emo = m.groupValues[1].uppercase()
            idx = m.range.last + 1
        }
        out += Segment(emo, clean(raw.substring(idx)))
        return out.filter { it.emotion != null || it.text.isNotBlank() }
    }
    fun strip(raw: String) = clean(rx.replace(raw, ""))
    private fun clean(s: String) = junk.replace(s, "").replace(Regex("\\s+"), " ").trim()
    fun sentences(t: String): List<String> =
        t.split(Regex("(?<=[.!?])\\s+")).map { it.trim() }.filter { it.isNotEmpty() }.flatMap { it.chunked(280) }
}
