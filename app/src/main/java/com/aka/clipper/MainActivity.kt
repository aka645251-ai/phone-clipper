package com.aka.clipper

import android.app.Activity
import android.content.Intent
import android.graphics.Color
import android.os.Bundle
import android.os.Environment
import android.os.Handler
import android.os.Looper
import android.text.InputType
import android.view.ViewGroup
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.MediaController
import android.widget.ScrollView
import android.widget.TextView
import android.widget.VideoView
import com.yausername.youtubedl_android.YoutubeDL
import com.yausername.youtubedl_android.YoutubeDLRequest
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.Executors

class MainActivity : Activity() {

    private val worker = Executors.newSingleThreadExecutor()
    private val ui = Handler(Looper.getMainLooper())

    private lateinit var linkInput: EditText
    private lateinit var downloadBtn: Button
    private lateinit var logView: TextView
    private lateinit var videoView: VideoView

    private fun dp(v: Int): Int = (v * resources.displayMetrics.density).toInt()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val root = LinearLayout(this)
        root.orientation = LinearLayout.VERTICAL
        root.setPadding(dp(16), dp(36), dp(16), dp(16))
        root.setBackgroundColor(Color.parseColor("#0B1120"))

        val title = TextView(this)
        title.text = "Clipper - step 1: download"
        title.textSize = 20f
        title.setTextColor(Color.WHITE)

        linkInput = EditText(this)
        linkInput.hint = "Paste YouTube link"
        linkInput.setHintTextColor(Color.GRAY)
        linkInput.setTextColor(Color.WHITE)
        linkInput.inputType = InputType.TYPE_TEXT_VARIATION_URI
        linkInput.setSingleLine(true)

        downloadBtn = Button(this)
        downloadBtn.text = "Download video"
        downloadBtn.setOnClickListener { startDownload() }

        val ipBtn = Button(this)
        ipBtn.text = "Check my IP"
        ipBtn.setOnClickListener { checkIp() }

        videoView = VideoView(this)

        logView = TextView(this)
        logView.textSize = 13f
        logView.setTextColor(Color.parseColor("#94A3B8"))

        val scroll = ScrollView(this)
        scroll.addView(logView)

        root.addView(title)
        root.addView(linkInput)
        root.addView(downloadBtn)
        root.addView(ipBtn)
        root.addView(
            videoView,
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(300))
        )
        root.addView(
            scroll,
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f)
        )
        setContentView(root)

        val initErr = ClipApp.initError
        if (initErr != null) {
            log("Init error: $initErr")
        } else {
            log("Ready. Tip: share a YouTube link to this app, or paste it above.")
        }

        handleShare(intent)
    }

    override fun onNewIntent(intent: Intent?) {
        super.onNewIntent(intent)
        handleShare(intent)
    }

    private fun handleShare(i: Intent?) {
        if (i != null && i.action == Intent.ACTION_SEND) {
            val text = i.getStringExtra(Intent.EXTRA_TEXT)
            if (!text.isNullOrBlank()) {
                linkInput.setText(text.trim())
                log("Link received from share.")
            }
        }
    }

    private fun log(msg: String) {
        ui.post { logView.append(msg + "\n") }
    }

    private fun checkIp() {
        log("Checking IP...")
        Thread {
            try {
                val conn = URL("https://api.ipify.org").openConnection() as HttpURLConnection
                conn.connectTimeout = 8000
                conn.readTimeout = 8000
                val ip = conn.inputStream.bufferedReader().use { it.readText() }
                log("Your IP right now: $ip")
            } catch (e: Exception) {
                log("IP check failed: ${e.message}")
            }
        }.start()
    }

    private fun startDownload() {
        val url = linkInput.text.toString().trim()
        if (url.isEmpty()) {
            log("Paste a link first.")
            return
        }
        if (ClipApp.initError != null) {
            log("Cannot download, init failed: ${ClipApp.initError}")
            return
        }

        downloadBtn.isEnabled = false
        log("Downloading... this can take a few minutes. Keep the app open.")

        worker.execute {
            try {
                val dir = File(getExternalFilesDir(Environment.DIRECTORY_MOVIES), "source")
                dir.mkdirs()

                val request = YoutubeDLRequest(url)
                request.addOption("--no-playlist")
                request.addOption("--no-mtime")
                request.addOption(
                    "-f",
                    "bv*[height<=1080][ext=mp4]+ba[ext=m4a]/b[height<=1080][ext=mp4]/b"
                )
                request.addOption("--merge-output-format", "mp4")
                request.addOption("-o", dir.absolutePath + "/%(id)s.%(ext)s")

                YoutubeDL.getInstance().execute(request)

                val file = dir.listFiles()
                    ?.filter { it.isFile && it.extension == "mp4" }
                    ?.maxByOrNull { it.lastModified() }

                if (file == null) {
                    log("Download finished but no mp4 file was found.")
                } else {
                    val mb = file.length() / (1024 * 1024)
                    log("Done: ${file.name} (${mb} MB)")
                    ui.post {
                        videoView.setVideoPath(file.absolutePath)
                        videoView.setMediaController(MediaController(this))
                        videoView.start()
                    }
                }
            } catch (e: Exception) {
                val m = (e.message ?: e.toString())
                log("FAILED: " + m.take(700))
            } finally {
                ui.post { downloadBtn.isEnabled = true }
            }
        }
    }
}
