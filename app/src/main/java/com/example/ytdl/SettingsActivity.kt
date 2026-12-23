package com.example.ytdl

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.widget.Button
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import androidx.documentfile.provider.DocumentFile
import android.widget.ArrayAdapter
import android.view.View
import android.widget.CheckBox
import android.widget.Spinner
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat

class SettingsActivity : AppCompatActivity() {

    private val pickFolder =
        registerForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
            if (uri != null) {
                try {
                    contentResolver.takePersistableUriPermission(
                        uri,
                        Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
                    )
                    AppSettings.setSaveTree(this, uri.toString())
                } catch (_: Exception) {
                    Toast.makeText(this, "مقدرتش أحفظ صلاحية الفولدر ده", Toast.LENGTH_LONG).show()
                }
                showFolder()
            }
        }

    private val pickCookies =
        registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
            if (uri == null) return@registerForActivityResult
            findViewById<TextView>(R.id.cookieStatus).text = "بنتحقق من الملف…"
            lifecycleScope.launch {
                val imported = withContext(Dispatchers.IO) { Cookies.importFrom(this@SettingsActivity, uri) }
                if (!imported) {
                    Toast.makeText(
                        this@SettingsActivity,
                        "الملف مش ملف كوكيز صالح (لازم يكون cookies.txt فيه كوكيز يوتيوب)",
                        Toast.LENGTH_LONG
                    ).show()
                    showCookies()
                    return@launch
                }
                val check = withContext(Dispatchers.IO) { Cookies.validate(this@SettingsActivity) }
                val msg = when (check) {
                    Cookies.Check.OK -> "تمام ✅ الكوكيز شغالة"
                    Cookies.Check.BOT_CHECK -> "الملف اتقرا بس يوتيوب لسه بيرفض — جرّب ملف من حساب تاني"
                    Cookies.Check.NO_ENGINE -> "الملف اتسجل (محرك التحميل مش جاهز للتأكد)"
                    Cookies.Check.FAILED -> "الملف اتسجل بس مش اتأكدنا منه — جرّب تحميل"
                }
                Toast.makeText(this@SettingsActivity, msg, Toast.LENGTH_LONG).show()
                showCookies()
            }
        }

    private val loginForCookies =
        registerForActivityResult(ActivityResultContracts.StartActivityForResult()) {
            showCookies()
        }

    private fun showCookies() {
        val status = findViewById<TextView>(R.id.cookieStatus)
        val date = findViewById<TextView>(R.id.cookieDate)
        when (Cookies.state(this)) {
            Cookies.State.NONE -> {
                status.text = "مش مستوردة — يوتيوب ممكن يرفض التحميل"
                status.setTextColor(ContextCompat.getColor(this, R.color.ui_text2))
                date.visibility = View.GONE
            }
            Cookies.State.OK -> {
                status.text = "شغالة ✅"
                status.setTextColor(ContextCompat.getColor(this, R.color.ui_text))
                val t = Cookies.lastCheck(this)
                if (t > 0) {
                    val f = java.text.SimpleDateFormat("d MMM yyyy", java.util.Locale("ar", "EG"))
                    date.text = "آخر تحقق: " + f.format(java.util.Date(t))
                    date.visibility = View.VISIBLE
                } else {
                    date.visibility = View.GONE
                }
            }
            Cookies.State.STALE -> {
                status.text = "بايظة — يوتيوب رفض التحميل، استورد ملف جديد أو سجّل دخول تاني"
                status.setTextColor(ContextCompat.getColor(this, R.color.ui_accent))
                val t = Cookies.lastCheck(this)
                date.text = if (t > 0) "آخر مرة اشتغلت: " + java.text.SimpleDateFormat(
                    "d MMM yyyy", java.util.Locale("ar", "EG")
                ).format(java.util.Date(t)) else ""
                date.visibility = if (t > 0) View.VISIBLE else View.GONE
            }
        }
    }

    private fun showCookieHelp() {
        androidx.appcompat.app.AlertDialog.Builder(this)
            .setTitle("إزاي أجيب ملف الكوكيز؟")
            .setMessage(
                "١) لو حد عنده كمبيوتر: يصدّر الملف وتبعتهولك على واتساب، وتعمله مشاركة للتطبيق وخلاص.\n\n" +
                    "٢) من الموبايل: نزّل Firefox، افتح youtube.com وسجّل دخول، وبعدين من قائمة الإضافات نزّل " +
                    "Get cookies.txt LOCALLY، افتح youtube.com تاني، اضغط الإضافة واختار Export، وبعدها " +
                    "شارك الملف اللي اتنزل على YT Downloader.\n\n" +
                    "الملف بيبقى صالح أسابيع، ولما يخلص التطبيق هيقولك إنه بايظ."
            )
            .setPositiveButton("تمام") { d, _ -> d.dismiss() }
            .show()
    }

    private fun showFolder() {
        val t = AppSettings.saveTree(this)
        val name = t?.let { DocumentFile.fromTreeUri(this, Uri.parse(it))?.name }
        findViewById<TextView>(R.id.folderText).text =
            if (name != null) "فولدر الحفظ: $name" else "فولدر الحفظ: Downloads/YTDL (الافتراضي)"
    }

    private fun showVersion() {
        lifecycleScope.launch {
            val v = Engine.version(this@SettingsActivity)
            val js = withContext(Dispatchers.IO) { JsRuntime.available(this@SettingsActivity) }
            val jsReason = withContext(Dispatchers.IO) { JsRuntime.reason(this@SettingsActivity) }
            val view = findViewById<TextView>(R.id.engineVersion)
            view.text =
                "نسخة yt-dlp: $v" +
                    "\nمحرك JavaScript: " +
                    (if (js) "متاح ✅" else "غير متاح ⚠️ — " + (jsReason ?: "سبب غير معروف")) +
                    "\nالتحديث مش بيحصل لوحده أبدًا. لو النسخة الجديدة مشتغلتش على جهازك، " +
                    "التطبيق بيرجّع القديمة تلقائيًا." +
                    (if (js) "" else "\n(دوس هنا للتفاصيل)")
            view.setOnClickListener {
                if (js) return@setOnClickListener
                val d = JsRuntime.detail(this@SettingsActivity) ?: "مفيش تفاصيل"
                androidx.appcompat.app.AlertDialog.Builder(this@SettingsActivity)
                    .setTitle("محرك JavaScript")
                    .setMessage(d)
                    .setPositiveButton("تمام") { dd, _ -> dd.dismiss() }
                    .show()
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_settings)

        showCookies()
        findViewById<View>(R.id.importBtn).setOnClickListener {
            pickCookies.launch(arrayOf("text/plain", "application/octet-stream", "application/json"))
        }
        findViewById<View>(R.id.loginBtn).setOnClickListener {
            loginForCookies.launch(Intent(this, LoginActivity::class.java))
        }
        findViewById<View>(R.id.helpBtn).setOnClickListener { showCookieHelp() }
        findViewById<View>(R.id.clearBtn).setOnClickListener {
            Cookies.clear(this)
            showCookies()
            Toast.makeText(this, "اتشالت", Toast.LENGTH_SHORT).show()
        }

        val maxSpinner = findViewById<Spinner>(R.id.maxSpinner)
        maxSpinner.adapter = ArrayAdapter(
            this, android.R.layout.simple_spinner_dropdown_item,
            listOf("1", "2", "3", "4", "5")
        )
        maxSpinner.setSelection(AppSettings.maxConcurrent(this) - 1)
        maxSpinner.onSelected { pos ->
            AppSettings.setMaxConcurrent(this, pos + 1)
            Downloader.schedule() // لو زوّدنا العدد، اللي في الانتظار يبدأ فورًا
        }

        val speedSpinner = findViewById<Spinner>(R.id.speedSpinner)
        speedSpinner.adapter = ArrayAdapter(
            this, android.R.layout.simple_spinner_dropdown_item, AppSettings.speedLabels
        )
        speedSpinner.setSelection(AppSettings.speedIndex(this))
        speedSpinner.onSelected { pos ->
            // الفلتر ده مهم: الـ listener بيتردّ أول مرة لوحده عند الرسم،
            // من غيره فتح شاشة الإعدادات كان بيعيد تشغيل التحميلات الشغالة
            if (pos != AppSettings.speedIndex(this)) {
                AppSettings.setSpeedIndex(this, pos)
                val n = Downloader.applySpeedLimitNow()
                Toast.makeText(
                    this,
                    if (n > 0) "الحد الجديد بيتطبّق على $n تحميل شغّال (بيكمّل من مكانه)"
                    else "الحد الجديد هيتطبّق على التحميلات الجاية",
                    Toast.LENGTH_LONG
                ).show()
            }
        }

        val themeSpinner = findViewById<Spinner>(R.id.themeSpinner)
        themeSpinner.adapter = ArrayAdapter(
            this, android.R.layout.simple_spinner_dropdown_item, AppSettings.themeLabels
        )
        themeSpinner.setSelection(AppSettings.theme(this))
        themeSpinner.onSelected { pos ->
            if (pos != AppSettings.theme(this)) {
                AppSettings.setTheme(this, pos)
                AppSettings.applyTheme(this)
            }
        }

        findViewById<Button>(R.id.folderBtn).setOnClickListener { pickFolder.launch(null) }
        findViewById<Button>(R.id.folderResetBtn).setOnClickListener {
            AppSettings.setSaveTree(this, null)
            showFolder()
        }
        showFolder()

        val cbWifi = findViewById<CheckBox>(R.id.cbWifi)
        cbWifi.isChecked = AppSettings.wifiOnly(this)
        cbWifi.setOnCheckedChangeListener { _, c ->
            AppSettings.setWifiOnly(this, c)
            Downloader.onNetChanged()
        }

        val cbRetry = findViewById<CheckBox>(R.id.cbRetry)
        cbRetry.isChecked = AppSettings.autoRetry(this)
        cbRetry.setOnCheckedChangeListener { _, c -> AppSettings.setAutoRetry(this, c) }

        showVersion()
        val updateBtn = findViewById<Button>(R.id.updateBtn)
        updateBtn.setOnClickListener {
            updateBtn.isEnabled = false
            updateBtn.text = "جاري التحديث..."
            lifecycleScope.launch {
                val msg = Engine.updateNow(this@SettingsActivity)
                Toast.makeText(this@SettingsActivity, msg, Toast.LENGTH_LONG).show()
                updateBtn.isEnabled = true
                updateBtn.text = "🔄 حدّث yt-dlp دلوقتي"
                showVersion()
            }
        }

        val cbCover = findViewById<CheckBox>(R.id.cbCover)
        cbCover.isChecked = AppSettings.embedCover(this)
        cbCover.setOnCheckedChangeListener { _, c -> AppSettings.setEmbedCover(this, c) }

        val cbMeta = findViewById<CheckBox>(R.id.cbMeta)
        cbMeta.isChecked = AppSettings.embedMeta(this)
        cbMeta.setOnCheckedChangeListener { _, c -> AppSettings.setEmbedMeta(this, c) }

        val cbLyrics = findViewById<CheckBox>(R.id.cbLyrics)
        cbLyrics.isChecked = AppSettings.lyrics(this)
        cbLyrics.setOnCheckedChangeListener { _, c -> AppSettings.setLyrics(this, c) }
    }
}
