package com.example.ytdl

import android.content.Intent
import android.os.Bundle
import android.view.View
import android.webkit.CookieManager
import android.webkit.WebChromeClient
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.ProgressBar
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * تسجيل الدخول ليوتيوب جوه التطبيق (WebView عادي، من غير أي تلاعب في الهوية).
 * لو جوجل سمعت بالدخول، بناخد الكوكيز من الـ WebView ونكتبها ملف لـ yt-dlp.
 * لو رفضت (وده بيحصل)، بنقول للمستخدم يستخدم ملف الكوكيز بدلًا منها.
 */
class LoginActivity : AppCompatActivity() {

    companion object {
        const val RESULT_LOGIN_OK = 1
        const val RESULT_BLOCKED = 2
    }

    private lateinit var web: WebView

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_login)

        findViewById<View>(R.id.loginClose).setOnClickListener { finish() }
        findViewById<View>(R.id.loginDone).setOnClickListener { finishLogin() }
        findViewById<TextView>(R.id.loginHint).text =
            "سجّل دخولك من الصفحة اللي تحت. لو جوجل قبلت الدخول اضغط «تم». لو ظهرت رسالة إن المتصفح مش آمن، ارجع واستورد ملف الكوكيز."

        CookieManager.getInstance().setAcceptCookie(true)
        CookieManager.getInstance().setAcceptThirdPartyCookies(
            findViewById<WebView>(R.id.loginWeb).also { web = it }, true
        )

        val progress = findViewById<ProgressBar>(R.id.loginProgress)
        web.settings.javaScriptEnabled = true
        web.settings.domStorageEnabled = true
        web.webViewClient = object : WebViewClient() {
            override fun onPageFinished(view: WebView?, url: String?) {
                progress.visibility = View.GONE
                findViewById<TextView>(R.id.loginUrl).text = url.orEmpty().take(60)
            }
        }
        web.webChromeClient = object : WebChromeClient() {
            override fun onProgressChanged(view: WebView?, newProgress: Int) {
                progress.visibility = if (newProgress < 100) View.VISIBLE else View.GONE
            }
        }
        web.loadUrl("https://accounts.google.com/ServiceLogin?service=youtube&continue=https%3A%2F%2Fm.youtube.com%2F")
    }

    private fun finishLogin() {
        findViewById<View>(R.id.loginDone).isEnabled = false
        findViewById<TextView>(R.id.loginHint).text = "بنتأكد من الكوكيز…"
        lifecycleScope.launch {
            val saved = withContext(Dispatchers.IO) { Cookies.saveFromWebView(this@LoginActivity) }
            if (!saved) {
                Cookies.clearWebViewCookies()
                Toast.makeText(
                    this@LoginActivity,
                    "جوجل ما سمحتش بالدخول من جوه التطبيق — استخدم ملف الكوكيز (زرار «استيراد ملف»)",
                    Toast.LENGTH_LONG
                ).show()
                setResult(RESULT_BLOCKED)
                finish()
                return@launch
            }
            Cookies.clearWebViewCookies()
            val check = withContext(Dispatchers.IO) { Cookies.validate(this@LoginActivity) }
            when (check) {
                Cookies.Check.OK -> {
                    Toast.makeText(this@LoginActivity, "تمام ✅ الكوكيز شغالة", Toast.LENGTH_LONG).show()
                    setResult(RESULT_LOGIN_OK)
                }
                Cookies.Check.BOT_CHECK -> {
                    Toast.makeText(
                        this@LoginActivity,
                        "الكوكيز اتسجلت بس يوتيوب لسه بيرفض — جرّب استيراد ملف من متصفح",
                        Toast.LENGTH_LONG
                    ).show()
                    setResult(RESULT_BLOCKED)
                }
                Cookies.Check.NO_ENGINE -> {
                    Toast.makeText(this@LoginActivity, "الكوكيز اتسجلت (محرك التحميل لسه مش جاهز للتأكد)", Toast.LENGTH_LONG).show()
                    setResult(RESULT_LOGIN_OK)
                }
                Cookies.Check.FAILED -> {
                    Toast.makeText(
                        this@LoginActivity,
                        "الكوكيز اتسجلت بس مش اتأكدنا منها — جرّب تحميل",
                        Toast.LENGTH_LONG
                    ).show()
                    setResult(RESULT_LOGIN_OK)
                }
            }
            finish()
        }
    }
}
