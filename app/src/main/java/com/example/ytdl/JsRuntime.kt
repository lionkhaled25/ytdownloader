package com.example.ytdl

import android.content.Context
import java.io.File

/**
 * محرك JavaScript (quickjs-ng) اللي yt-dlp بيحتاجه لحل تحديات يوتيوب.
 *
 * بيتشحن جوه الـ APK كـ jniLibs/libqjs.so، وأندرويد بيفكّه على الديسك في
 * nativeLibraryDir — نفس الطريقة اللي المكتبة بتشغّل بيها libpython.so.
 * بنجرّبه بتشغيل حقيقي (print(1+1)) قبل الاستخدام، ولو مشتغلش بنقول السبب.
 */
object JsRuntime {
    @Volatile private var checked = false
    @Volatile private var path: String? = null
    @Volatile private var reason: String? = null
    @Volatile private var detail: String? = null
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

    /** سبب مختصر بالعربي ليه المحرك مش متاح (أو null لو متاح) */
    fun reason(ctx: Context): String? {
        path(ctx)
        return if (disabled) "اتقفل بعد ما yt-dlp رفضه" else reason
    }

    /** التفاصيل الخام (خروج/رسالة الخطأ) لعرضها عند الضغط */
    fun detail(ctx: Context): String? {
        path(ctx)
        return detail
    }

    /** لو المحرك موجود بس yt-dlp رفضه: نقفله للجلسة دي ونرجّع true أول مرة بس */
    fun disable(): Boolean {
        if (disabled) return false
        disabled = true
        return true
    }

    private fun detect(ctx: Context): String? {
        val f = File(ctx.applicationInfo.nativeLibraryDir, "libqjs.so")
        if (!f.exists()) {
            reason = "معماريّة الجهاز غير مدعومة"
            detail = "missing: " + f.absolutePath + " (abis=" + android.os.Build.SUPPORTED_ABIS.joinToString() + ")"
            return null
        }
        if (!f.canExecute()) f.setExecutable(true)
        if (!f.canExecute()) {
            reason = "أندرويد مش بيسمح بتشغيلها"
            detail = "not executable: " + f.absolutePath
            return null
        }
        return try {
            val p = ProcessBuilder(f.absolutePath, "-e", "print(1+1)")
                .redirectErrorStream(true)
                .start()
            val out = p.inputStream.bufferedReader().use { it.readText() }.trim()
            val code = p.waitFor()
            if (code == 0 && out.contains("2")) {
                reason = null
                detail = "ok: " + f.absolutePath + " -> " + out
                f.absolutePath
            } else {
                reason = if (code == 127) "معماريّة الجهاز غير مدعومة" else "المكتبة مش بتشتغل على الجهاز"
                detail = "exit=" + code + " out=" + out.take(300)
                null
            }
        } catch (e: Exception) {
            reason = "المكتبة مش بتشتغل على الجهاز"
            detail = e.toString().take(300)
            null
        }
    }
}
