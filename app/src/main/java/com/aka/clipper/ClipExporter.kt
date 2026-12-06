package com.aka.clipper

import android.content.Context
import android.net.Uri
import androidx.media3.common.Effect
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.effect.Crop
import androidx.media3.effect.OverlayEffect
import androidx.media3.effect.Presentation
import androidx.media3.effect.TextureOverlay
import androidx.media3.transformer.Composition
import androidx.media3.transformer.EditedMediaItem
import androidx.media3.transformer.Effects
import androidx.media3.transformer.ExportException
import androidx.media3.transformer.ExportResult
import androidx.media3.transformer.Transformer
import com.google.common.collect.ImmutableList
import java.io.File

/**
 * Cuts one clip, crops it to 9:16 (centre), exports 1080x1920 and burns in captions.
 * Must be called from the main thread.
 */
class ClipExporter(private val context: Context) {

    fun export(
        source: Uri,
        plan: ClipPlan,
        srcWidth: Int,
        srcHeight: Int,
        captions: List<Caption>,
        style: CaptionStyle,
        outFile: File,
        onDone: (Boolean, String) -> Unit
    ) {
        val clipping = MediaItem.ClippingConfiguration.Builder()
            .setStartPositionMs(plan.startSec * 1000L)
            .setEndPositionMs(plan.endSec * 1000L)
            .build()

        val mediaItem = MediaItem.Builder()
            .setUri(source)
            .setClippingConfiguration(clipping)
            .build()

        val videoEffects = ArrayList<Effect>()
        val aspect = srcWidth.toFloat() / srcHeight.toFloat()
        val target = 9f / 16f
        if (aspect > target) {
            val half = target / aspect
            videoEffects.add(Crop(-half, half, -1f, 1f))
        }
        videoEffects.add(Presentation.createForHeight(1920))
        if (captions.isNotEmpty()) {
            val overlay = CaptionOverlay(captions, style)
            videoEffects.add(OverlayEffect(ImmutableList.of<TextureOverlay>(overlay)))
        }

        val edited = EditedMediaItem.Builder(mediaItem)
            .setEffects(Effects(listOf(), videoEffects))
            .build()

        val transformer = Transformer.Builder(context)
            .setVideoMimeType(MimeTypes.VIDEO_H264)
            .setAudioMimeType(MimeTypes.AUDIO_AAC)
            .addListener(object : Transformer.Listener {
                override fun onCompleted(composition: Composition, exportResult: ExportResult) {
                    onDone(true, "")
                }

                override fun onError(
                    composition: Composition,
                    exportResult: ExportResult,
                    exportException: ExportException
                ) {
                    onDone(false, exportException.message ?: exportException.toString())
                }
            })
            .build()

        transformer.start(edited, outFile.absolutePath)
    }
}
