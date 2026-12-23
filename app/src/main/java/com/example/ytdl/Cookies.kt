package com.example.ytdl

import android.content.Context
import android.net.Uri
import android.webkit.CookieManager
import com.yausername.youtubedl_android.YoutubeDL
import com.yausername.youtubedl_android.YoutubeDLRequest
import java.io.File

/**
 * كوكيز يوتيوب: الملف اللي yt-dlp بيستخدمه عشان يوتيوب ما يطلبش "تأكيد إنك مش بوت".
 *
 * الملف بيتحفظ في مساحة التطبيق الخاصة (filesDir) وبيتبعت لـ yt-dlp بـ --cookies.
 * محتوى الكوكيز مبيتطبعش ولا بيتكتب في اللوج في أي مكان.
 */
object Cookies {

    private const val FILE_NAME = "youtube-cookies.txt"
    private const val TEST_URL = "https://www.youtube.com/watch?v=dQw4w9WgXcQ"

    enum class State { NONE, OK, STALE }

    fun file(ctx: Context): File = File(ctx.filesDir, FILE_NAME)

    fun has(ctx: Context): Boolean = file(ctx).let { it.isFile && it.length() > 0 }

    fun state(ctx: Context): State = when {
        !has(ctx) -> State.NONE
        AppSettings.cookiesStale(ctx) -> State.STALE
        else -> State.OK
    }

    fun lastCheck(ctx: Context): Long = AppSettings.cookiesCheckedAt(ctx)

    fun pathOrNull(ctx: Context): String? = if (has(ctx)) file(ctx).absolutePath else null

    fun clear(ctx: Context) {
        try {
            file(ctx).delete()
        } catch (_: Exception) {
        }
        AppSettings.setCookiesStale(ctx, false)
        AppSettings.setCookiesCheckedAt(ctx, 0)
    }

    /** استيراد ملف cookies.txt من أي مصدر (مستكشف الملفات، مشاركة، واتساب...) */
    fun importFrom(ctx: Context, uri: Uri): Boolean {
        return try {
            val tmp = File(ctx.filesDir, "$FILE_NAME.import")
            ctx.contentResolver.openInputStream(uri)?.use { input ->
                tmp.outputStream().use { out -> input.copyTo(out) }
            } ?: return false
            val ok = looksLikeCookies(tmp)
            if (ok) {
                tmp.renameTo(file(ctx))
                AppSettings.setCookiesStale(ctx, false)
                AppSettings.setCookiesCheckedAt(ctx, 0)
            } else {
                tmp.delete()
            }
            ok
        } catch (_: Exception) {
            false
        }
    }

    /** الملف لازم يكون Netscape cookies.txt وفيه كوكيز يوتيوب */
    private fun looksLikeCookies(f: File): Boolean {
        if (!f.isFile || f.length() == 0L || f.length() > 2_000_000) return false
        var hasYoutube = false
        f.bufferedReader().useLines { lines ->
            lines.take(4000).forEach { line ->
                val l = line.trim()
                if (l.isEmpty() || l.startsWith("#")) return@forEach
                if (l.contains("youtube.com")) hasYoutube = true
            }
        }
        return hasYoutube
    }

    /**
     * بياخد الكوكيز من WebView بعد تسجيل الدخول ويكتبها ملف Netscape.
     * بيرجّع false لو مفيش جلسة يوتيوب في الـ WebView (يعني جوجل رفضت الدخول).
     */
    fun saveFromWebView(ctx: Context): Boolean {
        val cm = try {
            CookieManager.getInstance().also { it.flush() }
        } catch (_: Exception) {
            return false
        }
        val urls = listOf(
            "https://www.youtube.com" to ".youtube.com",
            "https://m.youtube.com" to ".youtube.com",
            "https://youtube.com" to ".youtube.com",
            "https://accounts.google.com" to ".google.com",
            "https://www.google.com" to ".google.com"
        )
        val seen = LinkedHashMap<Pair<String, String>, String>()
        for ((url, domain) in urls) {
            val raw = try {
                cm.getCookie(url).orEmpty()
            } catch (_: Exception) {
                ""
            }
            if (raw.isBlank()) continue
            raw.split(";").forEach { part ->
                val t = part.trim()
                if (t.isEmpty()) return@forEach
                val name = t.substringBefore("=").trim()
                val value = t.substringAfter("=", "").trim()
                if (name.isEmpty()) return@forEach
                seen[domain to name] = value
            }
        }
        if (seen.isEmpty()) return false
        // لازم يكون فيه كوكي جلسة حقيقية، مش كوكيز زائر بس
        val sessionNames = setOf("SID", "__Secure-1PSID", "__Secure-3PSID", "LOGIN_INFO")
        val hasSession = seen.keys.any { (_, name) -> name in sessionNames }
        if (!hasSession) return false

        val expiry = (System.currentTimeMillis() / 1000L) + 180L * 24L * 3600L
        val sb = StringBuilder("# Netscape HTTP Cookie File\n")
        for ((key, value) in seen) {
            val (domain, name) = key
            sb.append(domain)
                .append("\tTRUE\t/\tTRUE\t")
                .append(expiry)
                .append('\t')
                .append(name)
                .append('\t')
                .append(value)
                .append('\n')
        }
        return try {
            val f = file(ctx)
            f.writeText(sb.toString())
            AppSettings.setCookiesStale(ctx, false)
            AppSettings.setCookiesCheckedAt(ctx, 0)
            true
        } catch (_: Exception) {
            false
        }
    }

    /** بعد ما نكتب الملف، بنفضّي كوكيز الـ WebView عشان الجلسة ما تفضلش معلقة هناك */
    fun clearWebViewCookies() {
        try {
            CookieManager.getInstance().removeAllCookies(null)
            CookieManager.getInstance().flush()
        } catch (_: Exception) {
        }
    }

    enum class Check { OK, BOT_CHECK, FAILED, NO_ENGINE }

    /**
     * بيجرب الكوكيز على فيديو حقيقي: لو يوتيوب قبلها يبقى شغالة.
     * لازم يتنادى من ثريد مش المين.
     */
    fun validate(ctx: Context): Check {
        if (!has(ctx)) return Check.FAILED
        if (App.engineError != null) return Check.NO_ENGINE
        val req = YoutubeDLRequest(TEST_URL)
        req.addOption("--simulate")
        req.addOption("--skip-download")
        req.addOption("--no-warnings")
        req.addOption("--no-playlist")
        req.addOption("--socket-timeout", "20")
        req.addOption("--cookies", file(ctx).absolutePath)
        return try {
            YoutubeDL.getInstance().execute(req, null, null)
            AppSettings.setCookiesStale(ctx, false)
            AppSettings.setCookiesCheckedAt(ctx, System.currentTimeMillis())
            Check.OK
        } catch (e: Exception) {
            val msg = e.message.orEmpty()
            if (isBotCheck(msg)) {
                AppSettings.setCookiesStale(ctx, true)
                Check.BOT_CHECK
            } else {
                AppSettings.setCookiesCheckedAt(ctx, System.currentTimeMillis())
                Check.FAILED
            }
        }
    }

    fun isBotCheck(text: String): Boolean {
        val t = text.lowercase()
        return t.contains("sign in to confirm") || t.contains("not a bot") ||
            t.contains("confirm you’re not a bot") || t.contains("cookies for the authentication")
    }

    fun markStale(ctx: Context) = AppSettings.setCookiesStale(ctx, true)

    fun markWorking(ctx: Context) {
        AppSettings.setCookiesStale(ctx, false)
        AppSettings.setCookiesCheckedAt(ctx, System.currentTimeMillis())
    }
}
