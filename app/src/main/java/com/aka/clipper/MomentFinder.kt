package com.aka.clipper

import android.content.Context
import android.net.Uri

/**
 * Listens to the whole video (in 4 minute pieces) with Gemini and returns the strongest
 * standalone moments: complete thought, strong hook, 20-45 seconds.
 */
object MomentFinder {

    private const val CHUNK_SEC = 240
    private const val OVERLAP_SEC = 15

    private const val PROMPT =
        "You are an expert short-form video editor. Listen to this audio. The speech may be Hindi, " +
        "English or a mix. Find the best moments that work as standalone vertical clips for YouTube " +
        "Shorts and Reels: a strong hook, and something funny, shocking, emotional or insightful. " +
        "Each moment must start at the beginning of a sentence, end at the end of a sentence, last " +
        "between 20 and 45 seconds, and make sense without the rest of the video. " +
        "Skip filler, long intros, sponsor reads and silence. " +
        "Return ONLY a JSON array (it may be empty) with at most 3 items. Each item: " +
        "{\"s\": start seconds (number), \"e\": end seconds (number), \"score\": integer 1 to 10 " +
        "for how likely it is to go viral, \"hook\": a catchy title of at most 8 words in the " +
        "language that is spoken}. Times are relative to the start of this audio. " +
        "Only include moments with score 7 or higher."

    private fun fmt(sec: Int): String = String.format("%d:%02d", sec / 60, sec % 60)

    fun find(
        context: Context,
        uri: Uri,
        durationSec: Int,
        apiKey: String,
        model: String,
        onProgress: (String) -> Unit
    ): List<ClipPlan> {
        val all = ArrayList<ClipPlan>()
        var failures = 0
        var lastError: Exception? = null
        var start = 0
        while (start < durationSec) {
            val end = minOf(durationSec, start + CHUNK_SEC)
            onProgress("Listening to ${fmt(start)} - ${fmt(end)} of the video...")
            val wav = ClipAudio.wav16kMono(context, uri, start, end)
            if (wav != null) {
                var arr: org.json.JSONArray? = null
                try {
                    arr = GeminiClient.askAboutAudio(apiKey, model, PROMPT, wav, onProgress)
                } catch (e: Exception) {
                    failures++
                    lastError = e
                }
                if (arr != null) for (i in 0 until arr.length()) {
                    val o = arr.getJSONObject(i)
                    val s = GeminiClient.toSeconds(o.opt("s"))
                    val e = GeminiClient.toSeconds(o.opt("e"))
                    val score = o.optDouble("score", 0.0).toFloat()
                    val hook = o.optString("hook", "").trim()
                    if (s < 0 || e <= s || score < 7f) continue
                    var a = start + s.toInt()
                    var b = start + e.toInt()
                    if (b - a < 15) continue
                    if (b - a > 60) b = a + 45
                    if (b > durationSec) b = durationSec
                    if (a < 0) a = 0
                    all.add(ClipPlan(a, b, score, hook))
                }
            }
            if (end >= durationSec) break
            start += CHUNK_SEC - OVERLAP_SEC
        }

        if (all.isEmpty() && failures > 0) throw lastError ?: RuntimeException("Gemini failed")

        // best first, no overlaps
        all.sortByDescending { it.score }
        val chosen = ArrayList<ClipPlan>()
        for (c in all) {
            if (chosen.size >= 12) break
            val overlaps = chosen.any { c.startSec < it.endSec + 3 && c.endSec + 3 > it.startSec }
            if (!overlaps) chosen.add(c)
        }
        return chosen.sortedBy { it.startSec }
    }
}
