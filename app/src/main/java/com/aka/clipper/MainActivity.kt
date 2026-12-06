package com.aka.clipper

import android.app.Activity
import android.app.AlertDialog
import android.content.ClipboardManager
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.content.res.ColorStateList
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
import android.widget.CheckBox
import android.widget.EditText
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.MediaController
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.Switch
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

    private class ExportJob(
        val chosen: List<ClipPlan>,
        val src: Uri,
        val meta: VideoMeta,
        val outDir: File,
        val stamp: Long
    )

    // ---- colours ----
    private val bgColor = Color.parseColor("#0B0B10")
    private val cardColor = Color.parseColor("#16161E")
    private val fieldColor = Color.parseColor("#1F1F2A")
    private val mutedColor = Color.parseColor("#9CA3AF")
    private val accent1 = Color.parseColor("#7C3AED")
    private val accent2 = Color.parseColor("#EC4899")

    private val matchParent = ViewGroup.LayoutParams.MATCH_PARENT
    private val wrapContent = ViewGroup.LayoutParams.WRAP_CONTENT

    private val worker = Executors.newSingleThreadExecutor()
    private val ui = Handler(Looper.getMainLooper())
    private val prefs by lazy { getSharedPreferences("clipper", Context.MODE_PRIVATE) }

    // ---- views ----
    private lateinit var linkInput: EditText
    private lateinit var getBtn: Button
    private lateinit var exportBtn: Button
    private lateinit var statusView: TextView
    private lateinit var progress: ProgressBar
    private lateinit var previewCard: LinearLayout
    private lateinit var videoView: VideoView
    private lateinit var clipsCard: LinearLayout
    private lateinit var clipsContainer: LinearLayout
    private lateinit var captionCard: LinearLayout
    private lateinit var chipRow: LinearLayout
    private lateinit var captionSwitch: Switch
    private lateinit var logView: TextView

    // ---- state ----
    private var sourceUri: Uri? = null
    private var meta: VideoMeta? = null
    private var plans: List<ClipPlan> = emptyList()
    private var selected: BooleanArray = BooleanArray(0)
    private var styleIndex = 0
    private var okCount = 0
    private val previewStop = Runnable { if (videoView.isPlaying) videoView.pause() }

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

    private fun setStatus(msg: String) {
        ui.post { statusView.text = msg }
    }

    private fun setBusy(busy: Boolean, msg: String? = null) {
        ui.post {
            progress.visibility = if (busy) View.VISIBLE else View.GONE
            getBtn.isEnabled = !busy
            exportBtn.isEnabled = !busy
            getBtn.alpha = if (busy) 0.5f else 1f
            exportBtn.alpha = if (busy) 0.5f else 1f
            if (msg != null) statusView.text = msg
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
        titleCol.addView(tv("Clipper", 30f, Color.WHITE, true))
        titleCol.addView(tv("Paste a link, get ready-to-post clips", 13f, mutedColor))
        val gear = tv("\u2699", 26f, Color.WHITE)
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
        getBtn = primaryButton("Get clips") { getClips() }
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

        statusView = tv("", 13f, mutedColor)
        linkCard.addView(statusView, lp(matchParent, wrapContent, top = 8))
        root.addView(linkCard, lp(matchParent, wrapContent, bottom = 14))

        // preview card
        previewCard = card()
        previewCard.setPadding(dp(8), dp(8), dp(8), dp(8))
        videoView = VideoView(this)
        videoView.outlineProvider = object : ViewOutlineProvider() {
            override fun getOutline(view: View, outline: Outline) {
                outline.setRoundRect(0, 0, view.width, view.height, dp(16).toFloat())
            }
        }
        videoView.clipToOutline = true
        previewCard.addView(videoView, lp(matchParent, dp(240)))
        previewCard.visibility = View.GONE
        root.addView(previewCard, lp(matchParent, wrapContent, bottom = 14))

        // clips card
        clipsCard = card()
        clipsCard.addView(tv("Best moments", 18f, Color.WHITE, true))
        clipsCard.addView(tv("Tap a moment to preview it. Untick the ones you don't want.", 12f, mutedColor), lp(matchParent, wrapContent, top = 2, bottom = 10))
        clipsContainer = LinearLayout(this)
        clipsContainer.orientation = LinearLayout.VERTICAL
        clipsCard.addView(clipsContainer)
        clipsCard.visibility = View.GONE
        root.addView(clipsCard, lp(matchParent, wrapContent, bottom = 14))

        // captions card
        captionCard = card()
        val capHeader = LinearLayout(this)
        capHeader.orientation = LinearLayout.HORIZONTAL
        capHeader.gravity = Gravity.CENTER_VERTICAL
        capHeader.addView(tv("Captions", 18f, Color.WHITE, true), lp(0, wrapContent, weight = 1f))
        captionSwitch = Switch(this)
        captionSwitch.text = "Auto"
        captionSwitch.setTextColor(Color.WHITE)
        captionSwitch.isChecked = prefs.getBoolean("captions", true)
        captionSwitch.setOnCheckedChangeListener { _, checked ->
            prefs.edit().putBoolean("captions", checked).apply()
        }
        capHeader.addView(captionSwitch)
        captionCard.addView(capHeader, lp(matchParent, wrapContent, bottom = 10))
        chipRow = LinearLayout(this)
        chipRow.orientation = LinearLayout.HORIZONTAL
        val chipScroll = HorizontalScrollView(this)
        chipScroll.isHorizontalScrollBarEnabled = false
        chipScroll.addView(chipRow)
        captionCard.addView(chipScroll)
        captionCard.visibility = View.GONE
        root.addView(captionCard, lp(matchParent, wrapContent, bottom = 14))
        refreshChips()

        // export
        exportBtn = primaryButton("Export clips") { exportAll() }
        exportBtn.visibility = View.GONE
        root.addView(exportBtn, lp(matchParent, wrapContent, bottom = 14))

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

        val scroll = ScrollView(this)
        scroll.setBackgroundColor(bgColor)
        scroll.addView(root)
        setContentView(scroll)

        val initErr = ClipApp.initError
        if (initErr != null) {
            setStatus("App setup failed. Open Details for the reason.")
            log("Init error: $initErr")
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
                setStatus("Link received. Tap Get clips.")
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

    private fun refreshChips() {
        chipRow.removeAllViews()
        CAPTION_STYLES.forEachIndexed { i, st ->
            val chip = TextView(this)
            chip.text = st.name
            chip.textSize = 15f
            chip.setTextColor(st.textColor)
            chip.typeface = Typeface.create(st.family, if (st.bold) Typeface.BOLD else Typeface.NORMAL)
            val solid = Color.rgb(Color.red(st.boxColor), Color.green(st.boxColor), Color.blue(st.boxColor))
            val bg = rounded(solid, 12)
            if (i == styleIndex) bg.setStroke(dp(3), accent2) else bg.setStroke(dp(1), Color.parseColor("#3A3F52"))
            chip.background = bg
            chip.setPadding(dp(16), dp(10), dp(16), dp(10))
            chip.setOnClickListener {
                styleIndex = i
                refreshChips()
            }
            val p = lp(wrapContent, wrapContent)
            p.rightMargin = dp(10)
            chipRow.addView(chip, p)
        }
    }

    // ---- settings ----

    private fun showSettings() {
        val box = LinearLayout(this)
        box.orientation = LinearLayout.VERTICAL
        box.setPadding(dp(20), dp(10), dp(20), dp(4))

        val keyField = EditText(this)
        keyField.hint = "Gemini API key (for auto captions)"
        keyField.setText(prefs.getString("gemini_key", ""))
        keyField.setSingleLine(true)
        keyField.setTextColor(Color.WHITE)
        keyField.setHintTextColor(mutedColor)

        val modelField = EditText(this)
        modelField.hint = "Gemini model"
        modelField.setText(prefs.getString("gemini_model", "gemini-flash-latest"))
        modelField.setSingleLine(true)
        modelField.setTextColor(Color.WHITE)
        modelField.setHintTextColor(mutedColor)

        box.addView(keyField)
        box.addView(tv("Free key: aistudio.google.com/apikey", 12f, mutedColor), lp(matchParent, wrapContent, bottom = 12))
        box.addView(modelField)
        box.addView(ghostButton("Check my IP") { checkIp() }, lp(matchParent, wrapContent, top = 12))

        AlertDialog.Builder(this)
            .setTitle("Settings")
            .setView(box)
            .setPositiveButton("Save") { _, _ ->
                prefs.edit()
                    .putString("gemini_key", keyField.text.toString().trim())
                    .putString("gemini_model", modelField.text.toString().trim())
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

    // ---- get clips: download + find moments ----

    private fun getClips() {
        val url = linkInput.text.toString().trim()
        if (url.isEmpty()) {
            setStatus("Paste a YouTube link first.")
            return
        }
        if (ClipApp.initError != null) {
            setStatus("App setup failed. Open Details for the reason.")
            log("Init error: ${ClipApp.initError}")
            return
        }
        previewCard.visibility = View.GONE
        clipsCard.visibility = View.GONE
        captionCard.visibility = View.GONE
        exportBtn.visibility = View.GONE
        setBusy(true, "Downloading the video... keep the app open")
        worker.execute { runPipeline(url) }
    }

    private fun runPipeline(url: String) {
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
                setBusy(false, "Download finished but no video file was found.")
                return
            }
            log("Downloaded ${file.name} (${file.length() / (1024 * 1024)} MB)")

            val uri = Uri.fromFile(file)
            sourceUri = uri
            val m = readMeta(uri)
            meta = m
            log("Video ${m.width}x${m.height}, ${fmt(m.durationSec)} long")
            ui.post { showPreview(uri) }

            setStatus("Finding the best moments...")
            val rms = AudioEnergy.rmsPerSecond(this, uri)
            if (rms.isEmpty()) {
                setBusy(false, "This video has no audio, so I can't find moments.")
                return
            }
            val result = ClipPlanner.plan(rms, m.durationSec, 8)
            if (result.isEmpty()) {
                setBusy(false, "No strong moments found in this video.")
                return
            }
            plans = result
            selected = BooleanArray(result.size) { true }
            ui.post { showPlans() }
            setBusy(false, "Found ${result.size} moments. Choose a caption style and export.")
        } catch (e: Exception) {
            val msg = (e.message ?: e.toString())
            log("FAILED: " + msg.take(700))
            setBusy(false, "That didn't work. Open Details to see why.")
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

    private fun showPreview(uri: Uri) {
        previewCard.visibility = View.VISIBLE
        videoView.setVideoURI(uri)
        videoView.setMediaController(MediaController(this))
        videoView.seekTo(1)
    }

    private fun showPlans() {
        clipsContainer.removeAllViews()
        val best = plans.maxOf { it.score }
        plans.forEachIndexed { idx, p ->
            val row = LinearLayout(this)
            row.orientation = LinearLayout.HORIZONTAL
            row.gravity = Gravity.CENTER_VERTICAL
            row.background = rounded(fieldColor, 14)
            row.setPadding(dp(12), dp(10), dp(8), dp(10))

            val badge = tv("${idx + 1}", 15f, Color.WHITE, true)
            badge.gravity = Gravity.CENTER
            badge.background = gradient(12)
            row.addView(badge, LinearLayout.LayoutParams(dp(36), dp(36)))

            val col = LinearLayout(this)
            col.orientation = LinearLayout.VERTICAL
            col.addView(tv("${fmt(p.startSec)} - ${fmt(p.endSec)}", 15f, Color.WHITE, true))
            val pct = if (best > 0f) (p.score / best * 100f).toInt() else 0
            col.addView(tv("Energy $pct%", 12f, mutedColor))
            val colParams = lp(0, wrapContent, weight = 1f)
            colParams.leftMargin = dp(12)
            row.addView(col, colParams)

            val cb = CheckBox(this)
            cb.isChecked = true
            cb.setOnCheckedChangeListener { _, checked ->
                selected[idx] = checked
                updateExportLabel()
            }
            row.addView(cb)

            row.setOnClickListener { previewMoment(p) }
            clipsContainer.addView(row, lp(matchParent, wrapContent, bottom = 8))
        }
        captionCard.visibility = View.VISIBLE
        exportBtn.visibility = View.VISIBLE
        clipsCard.visibility = View.VISIBLE
        updateExportLabel()
    }

    private fun updateExportLabel() {
        val n = selected.count { it }
        exportBtn.text = if (n == 0) "Select a moment" else "Export $n clip" + (if (n > 1) "s" else "")
    }

    private fun previewMoment(p: ClipPlan) {
        ui.removeCallbacks(previewStop)
        videoView.seekTo(p.startSec * 1000)
        videoView.start()
        ui.postDelayed(previewStop, (p.endSec - p.startSec) * 1000L)
    }

    // ---- export ----

    private fun exportAll() {
        val src = sourceUri
        val m = meta
        if (src == null || m == null) return
        val chosen = plans.filterIndexed { i, _ -> i < selected.size && selected[i] }
        if (chosen.isEmpty()) {
            setStatus("Select at least one moment.")
            return
        }
        val outDir = File(getExternalFilesDir(Environment.DIRECTORY_MOVIES), "clips")
        outDir.mkdirs()
        okCount = 0
        setBusy(true, "Starting export...")
        val job = ExportJob(chosen, src, m, outDir, System.currentTimeMillis())
        worker.execute { exportOne(0, job) }
    }

    /** Runs on the worker thread: fetch captions, then hand over to the main thread to render. */
    private fun exportOne(idx: Int, job: ExportJob) {
        if (idx >= job.chosen.size) {
            setBusy(false, "Done! $okCount clip(s) saved in your gallery, folder Movies/Clipper.")
            return
        }
        val plan = job.chosen[idx]
        var caps: List<Caption> = emptyList()

        if (prefs.getBoolean("captions", true)) {
            val key = prefs.getString("gemini_key", "") ?: ""
            val model = (prefs.getString("gemini_model", "gemini-flash-latest") ?: "gemini-flash-latest").ifBlank { "gemini-flash-latest" }
            if (key.isBlank()) {
                log("No Gemini key saved, exporting without captions (Settings, top right).")
            } else {
                setStatus("Clip ${idx + 1} of ${job.chosen.size}: writing captions...")
                try {
                    val wav = ClipAudio.wav16kMono(this, job.src, plan.startSec, plan.endSec)
                    if (wav != null) {
                        caps = GeminiCaptions.transcribe(key, model, wav)
                        log("Clip ${idx + 1}: ${caps.size} caption chunks")
                    }
                } catch (e: Exception) {
                    log("Captions failed: " + (e.message ?: e.toString()).take(300))
                }
            }
        }

        val out = File(job.outDir, "clip_${job.stamp}_${idx + 1}.mp4")
        ui.post {
            setStatus("Clip ${idx + 1} of ${job.chosen.size}: rendering 9:16...")
            renderClip(idx, job, plan, caps, out)
        }
    }

    /** Runs on the main thread (Transformer needs it). */
    private fun renderClip(idx: Int, job: ExportJob, plan: ClipPlan, caps: List<Caption>, out: File) {
        val style = CAPTION_STYLES[styleIndex]
        try {
            ClipExporter(this).export(
                job.src, plan, job.meta.width, job.meta.height, caps, style, out
            ) { ok, err ->
                if (ok) {
                    okCount++
                    log("Clip ${idx + 1} done (${out.length() / (1024 * 1024)} MB)")
                    videoView.setVideoPath(out.absolutePath)
                    videoView.start()
                    worker.execute {
                        saveToGallery(out)
                        exportOne(idx + 1, job)
                    }
                } else if (caps.isNotEmpty()) {
                    log("Caption render failed (" + err.take(200) + "). Retrying without captions.")
                    out.delete()
                    renderClip(idx, job, plan, emptyList(), out)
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
