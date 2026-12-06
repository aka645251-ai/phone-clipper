package com.aka.clipper

import android.util.Base64
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

/** Small helper that sends a prompt + one WAV audio to Gemini and returns the JSON answer. */
object GeminiClient {

    fun askAboutAudio(apiKey: String, model: String, prompt: String, wav: ByteArray): JSONArray {
        val part1 = JSONObject().put("text", prompt)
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
        val bytes = body.toString().toByteArray()

        var attempt = 0
        while (true) {
            val conn = URL("https://generativelanguage.googleapis.com/v1beta/models/$model:generateContent")
                .openConnection() as HttpURLConnection
            conn.requestMethod = "POST"
            conn.connectTimeout = 20000
            conn.readTimeout = 180000
            conn.doOutput = true
            conn.setRequestProperty("Content-Type", "application/json")
            conn.setRequestProperty("x-goog-api-key", apiKey)
            conn.outputStream.use { it.write(bytes) }

            val code = conn.responseCode
            val stream = if (code in 200..299) conn.inputStream else conn.errorStream
            val text = stream?.bufferedReader()?.use { it.readText() } ?: ""

            if ((code == 429 || code == 503) && attempt < 3) {
                attempt++
                Thread.sleep(15000L * attempt)
                continue
            }
            if (code !in 200..299) {
                throw RuntimeException("Gemini error $code: " + text.take(300))
            }

            val raw = JSONObject(text)
                .getJSONArray("candidates")
                .getJSONObject(0)
                .getJSONObject("content")
                .getJSONArray("parts")
                .getJSONObject(0)
                .getString("text")
                .replace("```json", "")
                .replace("```", "")
                .trim()
            return JSONArray(raw)
        }
    }
}
