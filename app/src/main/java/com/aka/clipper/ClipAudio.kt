package com.aka.clipper

import android.content.Context
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.net.Uri
import java.io.ByteArrayOutputStream
import java.nio.ByteOrder

/** Cuts [startSec, endSec] out of the video's audio and returns it as a 16 kHz mono WAV. */
object ClipAudio {

    fun wav16kMono(context: Context, uri: Uri, startSec: Int, endSec: Int): ByteArray? {
        val extractor = MediaExtractor()
        extractor.setDataSource(context, uri, null)

        var audioIndex = -1
        var format: MediaFormat? = null
        for (i in 0 until extractor.trackCount) {
            val f = extractor.getTrackFormat(i)
            val mime = f.getString(MediaFormat.KEY_MIME) ?: continue
            if (mime.startsWith("audio/")) {
                audioIndex = i
                format = f
                break
            }
        }
        if (audioIndex < 0 || format == null) {
            extractor.release()
            return null
        }

        val srcRate = format.getInteger(MediaFormat.KEY_SAMPLE_RATE)
        val channels = maxOf(1, format.getInteger(MediaFormat.KEY_CHANNEL_COUNT))
        val startUs = startSec * 1_000_000L
        val endUs = endSec * 1_000_000L

        extractor.selectTrack(audioIndex)
        extractor.seekTo(startUs, MediaExtractor.SEEK_TO_PREVIOUS_SYNC)

        val codec = MediaCodec.createDecoderByType(format.getString(MediaFormat.KEY_MIME)!!)
        codec.configure(format, null, null, 0)
        codec.start()

        val pcm = ByteArrayOutputStream()
        val info = MediaCodec.BufferInfo()
        var inputDone = false
        var outputDone = false
        var sum = 0.0
        var cnt = 0
        var acc = 0.0
        val step = 16000.0 / srcRate

        while (!outputDone) {
            if (!inputDone) {
                val inIdx = codec.dequeueInputBuffer(10_000)
                if (inIdx >= 0) {
                    val buf = codec.getInputBuffer(inIdx)!!
                    val size = extractor.readSampleData(buf, 0)
                    if (size < 0 || extractor.sampleTime > endUs) {
                        codec.queueInputBuffer(inIdx, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                        inputDone = true
                    } else {
                        codec.queueInputBuffer(inIdx, 0, size, extractor.sampleTime, 0)
                        extractor.advance()
                    }
                }
            }

            val outIdx = codec.dequeueOutputBuffer(info, 10_000)
            if (outIdx >= 0) {
                if (info.size > 0 && info.presentationTimeUs >= startUs && info.presentationTimeUs <= endUs) {
                    val out = codec.getOutputBuffer(outIdx)!!
                    out.position(info.offset)
                    out.limit(info.offset + info.size)
                    val shorts = out.order(ByteOrder.nativeOrder()).asShortBuffer()
                    while (shorts.remaining() >= channels) {
                        var m = 0.0
                        for (c in 0 until channels) m += shorts.get().toDouble()
                        m /= channels
                        sum += m
                        cnt++
                        acc += step
                        if (acc >= 1.0) {
                            val v = (sum / cnt).toInt().coerceIn(-32768, 32767)
                            pcm.write(v and 0xFF)
                            pcm.write((v shr 8) and 0xFF)
                            sum = 0.0
                            cnt = 0
                            acc -= 1.0
                        }
                    }
                }
                codec.releaseOutputBuffer(outIdx, false)
                if ((info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) outputDone = true
            }
        }

        codec.stop()
        codec.release()
        extractor.release()

        val data = pcm.toByteArray()
        if (data.isEmpty()) return null
        return withWavHeader(data)
    }

    private fun withWavHeader(pcm: ByteArray): ByteArray {
        val out = ByteArrayOutputStream()
        fun int32(v: Int) {
            out.write(v and 0xFF); out.write((v shr 8) and 0xFF)
            out.write((v shr 16) and 0xFF); out.write((v shr 24) and 0xFF)
        }
        fun int16(v: Int) {
            out.write(v and 0xFF); out.write((v shr 8) and 0xFF)
        }
        out.write("RIFF".toByteArray())
        int32(36 + pcm.size)
        out.write("WAVE".toByteArray())
        out.write("fmt ".toByteArray())
        int32(16)
        int16(1)
        int16(1)
        int32(16000)
        int32(16000 * 2)
        int16(2)
        int16(16)
        out.write("data".toByteArray())
        int32(pcm.size)
        out.write(pcm)
        return out.toByteArray()
    }
}
