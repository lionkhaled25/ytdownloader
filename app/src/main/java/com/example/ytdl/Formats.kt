package com.example.ytdl

import android.content.Context
import android.graphics.Typeface
import android.view.Gravity
import android.view.View
import android.widget.ArrayAdapter
import android.widget.LinearLayout
import android.widget.Spinner
import android.widget.TextView
import androidx.core.content.ContextCompat

object Formats {
    val types = listOf("فيديو", "صوت فقط")
    val videoLabels = listOf(
        "2160p (4K)", "1440p (2K)", "1080p (Full HD)", "720p (HD)", "480p", "360p (حجم صغير)", "144p (أصغر حجم)"
    )

    /** نفس ترتيب videoLabels بس مختصر للشرائح (pills) */
    val videoPills = listOf("2160p", "1440p", "1080p", "720p", "480p", "360p", "144p")

    /** رقم 1080p في القايمة اللي فوق */
    const val DEFAULT_VIDEO_INDEX = 2
    val codecLabels = listOf(
        "VP9 — حجم صغير وتوافق جيد (الافتراضي)",
        "AV1 — الأصغر حجمًا (ممكن يتقطّع على موبايلات ضعيفة)",
        "H.264 (MP4) — أقصى توافق، حجم أكبر"
    )
    val codecPills = listOf("VP9", "AV1", "H.264")
    val audioLabels = listOf(
        "MP3 - 320 kbps",
        "MP3 - 192 kbps",
        "MP3 - 128 kbps (حجم أصغر)",
        "M4A - الجودة الأصلية (بدون إعادة ضغط)"
    )
    val audioPills = listOf("MP3 320", "MP3 192", "MP3 128", "M4A")

    fun qualityLabel(video: Boolean, index: Int): String =
        (if (video) videoPills else audioPills).getOrElse(index) { "" }
}

fun Spinner.onSelected(block: (Int) -> Unit) {
    onItemSelectedListener = object : android.widget.AdapterView.OnItemSelectedListener {
        override fun onItemSelected(p: android.widget.AdapterView<*>?, v: View?, pos: Int, id: Long) {
            block(pos)
        }

        override fun onNothingSelected(p: android.widget.AdapterView<*>?) {}
    }
}

private fun Context.dp(v: Int): Int = (resources.displayMetrics.density * v).toInt()

/**
 * شريط اختيار النوع والجودة: سيجمنت (فيديو / صوت) + شرائح الجودة + سبينر الترميز.
 * بيشتغل بنفس واجهة FormatPicker القديمة (restore/save/isVideo/qualityIndex/codecIndex)
 * عشان الشاشات تستخدمه بدل السبينرات.
 */
