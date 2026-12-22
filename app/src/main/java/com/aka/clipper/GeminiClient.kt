package com.aka.clipper

import android.util.Base64
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.SocketTimeoutException
import java.net.URL

class GeminiHttpException(val code: Int, message: String) : RuntimeException(message)

/**
 * Sends a prompt + one WAV audio to Gemini and returns the JSON answer.
 * If a model is busy (503/429), slow or missing, it automatically tries the next model.
 */
object GeminiClient {

    private val FALLBACKS = listOf(
        "gemini-flash-latest",
        "gemini-flash-lite-latest",
        "gemini-2.5-flash",
        "gemini-2.5-flash-lite"
    )

    /** Gemini sometimes answers times as 12.5, "12.5" or "00:12". Understand all of them. */
    fun toSeconds(v: Any?): Double = when (v) {
        is Number -> v.toDouble()
        is String -> {
            val t = v.trim()
            if (t.contains(":")) {
                var s = 0.0
                for (part in t.split(":")) s = s * 60 + (part.toDoubleOrNull() ?: 0.0)
                s
            } else {
                t.toDoubleOrNull() ?: -1.0
            }
        }
        else -> -1.0
    }

    private val coolDown = HashMap<String, Long>()

    private fun modelOrder(preferred: String): List<String> {
        val all = ArrayList<String>()
        all.add(preferred)
        for (m in FALLBACKS) if (!all.contains(m)) all.add(m)
        val now = System.currentTimeMillis()
        val good = all.filter { (coolDown[it] ?: 0L) <= now }
        val cooling = all.filter { (coolDown[it] ?: 0L) > now }
        return good + cooling
    }

    fun askAboutAudio(
        apiKey: String,
        model: String,
        prompt: String,
        wav: ByteArray,
        onStatus: (String) -> Unit = {}
    ): JSONArray {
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

        var lastErr: Exception? = null
        for (m in modelOrder(model)) {
            var attempt = 0
            while (attempt < 2) {
                attempt++
                try {
                    return call(apiKey, m, bytes)
                } catch (e: GeminiHttpException) {
                    lastErr = e
                    if (e.code == 401 || e.code == 403 || e.code == 400) throw e
                    if (e.code == 404) break
                    coolDown[m] = System.currentTimeMillis() + 5 * 60 * 1000L
                    onStatus("Gemini is busy ($m). Trying again...")
                    if (attempt < 2) Thread.sleep(3000)
                } catch (e: SocketTimeoutException) {
                    lastErr = e
                    coolDown[m] = System.currentTimeMillis() + 5 * 60 * 1000L
                    onStatus("Gemini is slow ($m). Trying another model...")
                    break
                } catch (e: JSONException) {
                    lastErr = e
                    break
                } catch (e: IOException) {
                    lastErr = e
                    onStatus("Network hiccup. Trying again...")
                    Thread.sleep(2000)
                }
            }
        }
        throw lastErr ?: RuntimeException("Gemini failed")
    }

    private fun call(apiKey: String, model: String, bytes: ByteArray): JSONArray {
        val conn = URL("https://generativelanguage.googleapis.com/v1beta/models/$model:generateContent")
            .openConnection() as HttpURLConnection
        conn.requestMethod = "POST"
        conn.connectTimeout = 20000
        conn.readTimeout = 100000
        conn.doOutput = true
        conn.setRequestProperty("Content-Type", "application/json")
        conn.setRequestProperty("x-goog-api-key", apiKey)
        conn.outputStream.use { it.write(bytes) }

        val code = conn.responseCode
        val stream = if (code in 200..299) conn.inputStream else conn.errorStream
        val text = stream?.bufferedReader()?.use { it.readText() } ?: ""
        if (code !in 200..299) {
            throw GeminiHttpException(code, "Gemini error $code ($model): " + text.take(250))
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
