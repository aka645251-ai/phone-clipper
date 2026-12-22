package com.aka.clipper

import android.content.Context
import android.graphics.Bitmap
import android.graphics.PointF
import android.media.FaceDetector
import android.media.MediaMetadataRetriever
import android.net.Uri

/** Horizontal position of the speaker over time. xs are in -1..1 (left..right), times in seconds from clip start. */
class FaceTrack(private val times: DoubleArray, private val xs: FloatArray) {
    fun xAt(tSec: Double): Float {
        if (xs.isEmpty()) return 0f
        if (tSec <= times[0]) return xs[0]
        if (tSec >= times[times.size - 1]) return xs[xs.size - 1]
        for (i in 1 until times.size) {
            if (tSec <= times[i]) {
                val a = (tSec - times[i - 1]) / (times[i] - times[i - 1])
                return (xs[i - 1] + (xs[i] - xs[i - 1]) * a).toFloat()
            }
        }
        return xs[xs.size - 1]
    }
}

object FaceTracker {

    /** Looks at one frame per second and finds the biggest face. Returns null if there are not enough faces. */
    fun track(context: Context, uri: Uri, startSec: Int, endSec: Int): FaceTrack? {
        val r = MediaMetadataRetriever()
        val times = ArrayList<Double>()
        val raw = ArrayList<Float?>()
        var found = 0
        try {
            r.setDataSource(context, uri)
            var t = startSec.toDouble()
            while (t <= endSec) {
                var x: Float? = null
                val frame = r.getFrameAtTime((t * 1_000_000).toLong(), MediaMetadataRetriever.OPTION_CLOSEST_SYNC)
                if (frame != null) {
                    val w = 320
                    var h = w * frame.height / maxOf(1, frame.width)
                    if (h % 2 == 1) h++
                    val scaled = Bitmap.createScaledBitmap(frame, w, h, true)
                    val small = scaled.copy(Bitmap.Config.RGB_565, false)
                    if (scaled !== frame) scaled.recycle()
                    frame.recycle()
                    if (small != null) {
                        val faces = arrayOfNulls<FaceDetector.Face>(4)
                        val n = FaceDetector(w, h, 4).findFaces(small, faces)
                        if (n > 0) {
                            val best = faces.filterNotNull().maxByOrNull { it.eyesDistance() }
                            if (best != null) {
                                val p = PointF()
                                best.getMidPoint(p)
                                x = p.x / w * 2f - 1f
                                found++
                            }
                        }
                        small.recycle()
                    }
                }
                times.add(t - startSec)
                raw.add(x)
                t += 1.0
            }
        } finally {
            r.release()
        }
        if (found < 2) return null

        // fill the gaps with the nearest known position
        val xs = FloatArray(raw.size)
        var last: Float? = raw.firstOrNull { it != null }
        for (i in raw.indices) {
            val v = raw[i]
            if (v != null) last = v
            xs[i] = last ?: 0f
        }
        // keep the camera calm: ignore tiny moves, soften the rest
        var cur = xs[0]
        for (i in xs.indices) {
            if (Math.abs(xs[i] - cur) > 0.10f) cur = cur + (xs[i] - cur) * 0.6f
            xs[i] = cur
        }
        return FaceTrack(times.toDoubleArray(), xs)
    }
}
