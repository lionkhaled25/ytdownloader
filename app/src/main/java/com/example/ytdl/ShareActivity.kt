package com.example.ytdl

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.view.View
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.Spinner
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import com.google.android.material.bottomsheet.BottomSheetBehavior
import com.google.android.material.bottomsheet.BottomSheetDialog
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * نافذة المشاركة: بتظهر فوق يوتيوب لما تعمل مشاركة للينك واختار التطبيق،
 * بنفس شكل التطبيق (أسود AMOLED، نفس الأحمر ونفس المسافات) وبتوريك اللينك
 * اللي جاي والجودة قبل ما تبدأ التحميل.
 */
class ShareActivity : AppCompatActivity() {

    private lateinit var picker: FormatBar
    private var knownTitle: String? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        // حد شارك ملف كوكيز (.txt) على التطبيق؟ نستورده وخلاص
        @Suppress("DEPRECATION")
        val streamUri: Uri? = intent?.getParcelableExtra(Intent.EXTRA_STREAM)
        if (streamUri != null) {
            importCookiesAndFinish(streamUri)
            return
        }

        val raw = intent?.getStringExtra(Intent.EXTRA_TEXT).orEmpty()
        val url = Regex("https?://\\S+").find(raw)?.value
        if (url == null) {
            Toast.makeText(this, "مفيش رابط في اللي اتشارك", Toast.LENGTH_SHORT).show()
            finish()
            return
        }
        // رابط قايمة تشغيل كاملة؟ نفتح شاشة القوايم على طول
        if (url.contains("/playlist?")) {
            startActivity(Intent(this, PlaylistActivity::class.java).putExtra("url", url))
            finish()
            return
        }
        showSheet(url)
    }

    private fun importCookiesAndFinish(uri: Uri) {
        lifecycleScope.launch {
            val ok = withContext(Dispatchers.IO) { Cookies.importFrom(this@ShareActivity, uri) }
            if (!ok) {
                Toast.makeText(this@ShareActivity, "الملف مش ملف كوكيز صالح", Toast.LENGTH_LONG).show()
                finish()
                return@launch
            }
            val check = withContext(Dispatchers.IO) { Cookies.validate(this@ShareActivity) }
            val msg = when (check) {
                Cookies.Check.OK -> "تم استيراد كوكيز يوتيوب وشغالة ✅"
                Cookies.Check.BOT_CHECK -> "الملف اتقرا بس يوتيوب لسه بيرفض — جرّب ملف من حساب تاني"
                Cookies.Check.NO_ENGINE -> "تم الاستيراد (محرك التحميل لسه مش جاهز للتأكد)"
                Cookies.Check.FAILED -> "تم الاستيراد بس مش اتأكدنا منه — جرّب تحميل"
            }
            Toast.makeText(this@ShareActivity, msg, Toast.LENGTH_LONG).show()
            finish()
        }
    }

    private fun showSheet(url: String) {
        val dialog = BottomSheetDialog(this, R.style.Theme_YTDL_Sheet)
        val v = layoutInflater.inflate(R.layout.sheet_download, null)
        dialog.setContentView(v)

        val titleView = v.findViewById<TextView>(R.id.sheetTitle)
        val authorView = v.findViewById<TextView>(R.id.sheetAuthor)
        val thumbView = v.findViewById<ImageView>(R.id.sheetThumb)

        // اللينك اللي جاي من يوتيوب بيظهر زي ما هو
        v.findViewById<TextView>(R.id.sheetLink).text = url
        titleView.text = "فيديو من يوتيوب"
        authorView.text = "بيتم جلب العنوان…"

        picker = FormatBar(
            this,
            v.findViewById(R.id.typeVideo),
            v.findViewById(R.id.typeAudio),
            v.findViewById(R.id.qualityRow),
            v.findViewById(R.id.codecGroup),
            v.findViewById<Spinner>(R.id.codecSpinner)
        )
        picker.restore(AppSettings.lastVideo(this), AppSettings.lastQuality(this), AppSettings.lastCodec(this))

        v.findViewById<View>(R.id.sheetDownload).setOnClickListener {
            picker.save()
            Downloader.enqueue(url, picker.isVideo, picker.qualityIndex, picker.codecIndex, title = knownTitle)
            Toast.makeText(this, "بدأ التحميل ✅ — التقدّم في الإشعارات", Toast.LENGTH_SHORT).show()
            dialog.dismiss()
        }
        v.findViewById<View>(R.id.sheetQueue).setOnClickListener {
            startActivity(Intent(this, MainActivity::class.java).putExtra("tab", MainActivity.TAB_QUEUE).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            dialog.dismiss()
        }
        v.findViewById<ImageButton>(R.id.sheetClose).setOnClickListener { dialog.dismiss() }
        // لينك فيديو جوه قايمة تشغيل: نعرض زرار تحميل القايمة كلها
        if (url.contains("list=")) {
            val plBtn = v.findViewById<View>(R.id.sheetPlaylist)
            plBtn.visibility = View.VISIBLE
            plBtn.setOnClickListener {
                startActivity(
                    Intent(this, PlaylistActivity::class.java)
                        .putExtra("url", url)
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                )
                dialog.dismiss()
            }
        }

        dialog.setOnDismissListener { finish() }
        dialog.behavior.state = BottomSheetBehavior.STATE_EXPANDED
        dialog.behavior.skipCollapsed = true
        dialog.show()

        // العنوان والصورة بيظهروا لما يجهزوا
        lifecycleScope.launch {
            val info = withContext(Dispatchers.IO) { OEmbed.fetch(url) } ?: run {
                authorView.text = "اضغط تحميل وخلاص"
                return@launch
            }
            knownTitle = info.title
            titleView.text = info.title
            authorView.text = info.author
            info.thumb?.let { thumbView.setImageBitmap(it) }
        }
    }
}