class FormatBar(
    private val ctx: Context,
    private val typeVideo: TextView,
    private val typeAudio: TextView,
    private val qualityRow: LinearLayout,
    private val codecGroup: View,
    private val codec: Spinner
) {
    var isVideo: Boolean = true
        private set
    var qualityIndex: Int = Formats.DEFAULT_VIDEO_INDEX
        private set
    val codecIndex: Int get() = codec.selectedItemPosition

    init {
        codec.adapter = ArrayAdapter(ctx, android.R.layout.simple_spinner_dropdown_item, Formats.codecPills)
        typeVideo.setOnClickListener { if (!isVideo) setVideo(true) }
        typeAudio.setOnClickListener { if (!isVideo) setVideo(false) }
        apply()
    }

    fun restore(video: Boolean, qualityIdx: Int, codecIdx: Int) {
        isVideo = video
        val size = (if (video) Formats.videoPills else Formats.audioPills).size
        qualityIndex = qualityIdx.coerceIn(0, size - 1)
        codec.setSelection(codecIdx.coerceIn(0, Formats.codecPills.size - 1))
        apply()
    }

    fun save() = AppSettings.saveLast(ctx, isVideo, qualityIndex, codecIndex)

    private fun setVideo(v: Boolean) {
        isVideo = v
        qualityIndex = if (v) Formats.DEFAULT_VIDEO_INDEX else 0
        apply()
    }

    private fun apply() {
        // السيجمنت
        typeVideo.background = if (isVideo) ContextCompat.getDrawable(ctx, R.drawable.bg_seg_on) else null
        typeAudio.background = if (isVideo) null else ContextCompat.getDrawable(ctx, R.drawable.bg_seg_on)
        typeVideo.setTextColor(ContextCompat.getColor(ctx, if (isVideo) R.color.ui_text else R.color.ui_text2))
        typeAudio.setTextColor(ContextCompat.getColor(ctx, if (isVideo) R.color.ui_text2 else R.color.ui_text))
        typeVideo.setTypeface(null, if (isVideo) Typeface.BOLD else Typeface.NORMAL)
        typeAudio.setTypeface(null, if (isVideo) Typeface.NORMAL else Typeface.BOLD)

        codecGroup.visibility = if (isVideo) View.VISIBLE else View.GONE

        // شرائح الجودة
        qualityRow.removeAllViews()
        val labels = if (isVideo) Formats.videoPills else Formats.audioPills
        labels.forEachIndexed { i, label ->
            val tv = TextView(ctx)
            tv.text = label
            tv.textSize = 12f
            tv.gravity = Gravity.CENTER
            tv.setPadding(ctx.dp(12), ctx.dp(8), ctx.dp(12), ctx.dp(8))
            val lp = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
            if (i < labels.size - 1) lp.marginEnd = ctx.dp(8)
            tv.layoutParams = lp
            val sel = i == qualityIndex
            tv.background = ContextCompat.getDrawable(
                ctx, if (sel) R.drawable.bg_pill_on else R.drawable.bg_pill
            )
            tv.setTextColor(
                if (sel) android.graphics.Color.WHITE
                else ContextCompat.getColor(ctx, R.color.ui_text2)
            )
            tv.setTypeface(null, if (sel) Typeface.BOLD else Typeface.NORMAL)
            tv.setOnClickListener {
                if (qualityIndex != i) {
                    qualityIndex = i
                    apply()
                }
            }
            qualityRow.addView(tv)
        }
    }
}

/** بيربط 3 Spinners (النوع / الترميز / الجودة) ببعض - مستخدم في شاشة القوايم */
class FormatPicker(
    private val ctx: Context,
    private val type: Spinner,
    private val codecGroup: View,
    private val codec: Spinner,
    private val quality: Spinner
) {
    val isVideo: Boolean get() = type.selectedItemPosition == 0
    val qualityIndex: Int get() = quality.selectedItemPosition
    val codecIndex: Int get() = codec.selectedItemPosition

    private var currentVideo: Boolean? = null
    private var pendingQuality: Int? = null

    init {
        type.adapter = ArrayAdapter(ctx, android.R.layout.simple_spinner_dropdown_item, Formats.types)
        codec.adapter = ArrayAdapter(ctx, android.R.layout.simple_spinner_dropdown_item, Formats.codecLabels)
        setQualityList(true)
        type.onSelected { pos ->
            val v = pos == 0
            if (v != currentVideo) setQualityList(v)
        }
    }

    private fun setQualityList(video: Boolean) {
        currentVideo = video
        val list = if (video) Formats.videoLabels else Formats.audioLabels
        quality.adapter = ArrayAdapter(ctx, android.R.layout.simple_spinner_dropdown_item, list)
        val pending = pendingQuality
        pendingQuality = null
        when {
            pending != null && pending in list.indices -> quality.setSelection(pending)
            video -> quality.setSelection(Formats.DEFAULT_VIDEO_INDEX) // 1080p افتراضيًا
        }
        codecGroup.visibility = if (video) View.VISIBLE else View.GONE
    }

    /** بيرجّع آخر اختيار استخدمه المستخدم */
    fun restore(video: Boolean, qualityIdx: Int, codecIdx: Int) {
        codec.setSelection(codecIdx.coerceIn(0, Formats.codecLabels.size - 1))
        pendingQuality = qualityIdx
        val pos = if (video) 0 else 1
        if (type.selectedItemPosition != pos) {
            type.setSelection(pos) // الـ listener هيبني قايمة الجودة ويطبّق pendingQuality
        } else {
            setQualityList(video)
        }
    }

    fun save() {
        AppSettings.saveLast(ctx, isVideo, qualityIndex, codecIndex)
    }

    fun setEnabled(on: Boolean) {
        type.isEnabled = on
        codec.isEnabled = on
        quality.isEnabled = on
    }
}
