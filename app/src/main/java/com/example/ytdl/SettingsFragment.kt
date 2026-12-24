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
import androidx.fragment.app.Fragment
import androidx.core.content.ContextCompat

class SettingsFragment : Fragment(R.layout.activity_settings) {

    private val pickFolder =
        registerForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
            if (uri != null) {
                try {
                    requireContext().contentResolver.takePersistableUriPermission(
                        uri,
                        Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
                    )
                    AppSettings.setSaveTree(requireContext(), uri.toString())
                } catch (_: Exception) {
                    Toast.makeText(requireContext(), "مقدرتش أحفظ صلاحية الفولدر ده", Toast.LENGTH_LONG).show()
                }
                showFolder()
            }
        }

    private val pickCookies =
        registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
            if (uri == null) return@registerForActivityResult
            requireView().findViewById<TextView>(R.id.cookieStatus).text = "بنتحقق من الملف…"
            viewLifecycleOwner.lifecycleScope.launch {
                val imported = withContext(Dispatchers.IO) { Cookies.importFrom(requireContext(), uri) }
                if (!imported) {
                    Toast.makeText(
                        requireContext(),
                        "الملف مش ملف كوكيز صالح (لازم يكون cookies.txt فيه كوكيز يوتيوب)",
                        Toast.LENGTH_LONG
                    ).show()
                    showCookies()
                    return@launch
                }
                val check = withContext(Dispatchers.IO) { Cookies.validate(requireContext()) }
                val msg = when (check) {
                    Cookies.Check.OK -> "تمام ✅ الكوكيز شغالة"
                    Cookies.Check.BOT_CHECK -> "الملف اتقرا بس يوتيوب لسه بيرفض — جرّب ملف من حساب تاني"
                    Cookies.Check.NO_ENGINE -> "الملف اتسجل (محرك التحميل مش جاهز للتأكد)"
                    Cookies.Check.FAILED -> "الملف اتسجل بس مش اتأكدنا منه — جرّب تحميل"
                }
                Toast.makeText(requireContext(), msg, Toast.LENGTH_LONG).show()
                showCookies()
            }
        }

    private val loginForCookies =
        registerForActivityResult(ActivityResultContracts.StartActivityForResult()) {
            showCookies()
        }

    private fun showCookies() {
        val status = requireView().findViewById<TextView>(R.id.cookieStatus)
        val date = requireView().findViewById<TextView>(R.id.cookieDate)
        when (Cookies.state(requireContext())) {
            Cookies.State.NONE -> {
                status.text = "مش مستوردة — يوتيوب ممكن يرفض التحميل"
                status.setTextColor(ContextCompat.getColor(requireContext(), R.color.ui_text2))
                date.visibility = View.GONE
            }
            Cookies.State.OK -> {
                status.text = "شغالة ✅"
                status.setTextColor(ContextCompat.getColor(requireContext(), R.color.ui_text))
                val t = Cookies.lastCheck(requireContext())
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
                status.setTextColor(ContextCompat.getColor(requireContext(), R.color.ui_accent))
                val t = Cookies.lastCheck(requireContext())
                date.text = if (t > 0) "آخر مرة اشتغلت: " + java.text.SimpleDateFormat(
                    "d MMM yyyy", java.util.Locale("ar", "EG")
                ).format(java.util.Date(t)) else ""
                date.visibility = if (t > 0) View.VISIBLE else View.GONE
            }
        }
    }

    private fun showCookieHelp() {
        androidx.appcompat.app.AlertDialog.Builder(requireContext())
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
        val t = AppSettings.saveTree(requireContext())
        val name = t?.let { DocumentFile.fromTreeUri(requireContext(), Uri.parse(it))?.name }
        requireView().findViewById<TextView>(R.id.folderText).text =
            if (name != null) "فولدر الحفظ: $name" else "فولدر الحفظ: Downloads/YTDL (الافتراضي)"
    }

    private fun showVersion() {
        viewLifecycleOwner.lifecycleScope.launch {
            val v = Engine.version(requireContext())
            val js = withContext(Dispatchers.IO) { JsRuntime.available(requireContext()) }
            val jsReason = withContext(Dispatchers.IO) { JsRuntime.reason(requireContext()) }
            val view = requireView().findViewById<TextView>(R.id.engineVersion)
            view.text =
                "نسخة yt-dlp: $v" +
                    "\nمحرك JavaScript: " +
                    (if (js) "متاح ✅" else "غير متاح ⚠️ — " + (jsReason ?: "سبب غير معروف")) +
                    "\nالتحديث مش بيحصل لوحده أبدًا. لو النسخة الجديدة مشتغلتش على جهازك، " +
                    "التطبيق بيرجّع القديمة تلقائيًا." +
                    (if (js) "" else "\n(دوس هنا للتفاصيل)")
            view.setOnClickListener {
                if (js) return@setOnClickListener
                val d = JsRuntime.detail(requireContext()) ?: "مفيش تفاصيل"
                androidx.appcompat.app.AlertDialog.Builder(requireContext())
                    .setTitle("محرك JavaScript")
                    .setMessage(d)
                    .setPositiveButton("تمام") { dd, _ -> dd.dismiss() }
                    .show()
            }
        }
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)

        showCookies()
        requireView().findViewById<View>(R.id.importBtn).setOnClickListener {
            pickCookies.launch(arrayOf("text/plain", "application/octet-stream", "application/json"))
        }
        requireView().findViewById<View>(R.id.loginBtn).setOnClickListener {
            loginForCookies.launch(Intent(requireContext(), LoginActivity::class.java))
        }
        requireView().findViewById<View>(R.id.helpBtn).setOnClickListener { showCookieHelp() }
        requireView().findViewById<View>(R.id.clearBtn).setOnClickListener {
            Cookies.clear(requireContext())
            showCookies()
            Toast.makeText(requireContext(), "اتشالت", Toast.LENGTH_SHORT).show()
        }

        val maxSpinner = requireView().findViewById<Spinner>(R.id.maxSpinner)
        maxSpinner.adapter = ArrayAdapter(
            requireContext(), android.R.layout.simple_spinner_dropdown_item,
            listOf("1", "2", "3", "4", "5")
        )
        maxSpinner.setSelection(AppSettings.maxConcurrent(requireContext()) - 1)
        maxSpinner.onSelected { pos ->
            AppSettings.setMaxConcurrent(requireContext(), pos + 1)
            Downloader.schedule() // لو زوّدنا العدد، اللي في الانتظار يبدأ فورًا
        }

        val speedSpinner = requireView().findViewById<Spinner>(R.id.speedSpinner)
        speedSpinner.adapter = ArrayAdapter(
            requireContext(), android.R.layout.simple_spinner_dropdown_item, AppSettings.speedLabels
        )
        speedSpinner.setSelection(AppSettings.speedIndex(requireContext()))
        speedSpinner.onSelected { pos ->
            // الفلتر ده مهم: الـ listener بيتردّ أول مرة لوحده عند الرسم،
            // من غيره فتح شاشة الإعدادات كان بيعيد تشغيل التحميلات الشغالة
            if (pos != AppSettings.speedIndex(requireContext())) {
                AppSettings.setSpeedIndex(requireContext(), pos)
                val n = Downloader.applySpeedLimitNow()
                Toast.makeText(
                    requireContext(),
                    if (n > 0) "الحد الجديد بيتطبّق على $n تحميل شغّال (بيكمّل من مكانه)"
                    else "الحد الجديد هيتطبّق على التحميلات الجاية",
                    Toast.LENGTH_LONG
                ).show()
            }
        }

        val themeSpinner = requireView().findViewById<Spinner>(R.id.themeSpinner)
        themeSpinner.adapter = ArrayAdapter(
            requireContext(), android.R.layout.simple_spinner_dropdown_item, AppSettings.themeLabels
        )
        themeSpinner.setSelection(AppSettings.theme(requireContext()))
        themeSpinner.onSelected { pos ->
            if (pos != AppSettings.theme(requireContext())) {
                AppSettings.setTheme(requireContext(), pos)
                AppSettings.applyTheme(requireContext())
            }
        }

        requireView().findViewById<Button>(R.id.folderBtn).setOnClickListener { pickFolder.launch(null) }
        requireView().findViewById<Button>(R.id.folderResetBtn).setOnClickListener {
            AppSettings.setSaveTree(requireContext(), null)
            showFolder()
        }
        showFolder()

        val cbWifi = requireView().findViewById<CheckBox>(R.id.cbWifi)
        cbWifi.isChecked = AppSettings.wifiOnly(requireContext())
        cbWifi.setOnCheckedChangeListener { _, c ->
            AppSettings.setWifiOnly(requireContext(), c)
            Downloader.onNetChanged()
        }

        val cbRetry = requireView().findViewById<CheckBox>(R.id.cbRetry)
        cbRetry.isChecked = AppSettings.autoRetry(requireContext())
        cbRetry.setOnCheckedChangeListener { _, c -> AppSettings.setAutoRetry(requireContext(), c) }

        showVersion()
        val updateBtn = requireView().findViewById<Button>(R.id.updateBtn)
        updateBtn.setOnClickListener {
            updateBtn.isEnabled = false
            updateBtn.text = "جاري التحديث..."
            viewLifecycleOwner.lifecycleScope.launch {
                val msg = Engine.updateNow(requireContext())
                Toast.makeText(requireContext(), msg, Toast.LENGTH_LONG).show()
                updateBtn.isEnabled = true
                updateBtn.text = "🔄 حدّث yt-dlp دلوقتي"
                showVersion()
            }
        }

        val cbCover = requireView().findViewById<CheckBox>(R.id.cbCover)
        cbCover.isChecked = AppSettings.embedCover(requireContext())
        cbCover.setOnCheckedChangeListener { _, c -> AppSettings.setEmbedCover(requireContext(), c) }

        val cbMeta = requireView().findViewById<CheckBox>(R.id.cbMeta)
        cbMeta.isChecked = AppSettings.embedMeta(requireContext())
        cbMeta.setOnCheckedChangeListener { _, c -> AppSettings.setEmbedMeta(requireContext(), c) }

        val cbLyrics = requireView().findViewById<CheckBox>(R.id.cbLyrics)
        cbLyrics.isChecked = AppSettings.lyrics(requireContext())
        cbLyrics.setOnCheckedChangeListener { _, c -> AppSettings.setLyrics(requireContext(), c) }
    }
}
