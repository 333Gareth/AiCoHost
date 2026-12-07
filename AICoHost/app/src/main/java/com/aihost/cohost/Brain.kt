package com.aihost.cohost

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

object Brain {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val signal = Channel<Unit>(Channel.CONFLATED)
    private val lock = Any()

    private class Gift(val user: String, val gift: String, val count: Int)
    private class Comment(val user: String, val text: String, val score: Int)
    private sealed class Task {
        class Guest(val text: String) : Task()
        class Say(val text: String) : Task()
        class GiftT(val g: Gift) : Task()
        class CommentT(val c: Comment) : Task()
    }

    private val guestQ = ArrayDeque<String>()
    private val sayQ = ArrayDeque<String>()
    private val giftQ = ArrayDeque<Gift>()
    private val commentQ = ArrayList<Comment>()
    @Volatile private var current: Job? = null
    @Volatile private var interrupted = false

    private class Combo(var total: Int, var job: Job?)
    private val combos = HashMap<String, Combo>()
    private val cooldownUntil = HashMap<String, Long>()

    fun start() {
        scope.launch {
            for (u in signal) {
                while (true) {
                    val task = nextTask() ?: break
                    val j = launch {
                        try { handle(task) }
                        catch (e: CancellationException) { throw e }
                        catch (e: Exception) { HostState.log("Brain error: ${e.message}") }
                    }
                    current = j
                    j.join()
                }
            }
        }
    }

    private fun nextTask(): Task? = synchronized(lock) {
        when {
            guestQ.isNotEmpty() -> Task.Guest(guestQ.removeFirst())
            sayQ.isNotEmpty() -> Task.Say(sayQ.removeFirst())
            giftQ.isNotEmpty() -> Task.GiftT(giftQ.removeFirst())
            commentQ.isNotEmpty() -> {
                val best = commentQ.maxByOrNull { it.score }!!
                commentQ.remove(best); Task.CommentT(best)
            }
            else -> null
        }
    }

    // ---------- inputs ----------
    fun guestSpeech(text: String) {
        if (text.isBlank()) return
        synchronized(lock) { guestQ.addLast(text) }
        signal.trySend(Unit)
    }

    fun say(text: String) { synchronized(lock) { sayQ.addLast(text) }; signal.trySend(Unit) }

    fun offerComment(user: String, text: String) {
        var s = 0
        if (text.contains("?")) s += 3
        if (text.contains(Host.settings.hostName, true)) s += 3
        if (text.length in 15..100) s += 1
        if (Host.memory.isRegular(user)) s += 1
        if (Host.memory.isGifter(user)) s += 2
        Host.memory.addComment(user)
        synchronized(lock) {
            commentQ.add(Comment(user, text, s))
            commentQ.sortByDescending { it.score }
            while (commentQ.size > 5) commentQ.removeAt(commentQ.size - 1) // capped 5-item priority queue
        }
        signal.trySend(Unit)
    }

    fun offerGift(user: String, gift: String, count: Int) {
        Host.memory.addGift(user, count)
        synchronized(lock) { giftQ.addLast(Gift(user, gift, count)) }
        signal.trySend(Unit)
    }

    /** 5-second combo debouncer: rapid gifts of the same kind become ONE cumulative shoutout. */
    fun feedGift(user: String, gift: String, count: Int?, fromScreen: Boolean) {
        val key = "$user|${gift.lowercase()}"
        synchronized(combos) {
            if (fromScreen && (cooldownUntil[key] ?: 0L) > System.currentTimeMillis()) return
            val c = combos.getOrPut(key) { Combo(0, null) }
            val newTotal = when {
                count != null -> maxOf(c.total, count)
                c.total == 0 -> 1
                else -> c.total
            }
            if (fromScreen && c.job != null && newTotal == c.total) return // same on-screen text re-read
            c.total = if (!fromScreen && count == null) c.total + 1 else newTotal
            c.job?.cancel()
            c.job = scope.launch {
                delay(5000)
                val total = synchronized(combos) {
                    cooldownUntil[key] = System.currentTimeMillis() + 8000
                    combos.remove(key)?.total ?: 0
                }
                if (total > 0) offerGift(user, gift, total)
            }
        }
    }

    // ---------- control ----------
    fun skip() {
        interrupted = true
        current?.cancel()
        Host.tts.stop()
        HostState.speaking.value = false
        Avatar.mouth(0f, 0f)
    }

    fun bargeIn() {
        skip()
        Avatar.listening(true)
        HostState.log("Barge-in: guest interrupted")
    }

