package com.aka.clipper

import android.app.Activity
import android.content.ContentValues
import android.content.Intent
import android.graphics.Color
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.os.Handler
import android.os.Looper
import android.provider.MediaStore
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

    private data class VideoMeta(val width: Int, val height: Int, val durationSec: Int)

    private val worker = Executors.newSingleThreadExecutor()
    private val ui = Handler(Looper.getMainLooper())

    private lateinit var linkInput: EditText
    private lateinit var downloadBtn: Button
    private lateinit var findBtn: Button
    private lateinit var exportBtn: Button
    private lateinit var logView: TextView
    private lateinit var videoView: VideoView

    private var sourceUri: Uri? = null
    private var meta: VideoMeta? = null
    private var plans: List<ClipPlan> = emptyList()

    private fun dp(v: Int): Int = (v * resources.displayMetrics.density).toInt()

    private fun fmt(sec: Int): String = String.format("%d:%02d", sec / 60, sec % 60)

    private fun makeButton(label: String, action: () -> Unit): Button {
        val b = Button(this)
        b.text = label
        b.setOnClickListener { action() }
        return b
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val root = LinearLayout(this)
        root.orientation = LinearLayout.VERTICAL
        root.setPadding(dp(16), dp(36), dp(16), dp(24))

        val title = TextView(this)
        title.text = "Clipper - download, find moments, cut 9:16"
        title.textSize = 18f
        title.setTextColor(Color.WHITE)

        linkInput = EditText(this)
        linkInput.hint = "Paste YouTube link"
        linkInput.setHintTextColor(Color.GRAY)
        linkInput.setTextColor(Color.WHITE)
        linkInput.inputType = InputType.TYPE_TEXT_VARIATION_URI
        linkInput.setSingleLine(true)

        downloadBtn = makeButton("1. Download video") { startDownload() }
        val pickBtn = makeButton("1b. Or pick a video from phone") { pickVideo() }
        findBtn = makeButton("2. Find best moments") { findClips() }
        exportBtn = makeButton("3. Export 9:16 clips") { exportAll() }
        val ipBtn = makeButton("Check my IP") { checkIp() }

        videoView = VideoView(this)

        logView = TextView(this)
        logView.textSize = 13f
        logView.setTextColor(Color.parseColor("#94A3B8"))

        root.addView(title)
        root.addView(linkInput)
        root.addView(downloadBtn)
        root.addView(pickBtn)
        root.addView(findBtn)
        root.addView(exportBtn)
        root.addView(ipBtn)
        root.addView(
            videoView,
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(260))
        )
        root.addView(logView)

        val scroll = ScrollView(this)
        scroll.setBackgroundColor(Color.parseColor("#0B1120"))
        scroll.addView(root)
        setContentView(scroll)

        val initErr = ClipApp.initError
        if (initErr != null) {
            log("Init error: $initErr")
        } else {
            log("Ready. Share a YouTube link to this app, paste it above, or pick a video from the phone.")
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

    // ---------- IP check ----------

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

    // ---------- Step 1: get a video ----------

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
                // The yt-dlp bundled with the library is old; YouTube changes
                // its rules every few months and an old yt-dlp gets 403/SABR
                // errors. Update it once, before the first download.
                if (!ClipApp.ytDlpUpdated) {
                    log("Updating yt-dlp (first download only)...")
                    val status = YoutubeDL.getInstance()
                        .updateYoutubeDL(applicationContext, YoutubeDL.UpdateChannel.STABLE)
                    ClipApp.ytDlpUpdated = true
                    log("yt-dlp update: $status")
                }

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
                    useSource(Uri.fromFile(file))
                }
            } catch (e: Exception) {
                val m = (e.message ?: e.toString())
                log("FAILED: " + m.take(700))
            } finally {
                ui.post { downloadBtn.isEnabled = true }
            }
        }
    }

    private fun pickVideo() {
        val i = Intent(Intent.ACTION_OPEN_DOCUMENT)
        i.addCategory(Intent.CATEGORY_OPENABLE)
        i.type = "video/*"
        startActivityForResult(i, 42)
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == 42 && resultCode == RESULT_OK && data?.data != null) {
            log("Video picked.")
            useSource(data.data!!)
        }
    }

    private fun useSource(uri: Uri) {
        sourceUri = uri
        meta = null
        plans = emptyList()
        ui.post {
            videoView.setVideoURI(uri)
            videoView.setMediaController(MediaController(this))
            videoView.seekTo(1)
        }
        log("Source ready. Next: tap \"2. Find best moments\".")
    }

    private fun readMeta(uri: Uri): VideoMeta {
        val r = MediaMetadataRetriever()
        try {
            r.setDataSource(this, uri)
            var w = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)?.toIntOrNull() ?: 1920
            var h = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)?.toIntOrNull() ?: 1080
            val rot = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION)?.toIntOrNull() ?: 0
            if (rot == 90 || rot == 270) {
                val t = w
                w = h
                h = t
            }
            val ms = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L
            return VideoMeta(w, h, (ms / 1000L).toInt())
        } finally {
            r.release()
        }
    }

    // ---------- Step 2: find moments ----------

    private fun findClips() {
        val src = sourceUri
        if (src == null) {
            log("Download or pick a video first.")
            return
        }
        findBtn.isEnabled = false
        log("Analyzing audio... about a minute for a 20 minute video.")

        worker.execute {
            try {
                val m = readMeta(src)
                meta = m
                log("Video: ${m.width}x${m.height}, ${fmt(m.durationSec)} long")

                val rms = AudioEnergy.rmsPerSecond(this, src)
                if (rms.isEmpty()) {
                    log("No audio track found in this video.")
                } else {
                    val result = ClipPlanner.plan(rms, m.durationSec, 8)
                    plans = result
                    if (result.isEmpty()) {
                        log("No strong moments found.")
                    } else {
                        log("Found ${result.size} moments:")
                        result.forEachIndexed { idx, p ->
                            log("  Clip ${idx + 1}: ${fmt(p.startSec)} - ${fmt(p.endSec)}  (score ${"%.2f".format(p.score)})")
                        }
                        log("Next: tap \"3. Export 9:16 clips\".")
                    }
                }
            } catch (e: Exception) {
                log("Analysis failed: " + (e.message ?: e.toString()).take(500))
            } finally {
                ui.post { findBtn.isEnabled = true }
            }
        }
    }

    // ---------- Step 3: export ----------

    private fun exportAll() {
        val src = sourceUri
        val m = meta
        if (src == null || m == null || plans.isEmpty()) {
            log("Run \"2. Find best moments\" first.")
            return
        }
        exportBtn.isEnabled = false
        val outDir = File(getExternalFilesDir(Environment.DIRECTORY_MOVIES), "clips")
        outDir.mkdirs()
        exportNext(0, src, m, outDir, System.currentTimeMillis())
    }

    private fun exportNext(index: Int, src: Uri, m: VideoMeta, outDir: File, stamp: Long) {
        if (index >= plans.size) {
            log("All clips exported. Look in the gallery, folder Movies/Clipper.")
            exportBtn.isEnabled = true
            return
        }
        val plan = plans[index]
        log("Exporting clip ${index + 1} of ${plans.size}...")
        val out = File(outDir, "clip_${stamp}_${index + 1}.mp4")

        try {
            ClipExporter(this).export(src, plan, m.width, m.height, out) { ok, err ->
                if (ok) {
                    log("Clip ${index + 1} done (${out.length() / (1024 * 1024)} MB).")
                    videoView.setVideoPath(out.absolutePath)
                    videoView.start()
                    worker.execute {
                        val saved = saveToGallery(out)
                        if (!saved) log("(could not copy clip ${index + 1} to the gallery)")
                    }
                } else {
                    log("Clip ${index + 1} failed: " + err.take(400))
                }
                exportNext(index + 1, src, m, outDir, stamp)
            }
        } catch (e: Exception) {
            log("Export crashed: " + (e.message ?: e.toString()).take(400))
            exportBtn.isEnabled = true
        }
    }

    private fun saveToGallery(file: File): Boolean {
        if (Build.VERSION.SDK_INT < 29) return false
        return try {
            val values = ContentValues()
            values.put(MediaStore.Video.Media.DISPLAY_NAME, file.name)
            values.put(MediaStore.Video.Media.MIME_TYPE, "video/mp4")
            values.put(MediaStore.Video.Media.RELATIVE_PATH, "Movies/Clipper")
            val uri = contentResolver.insert(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, values)
                ?: return false
            contentResolver.openOutputStream(uri)?.use { out ->
                file.inputStream().use { it.copyTo(out) }
            }
            true
        } catch (e: Exception) {
            false
        }
    }
}
