package com.aka.clipper

import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL

/** Uploads one video file to YouTube with the resumable upload API. */
object YouTubeUploader {

    /** publishAtIso: UTC time like 2026-12-07T12:30:00.000Z for a scheduled video, or null to publish now. */
    fun upload(
        accessToken: String,
        file: File,
        title: String,
        description: String,
        publishAtIso: String?,
        onProgress: (Int) -> Unit = {}
    ): String {
        val status = JSONObject().put("selfDeclaredMadeForKids", false)
        if (publishAtIso != null) {
            status.put("privacyStatus", "private").put("publishAt", publishAtIso)
        } else {
            status.put("privacyStatus", "public")
        }
        val meta = JSONObject()
            .put(
                "snippet",
                JSONObject()
                    .put("title", title.take(100))
                    .put("description", description)
                    .put("categoryId", "22")
            )
            .put("status", status)

        val init = URL("https://www.googleapis.com/upload/youtube/v3/videos?uploadType=resumable&part=snippet,status")
            .openConnection() as HttpURLConnection
        init.requestMethod = "POST"
        init.doOutput = true
        init.connectTimeout = 20000
        init.readTimeout = 30000
        init.setRequestProperty("Authorization", "Bearer $accessToken")
        init.setRequestProperty("Content-Type", "application/json; charset=UTF-8")
        init.setRequestProperty("X-Upload-Content-Length", file.length().toString())
        init.setRequestProperty("X-Upload-Content-Type", "video/mp4")
        init.outputStream.use { it.write(meta.toString().toByteArray()) }

        val initCode = init.responseCode
        if (initCode != 200) {
            val err = init.errorStream?.bufferedReader()?.use { it.readText() } ?: ""
            throw RuntimeException("YouTube refused to start the upload ($initCode): " + err.take(400))
        }
        val location = init.getHeaderField("Location")
            ?: throw RuntimeException("YouTube gave no upload address")

        val put = URL(location).openConnection() as HttpURLConnection
        put.requestMethod = "PUT"
        put.doOutput = true
        put.connectTimeout = 20000
        put.readTimeout = 600000
        put.setFixedLengthStreamingMode(file.length())
        put.setRequestProperty("Content-Type", "video/mp4")
        val total = maxOf(1L, file.length())
        var sent = 0L
        var lastPct = -1
        file.inputStream().use { input ->
            put.outputStream.use { out ->
                val buf = ByteArray(64 * 1024)
                while (true) {
                    val n = input.read(buf)
                    if (n < 0) break
                    out.write(buf, 0, n)
                    sent += n
                    val pct = (sent * 100 / total).toInt()
                    if (pct != lastPct) {
                        lastPct = pct
                        onProgress(pct)
                    }
                }
            }
        }

        val code = put.responseCode
        val stream = if (code in 200..299) put.inputStream else put.errorStream
        val text = stream?.bufferedReader()?.use { it.readText() } ?: ""
        if (code !in 200..299) {
            throw RuntimeException("Upload failed ($code): " + text.take(400))
        }
        return JSONObject(text).optString("id", "")
    }
}