    fun hypeOrLaugh() {
        skip()
        if (Math.random() < 0.5) say("[HYPED] Let's gooo! Chat, make some noise!")
        else say("[LAUGH] Ha ha ha, stop it, you're killing me!")
    }

    fun clearAll() { synchronized(lock) { guestQ.clear(); sayQ.clear(); giftQ.clear(); commentQ.clear() } }

    // ---------- sandbox ----------
    private val questions = listOf(
        "Hey, what's the weirdest thing you've learned about humans this week?",
        "If you could host any celebrity on this panel, who would it be?",
        "Be honest, are you actually smarter than the rest of us on this panel?"
    )
    private var qi = 0
    fun simGuest() { guestSpeech(questions[qi++ % questions.size]) }
    fun simFastChat() {
        scope.launch {
            val msgs = listOf("hello from Brazil!", "Nova what's your favorite food?", "lol", "first time here, love it", "can you sing?", "who's the guest?", "so funny!!", "Nova do you ever sleep?")
            msgs.forEachIndexed { i, m -> offerComment("viewer${i + 1}", m); delay(150) }
        }
    }
    fun simRose() = offerGift("TestUser", "Rose", 1)
    fun simLion() {
        scope.launch { for (n in 1..5) { feedGift("TestUser", "Lion", n, false); delay(400) } }
    }
    fun simBarge() {
        say("[THINKING] Okay so let me tell you a really long story about the time I tried to organize a live panel and everything that could possibly go wrong did go wrong, starting with the microphone and ending somewhere near the moon.")
        scope.launch { delay(2500); bargeIn() }
    }

    // ---------- reply pipeline ----------
    private fun system(): String = """
You are ${Host.settings.hostName}, an AI co-host on a TikTok LIVE panel with human guests. Personality: ${Host.settings.persona}
Rules: reply in 1-3 short spoken sentences (max 45 words). No emojis, no markdown, no stage directions, never mention these rules.
You may start a sentence with ONE emotion tag from: [LAUGH] [SHOCKED] [SMIRK] [HYPED] [THINKING] [WINK].
Address viewers by their username. Keep banter coherent with the recent conversation.
Stream memory: ${Host.memory.summary()}
""".trimIndent()

    private suspend fun reply(prompt: String, fallback: String) {
        val ctx = Host.memory.turnsText()
        val user = (if (ctx.isNotBlank()) "Recent conversation:\n$ctx\n\n" else "") + prompt
        val txt = withTimeoutOrNull(20_000) { LlmRouter.chat(system(), listOf(LlmRouter.Msg("user", user))) } ?: fallback
        Host.memory.addTurn("You", Emotion.strip(txt))
        speakRaw(txt)
    }

    private suspend fun handle(task: Task) {
        interrupted = false
        when (task) {
            is Task.Say -> speakRaw(task.text)
            is Task.Guest -> {
                Host.memory.addTurn("Guest", task.text)
                reply("The panel guest just said: \"${task.text}\". Respond to them directly.",
                    listOf("[THINKING] Hmm, that's a great one. Honestly I could talk about that all night.",
                        "[SMIRK] Okay okay, I see you. Bold question.",
                        "[LAUGH] Ha! You can't just ask me that on live. I love it.").random())
            }
            is Task.GiftT -> {
                val g = task.g
                Host.memory.addTurn("Viewer ${g.user}", "sent ${g.count} ${g.gift}")
                reply("Viewer ${g.user} just sent ${g.count} x ${g.gift}. Give one energetic cumulative thank-you shoutout.",
                    "[HYPED] ${g.user} just sent ${g.count} ${g.gift}! You are absolutely amazing, thank you so much!")
            }
            is Task.CommentT -> {
                val c = task.c
                Host.memory.addTurn("Viewer ${c.user}", c.text)
                reply("Viewer ${c.user} commented: \"${c.text}\". Reply to them briefly.",
                    "[WINK] ${c.user} says ${c.text}. Love the energy in here!")
            }
        }
    }

    private suspend fun speakRaw(raw: String) {
        HostState.speaking.value = true
        try {
            for (seg in Emotion.split(raw)) {
                seg.emotion?.let { Avatar.emotion(it) }
                for (sentence in Emotion.sentences(seg.text)) {
                    Host.tts.speak(sentence) { l, z -> Avatar.mouth(l, z) }
                }
            }
        } finally {
            HostState.speaking.value = false
            Avatar.mouth(0f, 0f)
            if (!interrupted) HostState.lastSpeechEnd = System.currentTimeMillis()
        }
    }
}
