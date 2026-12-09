package com.aka.clipper

import android.app.Activity
import android.app.AlertDialog
import android.content.ClipboardManager
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.content.res.ColorStateList
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Outline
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
import android.view.ViewOutlineProvider
import android.widget.Button
import android.widget.EditText
import android.widget.HorizontalScrollView
import android.widget.ImageView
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
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Locale
import java.util.TimeZone
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

class MainActivity : Activity() {

    private data class VideoMeta(val width: Int, val height: Int, val durationSec: Int)

    private class ExportJob(
        val chosen: List<ClipPlan>,
        val src: Uri,
        val meta: VideoMeta,
        val outDir: File,
        val stamp: Long
    )

    /** One finished clip. `file` is what is shown/uploaded now (plain or with captions). */
    private class ClipItem(val index: Int, val plan: ClipPlan, val plainFile: File) {
        var file: File = plainFile
        var captions: List<Caption>? = null
        var styleIdx: Int = -1
        var thumb: Bitmap? = null
        var subView: TextView? = null
        var thumbView: ImageView? = null
    }

    // ---- colours ----
    private val bgColor = Color.parseColor("#0B0B10")
    private val cardColor = Color.parseColor("#16161E")
    private val fieldColor = Color.parseColor("#1F1F2A")
    private val mutedColor = Color.parseColor("#9CA3AF")
    private val accent1 = Color.parseColor("#7C3AED")
    private val accent2 = Color.parseColor("#EC4899")
    private val greenColor = Color.parseColor("#34D399")

    private val matchParent = ViewGroup.LayoutParams.MATCH_PARENT
    private val wrapContent = ViewGroup.LayoutParams.WRAP_CONTENT

    private val worker = Executors.newSingleThreadExecutor()
    private val ui = Handler(Looper.getMainLooper())
    private val prefs by lazy { getSharedPreferences("clipper", Context.MODE_PRIVATE) }

    // ---- views ----
    private lateinit var rootScroll: ScrollView
    private lateinit var linkInput: EditText
    private lateinit var getBtn: Button
    private lateinit var statusView: TextView
    private lateinit var progress: ProgressBar
    private lateinit var stepsBox: LinearLayout
    private val stepViews = ArrayList<TextView>()
    private val stepNames = listOf("Prepare audio", "Find moments + get video", "Cut clips")
    private lateinit var previewCard: LinearLayout
    private lateinit var videoView: VideoView
    private lateinit var infoCard: LinearLayout
    private lateinit var resultsCard: LinearLayout
    private lateinit var resultsContainer: LinearLayout
    private lateinit var uploadBtn: Button
    private lateinit var logView: TextView

    // ---- state ----
    private var srcUri: Uri? = null
    private var srcMeta: VideoMeta? = null
    private val clips = ArrayList<ClipItem>()
    private var okCount = 0

    // ---- small helpers ----

    private fun dp(v: Int): Int = (v * resources.displayMetrics.density).toInt()

    private fun fmt(sec: Int): String = String.format("%d:%02d", sec / 60, sec % 60)

    private fun rounded(color: Int, radiusDp: Int): GradientDrawable {
        val g = GradientDrawable()
        g.setColor(color)
        g.cornerRadius = dp(radiusDp).toFloat()
        return g
    }

    private fun gradient(radiusDp: Int): GradientDrawable {
        val g = GradientDrawable(GradientDrawable.Orientation.LEFT_RIGHT, intArrayOf(accent1, accent2))
        g.cornerRadius = dp(radiusDp).toFloat()
        return g
    }

    private fun tv(label: String, size: Float, color: Int, bold: Boolean = false): TextView {
        val t = TextView(this)
        t.text = label
        t.textSize = size
        t.setTextColor(color)
        if (bold) t.typeface = Typeface.DEFAULT_BOLD
        return t
    }

    private fun lp(w: Int, h: Int, top: Int = 0, bottom: Int = 0, weight: Float = 0f): LinearLayout.LayoutParams {
        val p = LinearLayout.LayoutParams(w, h, weight)
        p.topMargin = dp(top)
        p.bottomMargin = dp(bottom)
        return p
    }

    private fun card(): LinearLayout {
        val l = LinearLayout(this)
        l.orientation = LinearLayout.VERTICAL
        l.background = rounded(cardColor, 22)
        l.setPadding(dp(16), dp(16), dp(16), dp(16))
        return l
    }

    private fun roundOutline(radiusDp: Int): ViewOutlineProvider = object : ViewOutlineProvider() {
        override fun getOutline(view: View, outline: Outline) {
            outline.setRoundRect(0, 0, view.width, view.height, dp(radiusDp).toFloat())
        }
    }

    private fun primaryButton(label: String, action: () -> Unit): Button {
        val b = Button(this)
        b.text = label
        b.isAllCaps = false
        b.setTextColor(Color.WHITE)
        b.textSize = 16f
        b.typeface = Typeface.DEFAULT_BOLD
        b.background = gradient(16)
        b.setPadding(dp(16), dp(14), dp(16), dp(14))
        b.setOnClickListener { action() }
        return b
    }

