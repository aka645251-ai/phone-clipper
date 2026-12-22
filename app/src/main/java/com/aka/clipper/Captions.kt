package com.aka.clipper

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import android.text.Layout
import android.text.SpannableString
import android.text.Spanned
import android.text.StaticLayout
import android.text.TextPaint
import android.text.style.AbsoluteSizeSpan
import android.text.style.BackgroundColorSpan
import android.text.style.ForegroundColorSpan
import android.text.style.StyleSpan
import android.text.style.TypefaceSpan
import androidx.media3.effect.BitmapOverlay
import androidx.media3.effect.OverlaySettings

data class Caption(val start: Double, val end: Double, val text: String)

/** One caption look: font family (Android built-in), colours, box, size, highlighted-word colour. */
data class CaptionStyle(
    val name: String,
    val family: String,
    val bold: Boolean,
    val italic: Boolean,
    val textColor: Int,
    val boxColor: Int,
    val upper: Boolean,
    val sizePx: Int,
    val highlightColor: Int
) {
    fun render(text: String, activeWord: Int = -1): SpannableString {
        val t = if (upper) text.uppercase() else text
        val s = SpannableString("  $t  ")
        val flag = Spanned.SPAN_EXCLUSIVE_EXCLUSIVE
        s.setSpan(ForegroundColorSpan(textColor), 0, s.length, flag)
        s.setSpan(AbsoluteSizeSpan(sizePx), 0, s.length, flag)
        s.setSpan(TypefaceSpan(family), 0, s.length, flag)
        val st = when {
            bold && italic -> Typeface.BOLD_ITALIC
            bold -> Typeface.BOLD
            italic -> Typeface.ITALIC
            else -> Typeface.NORMAL
        }
        if (st != Typeface.NORMAL) s.setSpan(StyleSpan(st), 0, s.length, flag)
        s.setSpan(BackgroundColorSpan(boxColor), 0, s.length, flag)
        if (activeWord >= 0) {
            var pos = 2
            var idx = 0
            for (w in t.split(" ")) {
                if (w.isEmpty()) {
                    pos += 1
                    continue
                }
                if (idx == activeWord) {
                    s.setSpan(ForegroundColorSpan(highlightColor), pos, pos + w.length, flag)
                    break
                }
                pos += w.length + 1
                idx++
            }
        }
        return s
    }

    fun renderHook(text: String): SpannableString = copy(sizePx = sizePx + 10, upper = true).render(text)
}

val CAPTION_STYLES: List<CaptionStyle> = listOf(
    CaptionStyle("Classic", "sans-serif-medium", false, false,
        Color.WHITE, Color.argb(170, 0, 0, 0), false, 56, Color.rgb(253, 224, 71)),
    CaptionStyle("Beasty", "sans-serif-black", true, false,
        Color.WHITE, Color.argb(235, 220, 38, 38), true, 66, Color.rgb(253, 224, 71)),
    CaptionStyle("Sunny", "sans-serif-black", true, false,
        Color.rgb(253, 224, 71), Color.argb(220, 0, 0, 0), true, 62, Color.WHITE),
    CaptionStyle("Newsroom", "sans-serif-condensed", true, false,
        Color.WHITE, Color.argb(235, 29, 78, 216), true, 62, Color.rgb(253, 224, 71)),
    CaptionStyle("Candy", "casual", false, false,
        Color.WHITE, Color.argb(225, 168, 85, 247), false, 62, Color.rgb(253, 224, 71)),
    CaptionStyle("Editorial", "serif", true, true,
        Color.BLACK, Color.argb(235, 255, 255, 255), false, 58, Color.rgb(220, 38, 38)),
    CaptionStyle("Retro", "monospace", true, false,
        Color.rgb(74, 222, 128), Color.argb(225, 0, 0, 0), false, 54, Color.WHITE)
)

/**
 * Draws a transparent full-frame (1080x1920) picture for every moment of the clip:
 * the hook title in the first seconds and the caption (with the spoken word highlighted).
 * Because it is exactly the size of the video frame, it lines up no matter how the overlay
 * is positioned by the library.
 */
class CaptionBitmapOverlay(
    private val captions: List<Caption>,
    private val style: CaptionStyle,
    private val hook: String,
    private val outW: Int = 1080,
    private val outH: Int = 1920
) : BitmapOverlay() {

    private val blank: Bitmap = Bitmap.createBitmap(outW, outH, Bitmap.Config.ARGB_8888)
    private var lastKey = Long.MIN_VALUE
    private var lastBitmap: Bitmap = blank
    private var baseUs = Long.MAX_VALUE
    private val settings: OverlaySettings = OverlaySettings.Builder().build()

    override fun getBitmap(presentationTimeUs: Long): Bitmap {
        if (presentationTimeUs < baseUs) baseUs = presentationTimeUs
        val t = (presentationTimeUs - baseUs) / 1_000_000.0

        val capIdx = captions.indexOfFirst { t >= it.start && t < it.end }
        val showHook = hook.isNotBlank() && t < 3.0
        var wordIdx = -1
        if (capIdx >= 0) {
            val c = captions[capIdx]
            val n = c.text.trim().split(" ").filter { it.isNotEmpty() }.size
            val frac = ((t - c.start) / (c.end - c.start)).coerceIn(0.0, 0.999)
            wordIdx = (frac * maxOf(1, n)).toInt()
        }
        val key = (if (showHook) 1L else 0L) + (capIdx + 1) * 2L + (wordIdx + 1) * 100000L
        if (key == lastKey) return lastBitmap
        lastKey = key
        lastBitmap = if (!showHook && capIdx < 0) blank else draw(showHook, capIdx, wordIdx)
        return lastBitmap
    }

    override fun getOverlaySettings(presentationTimeUs: Long): OverlaySettings = settings

    private fun draw(showHook: Boolean, capIdx: Int, wordIdx: Int): Bitmap {
        val bmp = Bitmap.createBitmap(outW, outH, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)
        if (showHook) drawBlock(canvas, style.renderHook(hook), outH * 0.14f)
        if (capIdx >= 0) drawBlock(canvas, style.render(captions[capIdx].text, wordIdx), outH * 0.60f)
        return bmp
    }

    private fun drawBlock(canvas: Canvas, text: SpannableString, topY: Float) {
        val paint = TextPaint(Paint.ANTI_ALIAS_FLAG)
        paint.color = Color.WHITE
        paint.textSize = style.sizePx.toFloat()
        val width = (outW * 0.88f).toInt()
        val layout = StaticLayout.Builder.obtain(text, 0, text.length, paint, width)
            .setAlignment(Layout.Alignment.ALIGN_CENTER)
            .build()
        canvas.save()
        canvas.translate((outW - width) / 2f, topY)
        layout.draw(canvas)
        canvas.restore()
    }
}
