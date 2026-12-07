package com.aihost.cohost

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL

/** Rotates through free-tier providers; falls back to Ollama; returns null when nothing works. */
object LlmRouter {
    data class Msg(val role: String, val content: String)
    private class RateLimited : Exception()

    private val cooldown = HashMap<String, Long>()
    private var rr = 0

    private fun key(p: String) = when (p) {
        "gemini" -> Host.settings.geminiKey
        "groq" -> Host.settings.groqKey
        else -> Host.settings.openRouterKey
    }

    suspend fun chat(system: String, msgs: List<Msg>): String? = withContext(Dispatchers.IO) {
        val s = Host.settings
        val order = ArrayList<String>()
        when (s.mode) {
            "offline" -> {}
            "ollama" -> if (s.ollamaUrl.isNotBlank()) order += "ollama"
            else -> {
                val cloud = listOf("gemini", "groq", "openrouter").filter { key(it).isNotBlank() }
                if (cloud.isNotEmpty()) {
                    val st = rr % cloud.size
                    order += cloud.drop(st) + cloud.take(st)
                }
                if (s.ollamaUrl.isNotBlank()) order += "ollama"
            }
        }
        for (p in order) {
            if ((cooldown[p] ?: 0L) > System.currentTimeMillis()) continue
            try {
                val r = call(p, system, msgs)
                if (!r.isNullOrBlank()) { rr++; return@withContext r.trim() }
            } catch (e: RateLimited) {
                cooldown[p] = System.currentTimeMillis() + 60_000
                HostState.log("$p rate-limited → rotating")
            } catch (e: Exception) {
                cooldown[p] = System.currentTimeMillis() + 15_000
                HostState.log("$p failed: ${e.message?.take(80)}")
            }
        }
        null
    }

    private fun call(p: String, system: String, msgs: List<Msg>): String? {
        val s = Host.settings
        return when (p) {
            "gemini" -> gemini(system, msgs)
            "groq" -> openAi("https://api.groq.com/openai/v1/chat/completions", s.groqKey, s.groqModel, system, msgs)
            "openrouter" -> openAi("https://openrouter.ai/api/v1/chat/completions", s.openRouterKey, s.openRouterModel, system, msgs)
            else -> ollama(system, msgs)
        }
    }

    private fun post(url: String, headers: Map<String, String>, body: String): String {
        val c = URL(url).openConnection() as HttpURLConnection
        c.requestMethod = "POST"; c.connectTimeout = 10_000; c.readTimeout = 25_000; c.doOutput = true
        c.setRequestProperty("Content-Type", "application/json")
        headers.forEach { (k, v) -> c.setRequestProperty(k, v) }
        c.outputStream.use { it.write(body.toByteArray()) }
        val code = c.responseCode
        val txt = (if (code in 200..299) c.inputStream else c.errorStream)?.bufferedReader()?.use { it.readText() } ?: ""
        if (code == 429) throw RateLimited()
        if (code !in 200..299) throw IOException("HTTP $code ${txt.take(100)}")
        return txt
    }

    private fun gemini(system: String, msgs: List<Msg>): String {
        val contents = JSONArray()
        msgs.forEach {
            contents.put(JSONObject().put("role", if (it.role == "assistant") "model" else "user")
                .put("parts", JSONArray().put(JSONObject().put("text", it.content))))
        }
        val body = JSONObject()
            .put("systemInstruction", JSONObject().put("parts", JSONArray().put(JSONObject().put("text", system))))
            .put("contents", contents)
            .put("generationConfig", JSONObject().put("maxOutputTokens", 160).put("temperature", 0.9))
        val txt = post(
            "https://generativelanguage.googleapis.com/v1beta/models/${Host.settings.geminiModel}:generateContent",
            mapOf("x-goog-api-key" to Host.settings.geminiKey), body.toString()
        )
        return JSONObject(txt).getJSONArray("candidates").getJSONObject(0)
            .getJSONObject("content").getJSONArray("parts").getJSONObject(0).getString("text")
    }

    private fun messages(system: String, msgs: List<Msg>): JSONArray {
        val a = JSONArray().put(JSONObject().put("role", "system").put("content", system))
        msgs.forEach { a.put(JSONObject().put("role", it.role).put("content", it.content)) }
        return a
    }

    private fun openAi(url: String, key: String, model: String, system: String, msgs: List<Msg>): String {
        val body = JSONObject().put("model", model).put("messages", messages(system, msgs))
            .put("max_tokens", 160).put("temperature", 0.9)
        val txt = post(url, mapOf("Authorization" to "Bearer $key"), body.toString())
        return JSONObject(txt).getJSONArray("choices").getJSONObject(0).getJSONObject("message").getString("content")
    }

    private fun ollama(system: String, msgs: List<Msg>): String {
        var base = Host.settings.ollamaUrl.trim().trimEnd('/')
        if (!base.startsWith("http")) base = "http://$base"
        val body = JSONObject().put("model", Host.settings.ollamaModel).put("stream", false)
            .put("messages", messages(system, msgs)).put("options", JSONObject().put("num_predict", 160))
        val txt = post("$base/api/chat", emptyMap(), body.toString())
        return JSONObject(txt).getJSONObject("message").getString("content")
    }
}
