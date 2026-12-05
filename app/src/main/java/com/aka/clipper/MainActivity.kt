package com.aka.clipper

import android.app.Activity
import android.app.AlertDialog
import android.content.ContentValues
import android.content.Intent
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.os.Handler
import android.os.Looper
import android.provider.MediaStore
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.MediaController
import android.widget.ProgressBar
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

    // Theme
    private val bgColor = Color.parseColor("#0B1120")
    private val cardColor = Color.parseColor("#141D2F")
    private val fieldColor = Color.parseColor("#1E2A44")
    private val btnColor = Color.parseColor("#253145")
    private val accent = Color.parseColor("#38BDF8")
    private val accentDeep = Color.parseColor("#0EA5E9")
    private val textMain = Color.parseColor("#F1F5F9")
    private val textSub = Color.parseColor("#8FA3BF")

    private lateinit var linkInput: EditText
    private lateinit var downloadBtn: Button
    private lateinit var findBtn: Button
    private lateinit var exportBtn: Button
    private lateinit var progressBar: ProgressBar
    private lateinit var statusText: TextView
    private lateinit var logView: TextView
    private lateinit var videoView: VideoView

    private var sourceUri: Uri? = null
    private var meta: VideoMeta? = null
    private var plans: List<ClipPlan> = emptyList()
    private var totalClips = 1

    private fun dp(v: Int): Int = (v * resources.displayMetrics.density).toInt()

    private fun fmt(sec: Int): String = String.format("%d:%02d", sec / 60, sec % 60)

    private fun rounded(color: Int, radiusDp: Int): GradientDrawable {
        val g = GradientDrawable()
        g.setColor(color)
        g.cornerRadius = dp(radiusDp).toFloat()
        return g
    }

    private fun card(): LinearLayout {
        val c = LinearLayout(this)
        c.orientation = LinearLayout.VERTICAL
        c.background = rounded(cardColor, 18)
        c.setPadding(dp(14), dp(12), dp(14), dp(14))
        return c
    }

    private fun stepLabel(text: String): TextView {
        val t = TextView(this)
        t.text = text
        t.textSize = 11f
        t.setTypeface(null, Typeface.BOLD)
        t.letterSpacing = 0.12f
        t.setTextColor(accent)
        return t
    }

    private fun makeButton(label: String, primary: Boolean, action: () -> Unit): Button {
        val b = Button(this)
        b.text = label
        b.setAllCaps(false)
        b.textSize = 15f
        b.setTextColor(Color.WHITE)
        b.background = if (primary) rounded(accentDeep, 14) else rounded(btnColor, 14)
        b.setPadding(dp(16), dp(12), dp(16), dp(12))
        b.stateListAnimator = null
        b.setOnClickListener { action() }
        return b
    }

    private fun lp(w: Int, h: Int, topDp: Int = 0): LinearLayout.LayoutParams {
        val p = LinearLayout.LayoutParams(w, h)
        p.topMargin = dp(topDp)
        return p
    }

    private fun space(h: Int): View {
        val v = View(this)
        v.layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(h))
        return v
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val root = LinearLayout(this)
        root.orientation = LinearLayout.VERTICAL
        root.setPadding(dp(16), dp(28), dp(16), dp(24))

        root.addView(buildHeader())
        root.addView(space(14))
        root.addView(buildLinkCard())
        root.addView(space(12))
        root.addView(buildClipCard())
        root.addView(space(12))
        root.addView(buildProgressCard())
        root.addView(space(12))
        root.addView(buildVideoCard())
        root.addView(space(10))
        root.addView(buildLogCard())

        val scroll = ScrollView(this)
        scroll.setBackgroundColor(bgColor)
        scroll.addView(root)
        setContentView(scroll)

        val initErr = ClipApp.initError
        if (initErr != null) {
            log("Init error: $initErr")
            status("App init failed.")
        } else {
            log("Ready. Paste a link above, share a link to the app, or pick a video from the phone.")
            status("Ready.")
        }

        handleShare(intent)
    }

    private fun buildHeader(): View {
        val head = LinearLayout(this)
        head.orientation = LinearLayout.HORIZONTAL
        head.gravity = Gravity.CENTER_VERTICAL

        val col = LinearLayout(this)
        col.orientation = LinearLayout.VERTICAL

        val title = TextView(this)
        title.text = "Clipper"
        title.textSize = 24f
        title.setTypeface(null, Typeface.BOLD)
        title.setTextColor(textMain)
        col.addView(title)

        val sub = TextView(this)
        sub.text = "Download · find moments · cut 9:16"
        sub.textSize = 12f
        sub.setTextColor(textSub)
        col.addView(sub)

        val settingsBtn = Button(this)
        settingsBtn.text = "Settings"
        settingsBtn.setAllCaps(false)
        settingsBtn.textSize = 12f
        settingsBtn.setTextColor(accent)
        settingsBtn.background = rounded(Color.parseColor("#1B2440"), 12)
        settingsBtn.setPadding(dp(14), dp(6), dp(14), dp(6))
        settingsBtn.stateListAnimator = null
        settingsBtn.setOnClickListener { openSettings() }

        head.addView(
            col,
            LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        )
        head.addView(settingsBtn)
        return head
    }

    private fun buildLinkCard(): View {
        val c = card()
        c.addView(stepLabel("STEP 1 · GET THE VIDEO"))

        linkInput = EditText(this)
        linkInput.hint = "Paste a YouTube link"
        linkInput.setHintTextColor(textSub)
        linkInput.setTextColor(textMain)
        linkInput.inputType = InputType.TYPE_TEXT_VARIATION_URI
        linkInput.setSingleLine(true)
        linkInput.background = rounded(fieldColor, 12)
        linkInput.setPadding(dp(12), dp(11), dp(12), dp(11))
        c.addView(
            linkInput,
            lp(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, 10)
        )

        downloadBtn = makeButton("1. Download video", true) { startDownload() }
        c.addView(
            downloadBtn,
            lp(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, 10)
        )

        val pickBtn = makeButton("1b. Or pick a video from phone", false) { pickVideo() }
        c.addView(
            pickBtn,
            lp(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, 8)
        )
        return c
    }

    private fun buildClipCard(): View {
        val c = card()
        c.addView(stepLabel("STEP 2 & 3 · FIND AND CUT CLIPS"))

        findBtn = makeButton("2. Find best moments", true) { findClips() }
        c.addView(
            findBtn,
            lp(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, 10)
        )

        exportBtn = makeButton("3. Export 9:16 clips", false) { exportAll() }
        c.addView(
            exportBtn,
            lp(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, 8)
        )
        return c
    }

    private fun buildProgressCard(): View {
        val c = card()

        progressBar = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal)
        progressBar.max = 100
        progressBar.progress = 0
        progressBar.progressTintList = ColorStateList.valueOf(accent)
        progressBar.progressBackgroundTintList = ColorStateList.valueOf(btnColor)
        c.addView(
            progressBar,
            lp(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        )

        statusText = TextView(this)
        statusText.text = "Ready."
        statusText.textSize = 13f
        statusText.setTextColor(textMain)
        c.addView(
            statusText,
            lp(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, 6)
        )
        return c
    }

    private fun buildVideoCard(): View {
        val c = LinearLayout(this)
        c.background = rounded(Color.BLACK, 18)
        videoView = VideoView(this)
        c.addView(
            videoView,
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(240))
        )
        return c
    }

    private fun buildLogCard(): View {
        val c = card()
        logView = TextView(this)
        logView.textSize = 12f
        logView.setTextColor(textSub)
        logView.setLineSpacing(dp(2).toFloat(), 1f)
        c.addView(logView)
        return c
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

    private fun status(msg: String) {
        ui.post { statusText.text = msg }
    }

    private fun progressTo(percent: Int) {
        ui.post {
            progressBar.isIndeterminate = false
            progressBar.progress = percent.coerceIn(0, 100)
        }
    }

    private fun progressBusy() {
        ui.post { progressBar.isIndeterminate = true }
    }

    private fun progressIdle() {
        ui.post {
            progressBar.isIndeterminate = false
            progressBar.progress = 0
        }
    }

    // ---------- Settings ----------

    private fun openSettings() {
        val p = getSharedPreferences("clipper", MODE_PRIVATE)

        val box = LinearLayout(this)
        box.orientation = LinearLayout.VERTICAL
        box.setPadding(dp(24), dp(12), dp(24), 0)

        fun field(hintText: String, value: String): EditText {
            val e = EditText(this)
            e.hint = hintText
            e.setText(value)
            e.inputType = InputType.TYPE_CLASS_NUMBER
            e.setTextColor(textMain)
            e.setHintTextColor(textSub)
            e.background = rounded(fieldColor, 12)
            e.setPadding(dp(12), dp(11), dp(12), dp(11))
            box.addView(
                e,
                lp(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, 10)
            )
            return e
        }

        val lenField = field("Clip length in seconds (10 - 60)", p.getInt("clipLen", 35).toString())
        val maxField = field("Max clips per video (1 - 15)", p.getInt("maxClips", 8).toString())
        val heightField = field("Max video height (360 - 1080)", p.getInt("maxHeight", 1080).toString())

        AlertDialog.Builder(this)
            .setTitle("Settings")
            .setView(box)
            .setPositiveButton("Save") { _, _ ->
                val len = lenField.text.toString().trim().toIntOrNull()?.coerceIn(10, 60) ?: 35
                val max = maxField.text.toString().trim().toIntOrNull()?.coerceIn(1, 15) ?: 8
                val h = heightField.text.toString().trim().toIntOrNull()?.coerceIn(360, 1080) ?: 1080
                p.edit()
                    .putInt("clipLen", len)
                    .putInt("maxClips", max)
                    .putInt("maxHeight", h)
                    .apply()
                status("Settings saved: ${len}s clips, up to $max clips, max ${h}p.")
                log("Settings saved (clip ${len}s, max $max clips, ${h}p).")
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    // ---------- IP check ----------

    private fun checkIp() {
        status("Checking your IP...")
        log("Checking IP...")
        Thread {
            try {
                val conn = URL("https://api.ipify.org").openConnection() as HttpURLConnection
                conn.connectTimeout = 8000
                conn.readTimeout = 8000
                val ip = conn.inputStream.bufferedReader().use { it.readText() }
                log("Your IP right now: $ip")
                status("IP check done.")
            } catch (e: Exception) {
                log("IP check failed: ${e.message}")
                status("IP check failed.")
            }
        }.start()
    }

    // ---------- Step 1: get a video ----------

    private fun startDownload() {
        val url = linkInput.text.toString().trim()
        if (url.isEmpty()) {
            status("Paste a link first.")
            return
        }
        if (ClipApp.initError != null) {
            status("App init failed.")
            log("Cannot download, init failed: ${ClipApp.initError}")
            return
        }

        downloadBtn.isEnabled = false
        progressBusy()
        status("Connecting...")
        log("Downloading... this can take a few minutes. Keep the app open.")

        worker.execute {
            try {
                // The yt-dlp bundled with the library is old; YouTube changes
                // its rules every few months and an old yt-dlp gets 403/SABR
                // errors. Update it once, before the first download.
                if (!ClipApp.ytDlpUpdated) {
                    status("Updating the YouTube tool (first download only)...")
                    log("Updating yt-dlp (first download only)...")
                    val st = YoutubeDL.getInstance()
                        .updateYoutubeDL(applicationContext, YoutubeDL.UpdateChannel.STABLE)
                    ClipApp.ytDlpUpdated = true
                    log("yt-dlp update: $st")
                }

                val maxH = getSharedPreferences("clipper", MODE_PRIVATE)
                    .getInt("maxHeight", 1080)

                val dir = File(getExternalFilesDir(Environment.DIRECTORY_MOVIES), "source")
                dir.mkdirs()

                val request = YoutubeDLRequest(url)
                request.addOption("--no-playlist")
                request.addOption("--no-mtime")
                request.addOption(
                    "-f",
                    "bv*[height<=$maxH][ext=mp4]+ba[ext=m4a]/b[height<=$maxH][ext=mp4]/b"
                )
                request.addOption("--merge-output-format", "mp4")
                request.addOption("-o", dir.absolutePath + "/%(id)s.%(ext)s")

                // Library API: execute(request, processId, callback(progress, eta, line))
                YoutubeDL.getInstance().execute(
                    request,
                    "download",
                    { p, eta, _ ->
                        val pct = p.toInt()
                        progressTo(pct)
                        status(if (eta > 0) "Downloading: $pct% (about ${eta}s left)" else "Downloading: $pct%")
                    }
                )

                val file = dir.listFiles()
                    ?.filter { it.isFile && it.extension == "mp4" }
                    ?.maxByOrNull { it.lastModified() }

                if (file == null) {
                    progressIdle()
                    status("Download finished, but no video file was found.")
                    log("Download finished but no mp4 file was found.")
                } else {
                    val mb = file.length() / (1024 * 1024)
                    log("Done: ${file.name} (${mb} MB)")
                    progressTo(100)
                    status("Video ready (${mb} MB). Next: 2. Find best moments.")
                    useSource(Uri.fromFile(file))
                }
            } catch (e: Exception) {
                progressIdle()
                val m = (e.message ?: e.toString())
                log("FAILED: " + m.take(700))
                status("Download failed. See the log below.")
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
        status("Video ready. Next: 2. Find best moments.")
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
            status("Download or pick a video first.")
            return
        }
        findBtn.isEnabled = false
        progressBusy()
        status("Listening for the loudest moments...")
        log("Analyzing audio... about a minute for a 20 minute video.")

        worker.execute {
            try {
                val m = readMeta(src)
                meta = m
                log("Video: ${m.width}x${m.height}, ${fmt(m.durationSec)} long")

                val rms = AudioEnergy.rmsPerSecond(this, src)
                if (rms.isEmpty()) {
                    progressIdle()
                    status("No audio track found in this video.")
                    log("No audio track found in this video.")
                } else {
                    val p = getSharedPreferences("clipper", MODE_PRIVATE)
                    val maxClips = p.getInt("maxClips", 8)
                    val clipLen = p.getInt("clipLen", 35)
                    val result = ClipPlanner.plan(rms, m.durationSec, maxClips, clipLen)
                    plans = result
                    if (result.isEmpty()) {
                        progressIdle()
                        status("No strong moments found.")
                        log("No strong moments found.")
                    } else {
                        progressTo(100)
                        status("Found ${result.size} moments. Next: 3. Export 9:16 clips.")
                        log("Found ${result.size} moments (each about ${clipLen}s):")
                        result.forEachIndexed { idx, cp ->
                            log("  Clip ${idx + 1}: ${fmt(cp.startSec)} - ${fmt(cp.endSec)}  (score ${"%.2f".format(cp.score)})")
                        }
                    }
                }
            } catch (e: Exception) {
                progressIdle()
                log("Analysis failed: " + (e.message ?: e.toString()).take(500))
                status("Analysis failed. See the log below.")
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
            status("Run \"2. Find best moments\" first.")
            return
        }
        exportBtn.isEnabled = false
        totalClips = plans.size
        progressTo(0)
        val outDir = File(getExternalFilesDir(Environment.DIRECTORY_MOVIES), "clips")
        outDir.mkdirs()
        exportNext(0, src, m, outDir, System.currentTimeMillis())
    }

    private fun exportNext(index: Int, src: Uri, m: VideoMeta, outDir: File, stamp: Long) {
        if (index >= totalClips) {
            progressTo(100)
            status("All $totalClips clips exported. Gallery: Movies/Clipper.")
            log("All clips exported. Look in the gallery, folder Movies/Clipper.")
            exportBtn.isEnabled = true
            return
        }
        val plan = plans[index]
        progressTo(index * 100 / totalClips)
        status("Exporting clip ${index + 1} of $totalClips (${fmt(plan.startSec)} - ${fmt(plan.endSec)})...")
        log("Exporting clip ${index + 1} of $totalClips...")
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
                    status("Clip ${index + 1} failed, continuing with the rest.")
                }
                exportNext(index + 1, src, m, outDir, stamp)
            }
        } catch (e: Exception) {
            log("Export crashed: " + (e.message ?: e.toString()).take(400))
            status("Export crashed. See the log below.")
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
