package com.aka.clipper

import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.InetAddress
import java.net.ServerSocket
import java.net.URL
import java.net.URLDecoder
import java.net.URLEncoder

/**
 * Google sign-in for a "Web application" OAuth client, using a tiny local web server on the phone
 * as the redirect target (http://127.0.0.1:8765/). Gives us a refresh token, like Make.com does.
 */
object YouTubeAuth {

    const val PORT = 8765
    const val REDIRECT = "http://127.0.0.1:8765/"
    private const val SCOPE = "https://www.googleapis.com/auth/youtube.upload"

    private fun enc(s: String): String = URLEncoder.encode(s, "UTF-8")

    fun authUrl(clientId: String): String =
        "https://accounts.google.com/o/oauth2/v2/auth" +
            "?client_id=" + enc(clientId) +
            "&redirect_uri=" + enc(REDIRECT) +
            "&response_type=code" +
            "&scope=" + enc(SCOPE) +
            "&access_type=offline" +
            "&prompt=consent"

    /** Must be started BEFORE the browser is opened. */
    fun startListener(): ServerSocket {
        val server = ServerSocket(PORT, 1, InetAddress.getByName("127.0.0.1"))
        server.soTimeout = 180000
        return server
    }

    fun waitForCode(server: ServerSocket): String {
        try {
            val socket = server.accept()
            val line = socket.getInputStream().bufferedReader().readLine() ?: ""
            val html = "<html><head><meta name='viewport' content='width=device-width,initial-scale=1'></head>" +
                "<body style='font-family:sans-serif;text-align:center;margin-top:25vh'>" +
                "<h2>Clipper is connected</h2><p>You can go back to the app now.</p></body></html>"
            val bytes = html.toByteArray()
            val out = socket.getOutputStream()
            out.write(
                ("HTTP/1.1 200 OK\r\nContent-Type: text/html; charset=utf-8\r\nContent-Length: " +
                    bytes.size + "\r\nConnection: close\r\n\r\n").toByteArray()
            )
            out.write(bytes)
            out.flush()
            socket.close()

            val query = line.substringAfter("GET ").substringBefore(" HTTP").substringAfter("?", "")
            val params = HashMap<String, String>()
            for (pair in query.split("&")) {
                if (pair.isEmpty()) continue
                val k = URLDecoder.decode(pair.substringBefore("="), "UTF-8")
                val v = URLDecoder.decode(pair.substringAfter("=", ""), "UTF-8")
                params[k] = v
            }
            val err = params["error"]
            if (err != null) throw RuntimeException("Google said: $err")
            return params["code"] ?: throw RuntimeException("No code came back from Google")
        } finally {
            server.close()
        }
    }

    private fun postForm(url: String, params: Map<String, String>): JSONObject {
        val body = params.entries.joinToString("&") { enc(it.key) + "=" + enc(it.value) }
        val conn = URL(url).openConnection() as HttpURLConnection
        conn.requestMethod = "POST"
        conn.doOutput = true
        conn.connectTimeout = 20000
        conn.readTimeout = 30000
        conn.setRequestProperty("Content-Type", "application/x-www-form-urlencoded")
        conn.outputStream.use { it.write(body.toByteArray()) }
        val code = conn.responseCode
        val stream = if (code in 200..299) conn.inputStream else conn.errorStream
        val text = stream?.bufferedReader()?.use { it.readText() } ?: ""
        if (code !in 200..299) throw RuntimeException("Google error $code: " + text.take(300))
        return JSONObject(text)
    }

    fun exchangeCode(clientId: String, clientSecret: String, code: String): String {
        val json = postForm(
            "https://oauth2.googleapis.com/token",
            mapOf(
                "code" to code,
                "client_id" to clientId,
                "client_secret" to clientSecret,
                "redirect_uri" to REDIRECT,
                "grant_type" to "authorization_code"
            )
        )
        val refresh = json.optString("refresh_token", "")
        if (refresh.isBlank()) {
            throw RuntimeException(
                "Google gave no refresh token. Remove Clipper at myaccount.google.com/permissions and connect again."
            )
        }
        return refresh
    }

    fun accessToken(clientId: String, clientSecret: String, refreshToken: String): String {
        val json = postForm(
            "https://oauth2.googleapis.com/token",
            mapOf(
                "client_id" to clientId,
                "client_secret" to clientSecret,
                "refresh_token" to refreshToken,
                "grant_type" to "refresh_token"
            )
        )
        return json.getString("access_token")
    }
}
