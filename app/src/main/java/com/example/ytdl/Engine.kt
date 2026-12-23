package com.example.ytdl

import android.content.Context
import com.yausername.youtubedl_android.YoutubeDL
import com.yausername.youtubedl_android.YoutubeDLRequest
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** تحديث محرك yt-dlp (مشترك بين الشاشات) */
object Engine {
    suspend fun update(ctx: Context) {
        withContext(Dispatchers.IO) {
            try {
                YoutubeDL.getInstance().updateYoutubeDL(ctx, YoutubeDL.UpdateChannel.STABLE)
            } catch (_: Exception) {
            }
        }
    }

    suspend fun updateQuietly(ctx: Context) = update(ctx)

    /**
     * نسخة yt-dlp الحالية. المكتبة بتخزّن رقم النسخة بعد تحديث من التطبيق بس،
     * فالتثبيت الجديد كان بيقول "غير معروف" — فبنسأل المحرك نفسه.
     */
    suspend fun version(ctx: Context): String = withContext(Dispatchers.IO) {
        try {
            val stored = YoutubeDL.getInstance().version(ctx)
            if (!stored.isNullOrBlank() && stored != "unknown") return@withContext stored
            val req = YoutubeDLRequest("https://www.youtube.com")
            req.addOption("--version")
            val out = YoutubeDL.getInstance().execute(req).out?.trim().orEmpty()
            if (out.isNotBlank()) out.lineSequence().last().trim() else "غير معروف"
        } catch (_: Exception) {
            "غير معروف"
        }
    }

    /** ملف المحرك اللي المكتبة بتستخدمه — نفس المسار اللي في youtubedl-android */
    private fun engineFile(ctx: Context): File =
        File(File(File(ctx.noBackupFilesDir, "youtubedl-android"), "yt-dlp"), "yt-dlp")

    /** تشغيل حقيقي للمحرك للتأكد إنه شغال فعلًا (مش بس رقم في الإعدادات) */
    private fun selfCheck(): Boolean = try {
        val req = YoutubeDLRequest("https://www.youtube.com")
        req.addOption("--version")
        val r = YoutubeDL.getInstance().execute(req)
        !r.out.isNullOrBlank()
    } catch (_: Exception) {
        false
    }

    /**
     * تحديث يدوي فقط: بياخد نسخة من المحرك الحالي، يحدّث، وبعدين يشغّل النسخة الجديدة
     * تشغيل حقيقي. لو مشتغلتش (مثلًا عايزة بايثون أحدث) بيرجّع النسخة القديمة.
     */
    suspend fun updateNow(ctx: Context): String {
        if (App.engineError != null) {
            val ok = withContext(Dispatchers.IO) { App.initEngine(ctx) }
            if (!ok) return "محرك التحميل مش جاهز — تأكد من النت وجرّب تاني"
        }
        val before = version(ctx)
        val file = engineFile(ctx)
        val backup = File(ctx.cacheDir, "yt-dlp-backup")
        withContext(Dispatchers.IO) {
            try {
                if (file.exists()) file.copyTo(backup, overwrite = true)
            } catch (_: Exception) {
            }
        }
        val err = withContext(Dispatchers.IO) {
            try {
                YoutubeDL.getInstance().updateYoutubeDL(ctx, YoutubeDL.UpdateChannel.STABLE)
                null
            } catch (e: Exception) {
                e.message ?: "خطأ غير معروف"
            }
        }
        if (err != null) return "فشل التحديث: ${err.lineSequence().firstOrNull()?.take(120)}"
        if (!withContext(Dispatchers.IO) { selfCheck() }) {
            withContext(Dispatchers.IO) {
                try {
                    if (backup.exists()) backup.copyTo(file, overwrite = true)
                } catch (_: Exception) {
                }
            }
            return "النسخة الجديدة مش بتشتغل على الجهاز ده — رجّعنا النسخة القديمة ($before) زي ما كانت"
        }
        val after = version(ctx)
        return if (after != before) "اتحدّث ✅ $before ← $after" else "أنت على آخر نسخة ✅ ($after)"
    }
}
