package com.example.ytdl

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.view.View
import android.widget.ImageView
import android.widget.TextView
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.fragment.app.Fragment
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * شاشة واحدة للتبويبات الأربعة. الشريط تحت ثابت، واللي بيتغيّر هو المحتوى فوقه،
 * والرجوع من أي تبويب بيرجّع للرئيسية بدل ما يقفل التطبيق.
 */
class MainActivity : AppCompatActivity() {

    companion object {
        const val TAB_HOME = 0
        const val TAB_QUEUE = 1
        const val TAB_HISTORY = 2
        const val TAB_SETTINGS = 3
    }

    private var tab = TAB_HOME

    private val notifPermission =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        findViewById<View>(R.id.navHome).setOnClickListener { selectTab(TAB_HOME) }
        findViewById<View>(R.id.navQueue).setOnClickListener { selectTab(TAB_QUEUE) }
        findViewById<View>(R.id.navHistory).setOnClickListener { selectTab(TAB_HISTORY) }
        findViewById<View>(R.id.navSettings).setOnClickListener { selectTab(TAB_SETTINGS) }

        if (Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS)
            != PackageManager.PERMISSION_GRANTED
        ) {
            notifPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
        }

        if (savedInstanceState == null) {
            val wanted = intent?.getIntExtra("tab", TAB_HOME) ?: TAB_HOME
            selectTab(wanted, force = true)
        } else {
            tab = savedInstanceState.getInt("tab", TAB_HOME)
            syncNav()
        }

        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                if (tab != TAB_HOME) {
                    selectTab(TAB_HOME)
                } else {
                    isEnabled = false
                    onBackPressedDispatcher.onBackPressed()
                }
            }
        })

        updateEngine()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        selectTab(intent.getIntExtra("tab", TAB_HOME))
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putInt("tab", tab)
    }

    /** بيبدّل التبويب من غير ما يشيل الشريط، وبيحافظ على حالة كل تبويب */
    fun selectTab(t: Int, force: Boolean = false) {
        if (!force && t == tab) return
        val fm = supportFragmentManager
        val ft = fm.beginTransaction()
        fm.fragments.forEach { ft.hide(it) }
        val tag = tagOf(t)
        val existing = fm.findFragmentByTag(tag)
        if (existing == null) ft.add(R.id.content, newFragment(t), tag) else ft.show(existing)
        ft.commit()
        tab = t
        syncNav()
    }

    private fun tagOf(t: Int) = when (t) {
        TAB_QUEUE -> "queue"
        TAB_HISTORY -> "history"
        TAB_SETTINGS -> "settings"
        else -> "home"
    }

    private fun newFragment(t: Int): Fragment = when (t) {
        TAB_QUEUE -> DownloadsFragment()
        TAB_HISTORY -> HistoryFragment()
        TAB_SETTINGS -> SettingsFragment()
        else -> HomeFragment()
    }

    private fun syncNav() {
        val on = ContextCompat.getColor(this, R.color.ui_accent)
        val off = ContextCompat.getColor(this, R.color.ui_muted)
        fun paint(iconId: Int, labelId: Int, selected: Boolean) {
            val color = if (selected) on else off
            findViewById<ImageView>(iconId).setColorFilter(color)
            findViewById<TextView>(labelId).setTextColor(color)
        }
        paint(R.id.navHomeIcon, R.id.navHomeLabel, tab == TAB_HOME)
        paint(R.id.navQueueIcon, R.id.navQueueLabel, tab == TAB_QUEUE)
        paint(R.id.navHistoryIcon, R.id.navHistoryLabel, tab == TAB_HISTORY)
        paint(R.id.navSettingsIcon, R.id.navSettingsLabel, tab == TAB_SETTINGS)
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
                }
            }
            // مفيش تحديث تلقائي للمحرك: التحديث قرار المستخدم من الإعدادات بس
        }
    }
}
