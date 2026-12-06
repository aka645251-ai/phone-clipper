package com.aka.clipper

import android.graphics.Color
import android.graphics.Typeface
import android.text.Spanned
import android.text.SpannableString
import android.text.style.AbsoluteSizeSpan
import android.text.style.BackgroundColorSpan
import android.text.style.ForegroundColorSpan
import android.text.style.StyleSpan
import android.text.style.TypefaceSpan
import androidx.media3.effect.OverlaySettings
import androidx.media3.effect.TextOverlay

data class Caption(val start: Double, val end: Double, val text: String)

/** One caption look: font family (Android built-in), colours, box, size. */
data class CaptionStyle(
    val name: String,
    val family: String,
    val bold: Boolean,
    val italic: Boolean,
    val textColor: Int,
    val boxColor: Int,
    val upper: Boolean,
    val sizePx: Int
) {
    fun render(text: String): SpannableString {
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
        return s
    }
}

val CAPTION_STYLES: List<CaptionStyle> = listOf(
    CaptionStyle("Classic", "sans-serif-medium", false, false,
        Color.WHITE, Color.argb(170, 0, 0, 0), false, 56),
    CaptionStyle("Beasty", "sans-serif-black", true, false,
        Color.WHITE, Color.argb(235, 220, 38, 38), true, 66),
    CaptionStyle("Sunny", "sans-serif-black", true, false,
        Color.rgb(253, 224, 71), Color.argb(220, 0, 0, 0), true, 62),
    CaptionStyle("Newsroom", "sans-serif-condensed", true, false,
        Color.WHITE, Color.argb(235, 29, 78, 216), true, 62),
    CaptionStyle("Candy", "casual", false, false,
        Color.WHITE, Color.argb(225, 168, 85, 247), false, 62),
    CaptionStyle("Editorial", "serif", true, true,
        Color.BLACK, Color.argb(235, 255, 255, 255), false, 58),
    CaptionStyle("Retro", "monospace", true, false,
        Color.rgb(74, 222, 128), Color.argb(225, 0, 0, 0), false, 54)
)

/** Draws the caption that is active at each moment of the exported clip. */
class CaptionOverlay(
    private val captions: List<Caption>,
    private val style: CaptionStyle
) : TextOverlay() {

    private val settings: OverlaySettings = OverlaySettings.Builder()
        .setBackgroundFrameAnchor(0f, -0.35f)
        .setOverlayFrameAnchor(0f, 0f)
        .build()

    override fun getText(presentationTimeUs: Long): SpannableString {
        val t = presentationTimeUs / 1_000_000.0
        val c = captions.firstOrNull { t >= it.start && t < it.end }
        return style.render(c?.text ?: " ")
    }

    override fun getOverlaySettings(presentationTimeUs: Long): OverlaySettings = settings
}
