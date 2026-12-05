package com.aka.clipper

import android.app.Application
import com.yausername.ffmpeg.FFmpeg
import com.yausername.youtubedl_android.YoutubeDL

class ClipApp : Application() {

    companion object {
        @Volatile
        var initError: String? = null

        @Volatile
        var ytDlpUpdated = false
    }

    override fun onCreate() {
        super.onCreate()
        try {
            YoutubeDL.getInstance().init(this)
            FFmpeg.getInstance().init(this)
        } catch (e: Exception) {
            initError = e.message ?: e.toString()
        }
    }
}
