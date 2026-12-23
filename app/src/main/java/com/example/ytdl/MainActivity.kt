package com.example.ytdl

import android.Manifest
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.view.View
import android.widget.EditText
import android.widget.ImageButton
import android.widget.LinearLayout
import android.widget.ListView
import android.widget.Spinner
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class MainActivity : AppCompatActivity() {

    private lateinit var urlInput: EditText
    private lateinit var summaryText: TextView
    private lateinit var emptyState: View
    private lateinit var taskAdapter: TaskAdapter
    private lateinit var picker: FormatBar

    private val notifPermission =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        val taskList = findViewById<ListView>(R.id.taskList)
        val header = layoutInflater.inflate(R.layout.header_main, taskList, false)
        taskList.addHeaderView(header, null, false)
        val adapter = TaskAdapter(layoutInflater)
        taskList.adapter = adapter
        taskAdapter = adapter

        urlInput = header.findViewById(R.id.urlInput)
        summaryText = header.findViewById(R.id.summaryText)
        emptyState = header.findViewById(R.id.emptyState)
        picker = FormatBar(
            this,
            header.findViewById(R.id.typeVideo),
            header.findViewById(R.id.typeAudio),
            header.findViewById(R.id.qualityRow),
            header.findViewById(R.id.codecGroup),
            header.findViewById<Spinner>(R.id.codecSpinner)
        )

        picker.restore(AppSettings.lastVideo(this), AppSettings.lastQuality(this), AppSettings.lastCodec(this))

        if (Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS)
            != PackageManager.PERMISSION_GRANTED
        ) {
            notifPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
        }

        header.findViewById<View>(R.id.addBtn).setOnClickListener { addDownload() }
        header.findViewById<View>(R.id.pasteBtn).setOnClickListener { pasteFromClipboard() }
        header.findViewById<View>(R.id.historyLink).setOnClickListener {
            startActivity(Intent(this, HistoryActivity::class.java))
        }

        findViewById<View>(R.id.navQueue).setOnClickListener {
            startActivity(Intent(this, QueueActivity::class.java))
        }
        findViewById<View>(R.id.navHistory).setOnClickListener {
            startActivity(Intent(this, HistoryActivity::class.java))
        }
        findViewById<View>(R.id.navSettings).setOnClickListener {
            startActivity(Intent(this, SettingsActivity::class.java))
        }
        findViewById<View>(R.id.navHome).setOnClickListener {
            taskList.smoothScrollToPosition(0)
        }
        findViewById<ImageButton>(R.id.playlistBtn).setOnClickListener {
            startActivity(Intent(this, PlaylistActivity::class.java))
        }
        findViewById<ImageButton>(R.id.settingsBtn).setOnClickListener {
            startActivity(Intent(this, SettingsActivity::class.java))
        }

        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                Downloader.tasks.collect { taskAdapter.submit(it); renderSummary(it) }
            }
        }

        updateEngine()
    }

    private fun pasteFromClipboard() {
        val cm = getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
        val text = cm?.primaryClip?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.coerceToText(this)
            ?.toString().orEmpty()
        val url = Regex("https?://\\S+").find(text)?.value
        if (url == null) {
            Toast.makeText(this, "مفيش رابط في الحافظة", Toast.LENGTH_SHORT).show()
            return
        }
        urlInput.setText(url)
        urlInput.setSelection(url.length)
    }

    override fun onResume() {
        super.onResume()
        // أي مهمة كانت مستنية إن التطبيق يتفتح (مثلًا الخدمة ما اشتغلتش من الخلفية) تبدأ دلوقتي
        Downloader.schedule()
    }

    private fun updateEngine() {
        lifecycleScope.launch {
            if (!App.engineReady && App.engineError == null) {
                Toast.makeText(this@MainActivity, "بنجهز محرك التحميل… لحظة", Toast.LENGTH_SHORT).show()
                var waited = 0
                while (!App.engineReady && App.engineError == null && waited < 40) {
                    kotlinx.coroutines.delay(500)
                    waited++
                }
            }
            // لو المحرك فشل يتجهز في بداية التطبيق (غالبًا مفيش نت أول تشغيل)، نحاول تاني ونوضح للمستخدم
            if (App.engineError != null) {
                Toast.makeText(
                    this@MainActivity,
                    "محرك التحميل مش جاهز — بنحاول تجهيزه، استنى لحظة",
                    Toast.LENGTH_LONG
                ).show()
                val ok = withContext(Dispatchers.IO) { App.initEngine(this@MainActivity) }
                if (!ok) {
                    Toast.makeText(
                        this@MainActivity,
                        "محرك التحميل محتاج نت أول تشغيل — وصّل النت وافتح التطبيق تاني",
                        Toast.LENGTH_LONG
                    ).show()
                    return@launch
                }
            }
            // مفيش تحديث تلقائي للمحرك: التحديث قرار المستخدم من الإعدادات بس
            // (التحديث الصامت هو اللي كسر التحميل قبل كده)
        }
    }

    private fun addDownload() {
        val url = Regex("https?://\\S+").find(urlInput.text.toString())?.value
        if (url == null) {
            Toast.makeText(this, "الصق رابط صحيح الأول", Toast.LENGTH_SHORT).show()
            return
        }
        // رابط قايمة تشغيل؟ نفتح شاشة القوايم
        if (url.contains("/playlist?")) {
            startActivity(Intent(this, PlaylistActivity::class.java).putExtra("url", url))
            return
        }
        picker.save()
        Downloader.enqueue(url, picker.isVideo, picker.qualityIndex, picker.codecIndex)
        urlInput.setText("")
        Toast.makeText(this, "تمت الإضافة ✅ — تابعها تحت", Toast.LENGTH_SHORT).show()
    }

    private fun renderSummary(list: List<Downloader.TaskUi>) {
        emptyState.visibility = if (list.isEmpty()) View.VISIBLE else View.GONE
        if (list.isEmpty()) {
            summaryText.text = ""
            return
        }
        val running = list.count { it.status == Downloader.Status.RUNNING }
        val queued = list.count { it.status == Downloader.Status.QUEUED }
        val paused = list.count { it.status == Downloader.Status.PAUSED }
        val done = list.count { it.status == Downloader.Status.DONE }
        val failed = list.count { it.status == Downloader.Status.FAILED }
        val parts = mutableListOf<String>()
        if (running > 0) parts.add("$running شغّال")
        if (queued > 0) parts.add("$queued في الانتظار")
        if (paused > 0) parts.add("$paused متوقف")
        if (done > 0) parts.add("$done تم")
        if (failed > 0) parts.add("$failed فشل")
        summaryText.text = parts.joinToString(" · ")
    }
}