    private fun ghostButton(label: String, action: () -> Unit): Button {
        val b = Button(this)
        b.text = label
        b.isAllCaps = false
        b.setTextColor(Color.WHITE)
        b.textSize = 15f
        b.background = rounded(fieldColor, 16)
        b.setPadding(dp(14), dp(14), dp(14), dp(14))
        b.setOnClickListener { action() }
        return b
    }

    private fun log(msg: String) {
        ui.post { logView.append(msg + "\n") }
    }

    private fun showDetails() {
        ui.post { logView.visibility = View.VISIBLE }
    }

    @Volatile private var mainStatus = ""
    @Volatile private var dlStatus = ""

    private fun renderStatus() {
        ui.post {
            statusView.text = if (dlStatus.isBlank()) mainStatus else mainStatus + "\n" + dlStatus
        }
    }

    private fun setStatus(msg: String) {
        mainStatus = msg
        renderStatus()
    }

    private fun setBusy(busy: Boolean, msg: String? = null) {
        ui.post {
            progress.visibility = if (busy) View.VISIBLE else View.GONE
            getBtn.isEnabled = !busy
            getBtn.alpha = if (busy) 0.5f else 1f
            rootScroll.keepScreenOn = busy
            if (!busy) dlStatus = ""
            if (msg != null) mainStatus = msg
            statusView.text = if (dlStatus.isBlank()) mainStatus else mainStatus + "\n" + dlStatus
        }
    }

    /** cur = index of the step running now (0..2); 3 = everything finished. */
    private fun setStep(cur: Int) {
        ui.post {
            stepsBox.visibility = View.VISIBLE
            for (i in stepViews.indices) {
                val t = stepViews[i]
                if (cur > i) {
                    t.text = "\\u2713  " + stepNames[i]
                    t.setTextColor(greenColor)
                } else if (cur == i) {
                    t.text = "\\u25CF  " + stepNames[i]
                    t.setTextColor(accent2)
                } else {
                    t.text = "\\u25CB  " + stepNames[i]
                    t.setTextColor(mutedColor)
                }
            }
        }
    }

    // ---- screen ----

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.statusBarColor = bgColor
        window.navigationBarColor = bgColor

        val root = LinearLayout(this)
        root.orientation = LinearLayout.VERTICAL
        root.setPadding(dp(18), dp(36), dp(18), dp(32))

        // header
        val header = LinearLayout(this)
        header.orientation = LinearLayout.HORIZONTAL
        header.gravity = Gravity.CENTER_VERTICAL
        val titleCol = LinearLayout(this)
        titleCol.orientation = LinearLayout.VERTICAL
        titleCol.addView(tv("आकाश क्लिप", 30f, Color.WHITE, true))
        titleCol.addView(tv("Paste a link. Get finished clips.", 13f, mutedColor))
        val gear = tv("\\u2699", 26f, Color.WHITE)
        gear.setPadding(dp(14), dp(8), dp(4), dp(8))
        gear.setOnClickListener { showSettings() }
        header.addView(titleCol, lp(0, wrapContent, weight = 1f))
        header.addView(gear)
        root.addView(header, lp(matchParent, wrapContent, bottom = 18))

        // link card
        val linkCard = card()
        linkInput = EditText(this)
        linkInput.hint = "Paste YouTube link"
        linkInput.setHintTextColor(mutedColor)
        linkInput.setTextColor(Color.WHITE)
        linkInput.textSize = 15f
        linkInput.inputType = InputType.TYPE_TEXT_VARIATION_URI
        linkInput.setSingleLine(true)
        linkInput.background = rounded(fieldColor, 14)
        linkInput.setPadding(dp(16), dp(14), dp(16), dp(14))
        linkCard.addView(linkInput, lp(matchParent, wrapContent, bottom = 12))

        val btnRow = LinearLayout(this)
        btnRow.orientation = LinearLayout.HORIZONTAL
        val pasteBtn = ghostButton("Paste") { pasteLink() }
        getBtn = primaryButton("Create clips") { createClips() }
        val getParams = lp(0, wrapContent, weight = 2f)
        getParams.leftMargin = dp(10)
        btnRow.addView(pasteBtn, lp(0, wrapContent, weight = 1f))
        btnRow.addView(getBtn, getParams)
        linkCard.addView(btnRow)

