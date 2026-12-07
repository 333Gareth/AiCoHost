package com.aihost.cohost

import kotlin.math.abs

data class TextNode(val text: String, val left: Int, val top: Int, val bottom: Int)

/** Layout-zone + regex heuristics (no hard-coded view IDs). */
object ScreenParser {
    private val sentRx = Regex("^(.{1,40}?)\\s+sent\\s+(?:an?\\s+)?(.{1,30}?)(?:\\s*[x×]\\s*(\\d{1,4}))?\\s*$", RegexOption.IGNORE_CASE)
    private val multRx = Regex("^[x×]\\s*(\\d{1,4})$", RegexOption.IGNORE_CASE)
    private val commentRx = Regex("^([^:\\n]{1,30}):\\s+(.{2,200})$")
    private val repeatRx = Regex("(.)\\1{5,}")
    private val urlRx = Regex("https?://|www\\.|\\.com\\b", RegexOption.IGNORE_CASE)
    private val bad = listOf("fuck", "shit", "bitch", "cunt", "nigg", "fag", "slut", "whore", "rape", "kys", "dick", "porn")

    private val seen = object : LinkedHashMap<String, Boolean>(256, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Boolean>?) = size > 300
    }

    fun isSpam(text: String): Boolean {
        val l = text.lowercase()
        return text.length < 2 || repeatRx.containsMatchIn(text) || urlRx.containsMatchIn(text) || bad.any { l.contains(it) }
    }

    /** [top]/[bottom] = bounds of the TikTok window on screen. */
    fun process(nodes: List<TextNode>, top: Int, bottom: Int) {
        val h = (bottom - top).coerceAtLeast(1)
        val commentTop = top + (h * 0.65).toInt()   // live comment zone = bottom 35%
        val giftTop = top + (h * 0.40).toInt()      // gifts show in the lower-middle feed
        val mults = nodes.filter { multRx.matches(it.text.trim()) }
        for (n in nodes) {
            val t = n.text.trim()
            if (t.length < 4) continue
            val g = sentRx.find(t)
            if (g != null && n.top >= giftTop) {
                val count = g.groupValues[3].toIntOrNull()
                    ?: mults.firstOrNull { abs(it.top - n.top) < 90 }?.let { multRx.find(it.text.trim())?.groupValues?.get(1)?.toIntOrNull() }
                Brain.feedGift(g.groupValues[1].trim(), g.groupValues[2].trim(), count, true)
                continue
            }
            if (n.top >= commentTop) {
                val c = commentRx.find(t) ?: continue
                val user = c.groupValues[1].trim(); val text = c.groupValues[2].trim()
                if (isSpam(text) || isSpam(user)) continue
                if (seen.put("$user|$text", true) == null) Brain.offerComment(user, text)
            }
        }
    }
}
