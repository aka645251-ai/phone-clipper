package com.aka.clipper

import android.util.Base64
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

/** Sends the clip's audio to the Gemini API and gets back short timed caption chunks. */
object GeminiCaptions {

    private const val PROMPT =
        "Transcribe this audio for video captions. The speech may be Hindi, English or a mix. " +
        "Write Hindi words in Devanagari script and English words in English. Do not translate. " +
        "Return ONLY a JSON array. Each item: {\"s\": start time in seconds (number), " +
        "\"e\": end time in seconds (number), \"t\": text of 2 to 3 words}. " +
        "Items must be in order, must not overlap, and times are relative to the start of this audio."

    fun transcribe(apiKey: String, model: String, wav: ByteArray): List<Caption> {
        val part1 = JSONObject().put("text", PROMPT)
        val part2 = JSONObject().put(
            "inline_data",
            JSONObject()
                .put("mime_type", "audio/wav")
                .put("data", Base64.encodeToString(wav, Base64.NO_WRAP))
        )
        val body = JSONObject()
            .put(
                "contents",
                JSONArray().put(JSONObject().put("parts", JSONArray().put(part1).put(part2)))
            )
            .put("generationConfig", JSONObject().put("responseMimeType", "application/json"))

        val url = URL("https://generativelanguage.googleapis.com/v1beta/models/$model:generateContent")
        val conn = url.openConnection() as HttpURLConnection
        conn.requestMethod = "POST"
        conn.connectTimeout = 20000
        conn.readTimeout = 120000
        conn.doOutput = true
        conn.setRequestProperty("Content-Type", "application/json")
        conn.setRequestProperty("x-goog-api-key", apiKey)
        conn.outputStream.use { it.write(body.toString().toByteArray()) }

        val code = conn.responseCode
        val stream = if (code in 200..299) conn.inputStream else conn.errorStream
        val text = stream?.bufferedReader()?.use { it.readText() } ?: ""
        if (code !in 200..299) {
            throw RuntimeException("Gemini error $code: " + text.take(300))
        }

        val root = JSONObject(text)
        val raw = root.getJSONArray("candidates")
            .getJSONObject(0)
            .getJSONObject("content")
            .getJSONArray("parts")
            .getJSONObject(0)
            .getString("text")
            .replace("```json", "")
            .replace("```", "")
            .trim()

        val arr = JSONArray(raw)
        val list = ArrayList<Caption>()
        for (i in 0 until arr.length()) {
            val o = arr.getJSONObject(i)
            val s = o.optDouble("s", -1.0)
            val e = o.optDouble("e", -1.0)
            val t = o.optString("t", "").trim()
            if (s >= 0 && e > s && t.isNotEmpty()) list.add(Caption(s, e, t))
        }
        return list.sortedBy { it.start }
    }
}
