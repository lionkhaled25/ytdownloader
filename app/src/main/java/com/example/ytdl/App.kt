package com.example.ytdl

import android.app.Application
import android.content.Context
import android.util.Log
import com.yausername.ffmpeg.FFmpeg
import com.yausername.youtubedl_android.YoutubeDL

class App : Application() {

    companion object {
        /** سبب فشل تجهيز محرك التحميل، أو null لو تمام */
        @Volatile
        var engineError: String? = null

        /** المحرك خلص تجهيز؟ (بيتجهز في ثريد منفصل عشان التطبيق يفتح فورًا) */
        @Volatile
        var engineReady = false

        /** بيحاول تجهيز yt-dlp + ffmpeg وبيرجّع true لو نجح */
        fun initEngine(ctx: Context): Boolean {
            return try {
                YoutubeDL.getInstance().init(ctx)
                FFmpeg.getInstance().init(ctx)
                engineError = null
                engineReady = true
                true
            } catch (e: Exception) {
                engineError = e.message ?: "unknown"
                engineReady = false
                Log.e("YTDL", "init failed", e)
                false
            }
        }
    }

    override fun onCreate() {
        super.onCreate()
        AppSettings.migrateThemeOnce(this)
        AppSettings.applyTheme(this)
        Notifier.ensureChannels(this)
        // القايمة بترجع فورًا، والمحرك بيتجهز في الخلفية عشان التطبيق يفتح بسرعة
        // (فك ضغط بايثون وffmpeg بياخد ثواني على موبايل بطيء)
        Downloader.init(this)
        Thread({
            initEngine(this)
            Downloader.onEngineReady()
        }, "engine-init").start()
    }
}
