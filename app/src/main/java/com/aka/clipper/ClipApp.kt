package com.aka.clipper

import android.app.Application
import com.yausername.aria2c.Aria2c
import com.yausername.ffmpeg.FFmpeg
import com.yausername.youtubedl_android.YoutubeDL

class ClipApp : Application() {

    companion object {
        @Volatile
        var initError: String? = null

        @Volatile
        var aria2Ready: Boolean = false
    }

    override fun onCreate() {
        super.onCreate()
        try {
            YoutubeDL.getInstance().init(this)
            FFmpeg.getInstance().init(this)
        } catch (e: Exception) {
            initError = e.message ?: e.toString()
        }
        try {
            Aria2c.getInstance().init(this)
            aria2Ready = true
        } catch (e: Throwable) {
            aria2Ready = false
        }
    }
}