        progress = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal)
        progress.isIndeterminate = true
        progress.indeterminateTintList = ColorStateList.valueOf(accent2)
        progress.visibility = View.GONE
        linkCard.addView(progress, lp(matchParent, wrapContent, top = 14))

        stepsBox = LinearLayout(this)
        stepsBox.orientation = LinearLayout.VERTICAL
        for (name in stepNames) {
            val t = tv("\\u25CB  $name", 14f, mutedColor)
            t.setPadding(0, dp(3), 0, dp(3))
            stepViews.add(t)
            stepsBox.addView(t)
        }
        stepsBox.visibility = View.GONE
        linkCard.addView(stepsBox, lp(matchParent, wrapContent, top = 10))

        statusView = tv("", 13f, mutedColor)
        linkCard.addView(statusView, lp(matchParent, wrapContent, top = 8))
        root.addView(linkCard, lp(matchParent, wrapContent, bottom = 14))

        // preview card
        previewCard = card()
        previewCard.setPadding(dp(8), dp(8), dp(8), dp(8))
        videoView = VideoView(this)
        videoView.outlineProvider = roundOutline(16)
        videoView.clipToOutline = true
        previewCard.addView(videoView, lp(matchParent, dp(260)))
        previewCard.visibility = View.GONE
        root.addView(previewCard, lp(matchParent, wrapContent, bottom = 14))

        // results card
        resultsCard = card()
        resultsCard.addView(tv("Your clips", 18f, Color.WHITE, true))
        resultsCard.addView(
            tv("Tap a clip to add captions. Press Save to put a clip in your gallery (Movies/Clipper).", 12f, mutedColor),
            lp(matchParent, wrapContent, top = 2, bottom = 12)
        )
        resultsContainer = LinearLayout(this)
        resultsContainer.orientation = LinearLayout.VERTICAL
        resultsCard.addView(resultsContainer)
        uploadBtn = primaryButton("Upload to YouTube") { showUploadDialog() }
        uploadBtn.visibility = View.GONE
        resultsCard.addView(uploadBtn, lp(matchParent, wrapContent, top = 6))
        resultsCard.visibility = View.GONE
        root.addView(resultsCard, lp(matchParent, wrapContent, bottom = 14))

        // how it works (empty state)
        infoCard = card()
        infoCard.addView(tv("How it works", 18f, Color.WHITE, true), lp(matchParent, wrapContent, bottom = 10))
        val infoLines = listOf(
            "1" to "Paste a YouTube link, or share it to Clipper from the YouTube app.",
            "2" to "Clipper downloads it and picks the best moments by itself.",
            "3" to "Tap any finished clip to add captions in your favourite style.",
            "4" to "Upload to YouTube now, or schedule one clip per day."
        )
        for (line in infoLines) {
            val r = LinearLayout(this)
            r.orientation = LinearLayout.HORIZONTAL
            r.gravity = Gravity.CENTER_VERTICAL
            val b = tv(line.first, 13f, Color.WHITE, true)
            b.gravity = Gravity.CENTER
            b.background = gradient(10)
            r.addView(b, LinearLayout.LayoutParams(dp(28), dp(28)))
            val txt = tv(line.second, 13f, mutedColor)
            val tp = lp(0, wrapContent, weight = 1f)
            tp.leftMargin = dp(12)
            r.addView(txt, tp)
            infoCard.addView(r, lp(matchParent, wrapContent, bottom = 10))
        }
        root.addView(infoCard, lp(matchParent, wrapContent, bottom = 14))

        // details
        val detailsToggle = tv("Details", 13f, mutedColor)
        detailsToggle.setPadding(0, dp(6), 0, dp(6))
        logView = tv("", 12f, mutedColor)
        logView.visibility = View.GONE
        detailsToggle.setOnClickListener {
            logView.visibility = if (logView.visibility == View.GONE) View.VISIBLE else View.GONE
        }
        root.addView(detailsToggle)
        root.addView(logView)

        rootScroll = ScrollView(this)
        rootScroll.setBackgroundColor(bgColor)
        rootScroll.addView(root)
        setContentView(rootScroll)

        val initErr = ClipApp.initError
        if (initErr != null) {
            setStatus("App setup failed. Open Details for the reason.")
            log("Init error: $initErr")
            showDetails()
        } else if ((prefs.getString("gemini_key", "") ?: "").isBlank()) {
            setStatus("First, add your Gemini key in Settings (top right).")
        } else {
            setStatus("Share a YouTube link to this app, or paste it here.")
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
                setStatus("Link received. Tap Create clips.")
            }
        }
    }

    private fun pasteLink() {
        val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        val t = cm.primaryClip?.getItemAt(0)?.coerceToText(this)?.toString()
        if (t.isNullOrBlank()) {
            setStatus("Clipboard is empty.")
        } else {
            linkInput.setText(t.trim())
        }
    }

    // ---- caption style chips (used inside the clip editor) ----

    private fun fillChips(row: LinearLayout, selectedIdx: Int, onPick: (Int) -> Unit) {
        row.removeAllViews()
        CAPTION_STYLES.forEachIndexed { i, st ->
            val chip = TextView(this)
            chip.text = st.name
            chip.textSize = 15f
            chip.setTextColor(st.textColor)
            chip.typeface = Typeface.create(st.family, if (st.bold) Typeface.BOLD else Typeface.NORMAL)
            val solid = Color.rgb(Color.red(st.boxColor), Color.green(st.boxColor), Color.blue(st.boxColor))
            val bg = rounded(solid, 12)
            if (i == selectedIdx) bg.setStroke(dp(3), accent2) else bg.setStroke(dp(1), Color.parseColor("#3A3F52"))
            chip.background = bg
            chip.setPadding(dp(16), dp(10), dp(16), dp(10))
            chip.setOnClickListener { onPick(i) }
            val p = lp(wrapContent, wrapContent)
            p.rightMargin = dp(10)
            row.addView(chip, p)
        }
    }

    // ---- settings ----

    private fun showSettings() {
        val box = LinearLayout(this)
        box.orientation = LinearLayout.VERTICAL
        box.setPadding(dp(20), dp(10), dp(20), dp(4))

        fun field(hint: String, value: String?, secret: Boolean = false): EditText {
            val f = EditText(this)
            f.hint = hint
            f.setText(value)
            f.setSingleLine(true)
            if (secret) f.inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
            f.setTextColor(Color.WHITE)
            f.setHintTextColor(mutedColor)
            return f
        }

        val keyField = field("Gemini API key", prefs.getString("gemini_key", ""))
        val modelField = field("Gemini model", prefs.getString("gemini_model", "gemini-flash-latest"))
        val ytIdField = field("YouTube OAuth client ID", prefs.getString("yt_client_id", ""))
        val ytSecretField = field("YouTube OAuth client secret", prefs.getString("yt_client_secret", ""), true)
        val connected = !(prefs.getString("yt_refresh", "") ?: "").isBlank()

        box.addView(keyField)
        box.addView(tv("Free key: aistudio.google.com/apikey", 12f, mutedColor), lp(matchParent, wrapContent, bottom = 12))
        box.addView(modelField)
        box.addView(tv("YouTube", 16f, Color.WHITE, true), lp(matchParent, wrapContent, top = 18, bottom = 4))
        box.addView(tv(if (connected) "Status: connected" else "Status: not connected", 12f, mutedColor))
        box.addView(ytIdField)
        box.addView(ytSecretField)
        box.addView(
            tv("In Google Cloud, add this redirect URI to the client: http://127.0.0.1:8765/", 11f, mutedColor),
            lp(matchParent, wrapContent, bottom = 8)
        )
        box.addView(ghostButton("Connect YouTube") {
            prefs.edit()
                .putString("yt_client_id", ytIdField.text.toString().trim())
                .putString("yt_client_secret", ytSecretField.text.toString().trim())
                .apply()
            connectYouTube()
        })
        box.addView(ghostButton("Update downloader (yt-dlp)") {
            setStatus("Updating the downloader...")
            worker.execute {
                updateYtDlp(true)
                setStatus("Downloader update finished. See Details.")
            }
        }, lp(matchParent, wrapContent, top = 12))
        box.addView(ghostButton("Check my IP") { checkIp() }, lp(matchParent, wrapContent, top = 8))

        AlertDialog.Builder(this)
            .setTitle("Settings")
            .setView(ScrollView(this).also { it.addView(box) })
            .setPositiveButton("Save") { _, _ ->
                prefs.edit()
                    .putString("gemini_key", keyField.text.toString().trim())
                    .putString("gemini_model", modelField.text.toString().trim())
                    .putString("yt_client_id", ytIdField.text.toString().trim())
                    .putString("yt_client_secret", ytSecretField.text.toString().trim())
                    .apply()
                setStatus("Settings saved.")
            }
            .setNegativeButton("Close", null)
            .show()
    }

    private fun checkIp() {
        setStatus("Checking IP...")
        Thread {
            try {
                val conn = URL("https://api.ipify.org").openConnection() as HttpURLConnection
                conn.connectTimeout = 8000
                conn.readTimeout = 8000
                val ip = conn.inputStream.bufferedReader().use { it.readText() }
                setStatus("Your IP right now: $ip")
                log("IP: $ip")
            } catch (e: Exception) {
                setStatus("IP check failed.")
                log("IP check failed: ${e.message}")
            }
        }.start()
    }

    /** Keeps yt-dlp fresh: YouTube changes often and an old yt-dlp stops working. */
    private fun updateYtDlp(force: Boolean) {
        val last = prefs.getLong("ytdlp_updated", 0L)
        if (!force && System.currentTimeMillis() - last < 12L * 3600L * 1000L) return
        try {
            setStatus("Updating the downloader...")
            val st = YoutubeDL.getInstance().updateYoutubeDL(applicationContext, YoutubeDL.UpdateChannel.STABLE)
            prefs.edit().putLong("ytdlp_updated", System.currentTimeMillis()).apply()
            log("yt-dlp update: $st")
        } catch (e: Exception) {
            log("yt-dlp update failed: " + (e.message ?: e.toString()).take(300))
        }
    }

    // ---- the whole pipeline, one tap ----

    private fun createClips() {
        val url = linkInput.text.toString().trim()
        if (url.isEmpty()) {
            setStatus("Paste a YouTube link first.")
            return
        }
        if (ClipApp.initError != null) {
            setStatus("App setup failed. Open Details for the reason.")
            log("Init error: ${ClipApp.initError}")
            showDetails()
            return
        }
        previewCard.visibility = View.GONE
        resultsCard.visibility = View.GONE
        infoCard.visibility = View.GONE
        resultsContainer.removeAllViews()
        clips.clear()
        uploadBtn.visibility = View.GONE
        setStep(0)
        setBusy(true, "Starting...")
        worker.execute { runPipeline(url) }
    }

    private fun downloadWithOptions(
        url: String, dir: File, outName: String, format: String, useAria: Boolean, merge: Boolean
    ) {
        val req = YoutubeDLRequest(url)
        req.addOption("--no-playlist")
        req.addOption("--no-mtime")
        req.addOption("-f", format)
        if (merge) req.addOption("--merge-output-format", "mp4")
        if (useAria) req.addOption("--downloader", "libaria2c.so")
        req.addOption("-o", dir.absolutePath + "/" + outName)
        YoutubeDL.getInstance().execute(req)
    }

    private fun newestFile(dir: File, marker: String, exts: Set<String>): File? =
        dir.listFiles()
            ?.filter { it.isFile && it.name.contains(marker) && it.extension in exts }
            ?.maxByOrNull { it.lastModified() }

    private fun runPipeline(url: String) {
        val running = AtomicBoolean(false)
        try {
            val dir = File(getExternalFilesDir(Environment.DIRECTORY_MOVIES), "source")
            dir.mkdirs()
            dir.listFiles()?.forEach {
                if (System.currentTimeMillis() - it.lastModified() > 2L * 86400000L) it.delete()
            }

            updateYtDlp(false)

            running.set(true)
            Thread {
                while (running.get()) {
                    val bytes = dir.listFiles()?.sumOf { it.length() } ?: 0L
                    dlStatus = "Downloaded so far: ${bytes / (1024 * 1024)} MB"
                    renderStatus()
                    try {
                        Thread.sleep(1000)
                    } catch (e: InterruptedException) {
                        break
                    }
                }
            }.start()

            // 1. the audio first: small and quick, enough to find the moments
            setStatus("Getting the audio...")
            downloadWithOptions(url, dir, "%(id)s_audio.%(ext)s", "ba[ext=m4a]/ba", false, false)
            val audio = newestFile(dir, "_audio.", setOf("m4a", "webm", "opus", "ogg", "aac", "mp3"))
            if (audio == null) {
                running.set(false)
                showDetails()
                setBusy(false, "Couldn't get the audio of this video.")
                return
            }
            val aUri = Uri.fromFile(audio)
            val durationSec = readMeta(aUri).durationSec
            log("Audio ready, the video is ${fmt(durationSec)} long")

            // 2. the video downloads in the background while Gemini listens to the audio
            val height = if (durationSec > 15 * 60) 720 else 1080
            val format = "bv*[height<=$height][ext=mp4]+ba[ext=m4a]/b[height<=$height][ext=mp4]/b"
            var videoError: Throwable? = null
            val vThread = Thread {
                try {
                    try {
                        downloadWithOptions(url, dir, "%(id)s_video.%(ext)s", format, ClipApp.aria2Ready, true)
                    } catch (e: Exception) {
                        if (!ClipApp.aria2Ready) throw e
                        log("Fast downloader failed, trying the normal way: " + (e.message ?: "").take(120))
                        downloadWithOptions(url, dir, "%(id)s_video.%(ext)s", format, false, true)
                    }
                } catch (t: Throwable) {
                    videoError = t
                }
            }
            vThread.start()

            setStep(1)
            setStatus("Finding the best moments...")
            val key = prefs.getString("gemini_key", "") ?: ""
            val model = (prefs.getString("gemini_model", "gemini-flash-latest") ?: "gemini-flash-latest")
                .ifBlank { "gemini-flash-latest" }

            var found: List<ClipPlan> = emptyList()
            if (key.isNotBlank()) {
                try {
                    found = MomentFinder.find(this, aUri, durationSec, key, model) { setStatus(it) }
                    log("Gemini found ${found.size} moments")
                } catch (e: Exception) {
                    log("Moment search failed: " + (e.message ?: e.toString()).take(300))
                }
            } else {
                log("No Gemini key saved, so moments come from loudness only.")
            }

            if (found.isEmpty()) {
                setStatus("Picking moments by loudness... about a minute")
                val rms = AudioEnergy.rmsPerSecond(this, aUri)
                found = ClipPlanner.plan(rms, durationSec, 8)
            }
            if (found.isEmpty()) {
                running.set(false)
                setBusy(false, "I couldn't find any good moments in this video.")
                return
            }

            setStatus("Moments found. Finishing the video download...")
            vThread.join()
            running.set(false)
            dlStatus = ""
            val vErr = videoError
            if (vErr != null) throw RuntimeException(vErr.message ?: vErr.toString())

            val file = newestFile(dir, "_video.", setOf("mp4", "mkv", "webm"))
            if (file == null) {
                showDetails()
                setBusy(false, "Download finished but no video file was found.")
                return
            }
            log("Downloaded ${file.name} (${file.length() / (1024 * 1024)} MB)")

            val uri = Uri.fromFile(file)
            val m = readMeta(uri)
            srcUri = uri
            srcMeta = m
            log("Video ${m.width}x${m.height}, ${fmt(m.durationSec)} long")
            ui.post { showPreview(uri) }

            setStep(2)
            val outDir = File(getExternalFilesDir(Environment.DIRECTORY_MOVIES), "clips")
            outDir.mkdirs()
            okCount = 0
            exportOne(0, ExportJob(found, uri, m, outDir, System.currentTimeMillis()))
        } catch (e: Exception) {
            running.set(false)
            val msg = (e.message ?: e.toString())
            log("FAILED: " + msg.take(1500))
            showDetails()
            val firstError = msg.lineSequence().firstOrNull { it.contains("ERROR") } ?: msg.lineSequence().firstOrNull() ?: msg
            setBusy(false, "Failed: " + firstError.take(160))
        }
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

    private fun makeThumb(file: File): Bitmap? {
        val r = MediaMetadataRetriever()
        return try {
            r.setDataSource(file.absolutePath)
            r.getFrameAtTime(1_000_000L, MediaMetadataRetriever.OPTION_CLOSEST_SYNC)
        } catch (e: Exception) {
            null
        } finally {
            r.release()
        }
    }

    private fun showPreview(uri: Uri) {
        previewCard.visibility = View.VISIBLE
        videoView.setVideoURI(uri)
        videoView.setMediaController(MediaController(this))
        videoView.seekTo(1)
    }

    private fun playInPreview(file: File) {
        previewCard.visibility = View.VISIBLE
        videoView.setVideoPath(file.absolutePath)
        videoView.start()
    }

    // ---- cutting the clips (plain, no captions), one after another ----

    /** Worker thread. */
    private fun exportOne(idx: Int, job: ExportJob) {
        if (idx >= job.chosen.size) {
            setStep(3)
            setBusy(false, "Done! $okCount clip(s) ready. Tap a clip to add captions, or press Save to keep it in your gallery.")
            return
        }
        val plan = job.chosen[idx]
        val out = File(job.outDir, "clip_${job.stamp}_${idx + 1}.mp4")
        setStatus("Cutting clip ${idx + 1} of ${job.chosen.size}...")
        ui.post { renderClip(idx, job, plan, out) }
    }

    /** Main thread (Transformer needs it). */
    private fun renderClip(idx: Int, job: ExportJob, plan: ClipPlan, out: File) {
        try {
            ClipExporter(this).export(
                job.src, plan, job.meta.width, job.meta.height, emptyList(), CAPTION_STYLES[0], out
            ) { ok, err ->
                if (ok) {
                    okCount++
                    log("Clip ${idx + 1} done (${out.length() / (1024 * 1024)} MB)")
                    val item = ClipItem(idx, plan, out)
                    clips.add(item)
                    if (idx == 0) playInPreview(out)
                    worker.execute {
                        item.thumb = makeThumb(out)
                        ui.post { addClipCard(item) }
                        exportOne(idx + 1, job)
                    }
                } else {
                    log("Clip ${idx + 1} failed: " + err.take(300))
                    worker.execute { exportOne(idx + 1, job) }
                }
            }
        } catch (e: Exception) {
            log("Export crashed: " + (e.message ?: e.toString()).take(300))
            worker.execute { exportOne(idx + 1, job) }
        }
    }

    // ---- clip cards ----

    private fun subtitleOf(item: ClipItem): String {
        val p = item.plan
        val score = if (p.score > 1f) "  \\u00B7  viral ${p.score.toInt()}/10" else ""
        val cap = if (item.styleIdx >= 0) "Captions: ${CAPTION_STYLES[item.styleIdx].name}" else "No captions yet"
        return "${fmt(p.startSec)} - ${fmt(p.endSec)}$score\n$cap"
    }

    private fun addClipCard(item: ClipItem) {
        resultsCard.visibility = View.VISIBLE
        uploadBtn.visibility = View.VISIBLE

        val row = LinearLayout(this)
        row.orientation = LinearLayout.HORIZONTAL
        row.gravity = Gravity.CENTER_VERTICAL
        row.background = rounded(fieldColor, 16)
        row.setPadding(dp(10), dp(10), dp(12), dp(10))

        val img = ImageView(this)
        img.scaleType = ImageView.ScaleType.CENTER_CROP
        img.outlineProvider = roundOutline(12)
        img.clipToOutline = true
        img.setBackgroundColor(cardColor)
        val th = item.thumb
        if (th != null) img.setImageBitmap(th)
        row.addView(img, LinearLayout.LayoutParams(dp(64), dp(114)))
        item.thumbView = img

        val col = LinearLayout(this)
        col.orientation = LinearLayout.VERTICAL
        val title = if (item.plan.hook.isBlank()) "Clip ${item.index + 1}" else item.plan.hook
        col.addView(tv(title, 15f, Color.WHITE, true))
        val sub = tv(subtitleOf(item), 12f, mutedColor)
        sub.setPadding(0, dp(4), 0, dp(6))
        col.addView(sub)
        col.addView(tv("Tap to edit captions  \\u203A", 12f, accent2, true))
        item.subView = sub
        val colParams = lp(0, wrapContent, weight = 1f)
        colParams.leftMargin = dp(12)
        row.addView(col, colParams)

        val saveChip = tv("Save", 13f, Color.WHITE, true)
        saveChip.background = gradient(12)
        saveChip.setPadding(dp(14), dp(8), dp(14), dp(8))
        saveChip.setOnClickListener { saveClipToGallery(item) }
        row.addView(saveChip)

        row.setOnClickListener { showClipEditor(item) }
        resultsContainer.addView(row, lp(matchParent, wrapContent, bottom = 10))
    }

    private fun refreshCard(item: ClipItem) {
        item.subView?.text = subtitleOf(item)
        val t = makeThumb(item.file)
        if (t != null) {
            item.thumb = t
            item.thumbView?.setImageBitmap(t)
        }
    }

    // ---- clip editor: caption styles ----

    private fun showClipEditor(item: ClipItem) {
        var chosen = if (item.styleIdx >= 0) item.styleIdx else prefs.getInt("style", 0).coerceIn(0, CAPTION_STYLES.size - 1)

        val box = LinearLayout(this)
        box.orientation = LinearLayout.VERTICAL
        box.setPadding(dp(16), dp(12), dp(16), dp(4))

        val vv = VideoView(this)
        vv.outlineProvider = roundOutline(16)
        vv.clipToOutline = true
        vv.setVideoPath(item.file.absolutePath)
        vv.setOnPreparedListener { mp -> mp.isLooping = true }
        vv.start()
        box.addView(vv, lp(matchParent, dp(330)))

        box.addView(tv("Caption style", 16f, Color.WHITE, true), lp(matchParent, wrapContent, top = 16, bottom = 8))
        val chipRow = LinearLayout(this)
        chipRow.orientation = LinearLayout.HORIZONTAL
        val chipScroll = HorizontalScrollView(this)
        chipScroll.isHorizontalScrollBarEnabled = false
        chipScroll.addView(chipRow)
        box.addView(chipScroll)

        lateinit var refresh: () -> Unit
        refresh = {
            fillChips(chipRow, chosen) { i ->
                chosen = i
                refresh()
            }
        }
        refresh()

        val dlg = AlertDialog.Builder(this)
            .setView(ScrollView(this).also { it.addView(box) })
            .setNegativeButton("Close", null)
            .create()

        box.addView(primaryButton("Add captions") {
            dlg.dismiss()
            applyCaptions(item, chosen)
        }, lp(matchParent, wrapContent, top = 16))
        box.addView(ghostButton("Save to my phone (gallery)") {
            dlg.dismiss()
            saveClipToGallery(item)
        }, lp(matchParent, wrapContent, top = 8))
        if (item.styleIdx >= 0) {
            box.addView(ghostButton("Remove captions") {
                dlg.dismiss()
                item.file = item.plainFile
                item.styleIdx = -1
                refreshCard(item)
                setStatus("Captions removed from clip ${item.index + 1}.")
            }, lp(matchParent, wrapContent, top = 8))
        }
        dlg.show()
    }

    private fun applyCaptions(item: ClipItem, styleIdx: Int) {
        val key = prefs.getString("gemini_key", "") ?: ""
        val model = (prefs.getString("gemini_model", "gemini-flash-latest") ?: "gemini-flash-latest")
            .ifBlank { "gemini-flash-latest" }
        val src = srcUri
        val m = srcMeta
        if (key.isBlank()) {
            setStatus("Add your Gemini key in Settings first, then try again.")
            return
        }
        if (src == null || m == null) {
            setStatus("The source video is gone. Create the clips again.")
            return
        }
        setBusy(true, "Writing captions for clip ${item.index + 1}...")
        worker.execute {
            try {
                var caps = item.captions
                if (caps == null) {
                    val wav = ClipAudio.wav16kMono(this, src, item.plan.startSec, item.plan.endSec)
                    caps = if (wav != null) GeminiCaptions.transcribe(key, model, wav) { setStatus(it) } else emptyList()
                    item.captions = caps
                }
                val finalCaps: List<Caption> = caps
                if (finalCaps.isEmpty()) {
                    setBusy(false, "No speech found in this clip, so there is nothing to caption.")
                } else {
                    val out = File(item.plainFile.parentFile, item.plainFile.nameWithoutExtension + "_cap${styleIdx}.mp4")
                    ui.post {
                        setStatus("Adding captions to the video...")
                        try {
                            ClipExporter(this).export(
                                src, item.plan, m.width, m.height, finalCaps, CAPTION_STYLES[styleIdx], out
                            ) { ok, err ->
                                if (ok) {
                                    item.file = out
                                    item.styleIdx = styleIdx
                                    prefs.edit().putInt("style", styleIdx).apply()
                                    refreshCard(item)
                                    playInPreview(out)
                                    setBusy(false, "Captions added to clip ${item.index + 1}.")
                                } else {
                                    log("Caption render failed: " + err.take(300))
                                    showDetails()
                                    setBusy(false, "Couldn't add captions. Open Details.")
                                }
                            }
                        } catch (e: Exception) {
                            log("Caption render crashed: " + (e.message ?: e.toString()).take(300))
                            showDetails()
                            setBusy(false, "Couldn't add captions. Open Details.")
                        }
                    }
                }
            } catch (e: Exception) {
                log("Captions failed: " + (e.message ?: e.toString()).take(400))
                showDetails()
                setBusy(false, "Couldn't write captions. Open Details.")
            }
        }
    }

    // ---- YouTube ----

    private fun connectYouTube() {
        val id = prefs.getString("yt_client_id", "") ?: ""
        val secret = prefs.getString("yt_client_secret", "") ?: ""
        if (id.isBlank() || secret.isBlank()) {
            setStatus("Enter the YouTube client ID and secret first.")
            return
        }
        setStatus("Opening Google sign-in...")
        Thread {
            try {
                val server = YouTubeAuth.startListener()
                ui.post {
                    startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(YouTubeAuth.authUrl(id))))
                }
                val code = YouTubeAuth.waitForCode(server)
                val refresh = YouTubeAuth.exchangeCode(id, secret, code)
                prefs.edit().putString("yt_refresh", refresh).apply()
                setStatus("YouTube connected. Now you can upload your clips.")
                log("YouTube connected")
            } catch (e: Exception) {
                setStatus("YouTube sign-in failed. Open Details.")
                log("YouTube sign-in failed: " + (e.message ?: e.toString()).take(400))
            }
        }.start()
    }

    private fun showUploadDialog() {
        if (clips.isEmpty()) return
        AlertDialog.Builder(this)
            .setTitle("Upload to YouTube")
            .setItems(
                arrayOf(
                    "Upload now (public)",
                    "Schedule: one clip per day at 6 PM, from tomorrow"
                )
            ) { _, which -> startUpload(which == 1) }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun publishTimes(n: Int): List<String> {
        val cal = Calendar.getInstance()
        cal.add(Calendar.DAY_OF_YEAR, 1)
        cal.set(Calendar.HOUR_OF_DAY, 18)
        cal.set(Calendar.MINUTE, 0)
        cal.set(Calendar.SECOND, 0)
        cal.set(Calendar.MILLISECOND, 0)
        val f = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss.000'Z'", Locale.US)
        f.timeZone = TimeZone.getTimeZone("UTC")
        val out = ArrayList<String>()
        for (i in 0 until n) {
            out.add(f.format(cal.time))
            cal.add(Calendar.DAY_OF_YEAR, 1)
        }
        return out
    }

    private fun startUpload(schedule: Boolean) {
        val id = prefs.getString("yt_client_id", "") ?: ""
        val secret = prefs.getString("yt_client_secret", "") ?: ""
        val refresh = prefs.getString("yt_refresh", "") ?: ""
        if (id.isBlank() || secret.isBlank() || refresh.isBlank()) {
            setStatus("Connect YouTube first (Settings, top right).")
            return
        }
        val items = clips.take(6)
        if (clips.size > 6) {
            log("YouTube allows about 6 uploads a day, so only the first 6 clips go now.")
        }
        setBusy(true, "Uploading to YouTube...")
        worker.execute {
            try {
                val token = YouTubeAuth.accessToken(id, secret, refresh)
                val times = if (schedule) publishTimes(items.size) else emptyList()
                var done = 0
                for (i in items.indices) {
                    val plan = items[i].plan
                    val file = items[i].file
                    val base = if (plan.hook.isBlank()) "Clip ${i + 1}" else plan.hook
                    val title = (base + " #shorts").take(100)
                    val description = base + "\n\n#shorts"
                    setStatus("Uploading clip ${i + 1} of ${items.size}...")
                    try {
                        val videoId = YouTubeUploader.upload(
                            token, file, title, description,
                            if (schedule) times[i] else null
                        )
                        done++
                        log("Uploaded clip ${i + 1}: https://youtu.be/$videoId")
                    } catch (e: Exception) {
                        log("Upload of clip ${i + 1} failed: " + (e.message ?: e.toString()).take(400))
                    }
                }
                val tail = if (schedule) " Scheduled one per day from tomorrow 6 PM." else ""
                setBusy(false, "Uploaded $done of ${items.size}.$tail Check YouTube Studio. If they show as Private, make them Public there.")
            } catch (e: Exception) {
                log("YouTube upload failed: " + (e.message ?: e.toString()).take(400))
                setBusy(false, "Upload failed. Open Details to see why.")
            }
        }
    }

    private fun saveClipToGallery(item: ClipItem) {
        setStatus("Saving clip ${item.index + 1} to your gallery...")
        worker.execute {
            val ok = saveToGallery(item.file)
            if (ok) {
                setStatus("Clip ${item.index + 1} saved. Open your gallery, folder Movies/Clipper.")
            } else {
                setStatus("Couldn't save clip ${item.index + 1} to the gallery.")
            }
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
