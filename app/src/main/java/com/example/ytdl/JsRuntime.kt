package com.example.ytdl

import android.content.Context
import java.io.File

/**
 * محرك JavaScript (quickjs-ng) اللي yt-dlp بيحتاجه لحل تحديات يوتيوب.
 *
 * بيتشحن جوه الـ APK كـ jniLibs/libqjs.so، وأندرويد بيفكّه على الديسك في
 * nativeLibraryDir — نفس الطريقة اللي المكتبة بتشغّل بيها libpython.so.
 * بنجرّبه مرة واحدة بتشغيل حقيقي، ولو مشتغلش التطبيق بيكمّل من غيره.
 */
object JsRuntime {
    @Volatile private var checked = false
    @Volatile private var path: String? = null
    @Volatile private var disabled = false

    fun path(ctx: Context): String? {
        if (disabled) return null
        if (!checked) synchronized(this) {
            if (!checked) {
                path = detect(ctx)
                checked = true
            }
        }
        return path
    }

    fun available(ctx: Context): Boolean = path(ctx) != null

    /** لو المحرك موجود بس yt-dlp رفضه: نقفله للجلسة دي ونرجّع true أول مرة بس */
    fun disable(): Boolean {
        if (disabled) return false
        disabled = true
        return true
    }

    private fun detect(ctx: Context): String? {
        return try {
            val f = File(ctx.applicationInfo.nativeLibraryDir, "libqjs.so")
            if (!f.exists()) return null
            if (!f.canExecute()) f.setExecutable(true)
            val p = ProcessBuilder(f.absolutePath, "-e", "1+1").redirectErrorStream(true).start()
            val out = p.inputStream.bufferedReader().use { it.readText() }.trim()
            val code = p.waitFor()
            if (code == 0 && out.contains("2")) f.absolutePath else null
        } catch (_: Exception) {
            null
        }
    }
}
