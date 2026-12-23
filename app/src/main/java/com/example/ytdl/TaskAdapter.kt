package com.example.ytdl

import android.view.View
import android.view.ViewGroup
import android.widget.BaseAdapter
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.ProgressBar
import android.widget.TextView

class TaskAdapter(private val inflater: android.view.LayoutInflater) : BaseAdapter() {
    private var items: List<Downloader.TaskUi> = emptyList()

    fun submit(l: List<Downloader.TaskUi>) {
        items = l
        notifyDataSetChanged()
    }

    override fun getCount(): Int = items.size
    override fun getItem(position: Int): Any = items[position]
    override fun getItemId(position: Int): Long = items[position].id

    override fun getView(position: Int, convertView: View?, parent: ViewGroup): View {
        val v = convertView ?: inflater.inflate(R.layout.item_task, parent, false)
        val t = items[position]

        v.findViewById<TextView>(R.id.taskThumb).text = if (t.isVideo) "🎬" else "🎵"
        v.findViewById<TextView>(R.id.taskTitle).text = t.title

        // سطر فرعي: النوع · الجودة · الحجم
        val sub = StringBuilder(if (t.isVideo) "فيديو" else "صوت")
        val q = Formats.qualityLabel(t.isVideo, t.quality)
        if (q.isNotEmpty()) sub.append(" · ").append(q)
        if (t.totalBytes > 0) sub.append(" · ").append(formatSize(t.totalBytes))
        v.findViewById<TextView>(R.id.taskSub).text = sub

        val pct = v.findViewById<TextView>(R.id.taskPct)
        pct.text = if (t.status == Downloader.Status.RUNNING || t.status == Downloader.Status.PAUSED)
            "${t.percent}%" else ""

        val bar = v.findViewById<ProgressBar>(R.id.taskBar)
        bar.isIndeterminate = t.status == Downloader.Status.RUNNING && t.percent <= 0
        bar.progress = t.percent

        val info = v.findViewById<TextView>(R.id.taskInfo)
        info.text = when (t.status) {
            Downloader.Status.QUEUED -> "⏳ في الانتظار"
            Downloader.Status.RUNNING ->
                if (t.stopping) t.message
                else {
                    val speed = if (t.speedBps > 0) formatSize(t.speedBps) + "/ث" else ""
                    val eta = if (t.eta.isNotEmpty() && t.eta != "--:--") "باقي " + t.eta else ""
                    listOf(speed, eta).filter { it.isNotEmpty() }.joinToString(" · ")
                        .ifEmpty { t.message }
                }
            Downloader.Status.PAUSED -> "متوقف مؤقتًا"
            Downloader.Status.DONE -> t.message
            Downloader.Status.FAILED -> t.message
        }

        val pauseBtn = v.findViewById<ImageButton>(R.id.pauseBtn)
        val cancelBtn = v.findViewById<ImageButton>(R.id.cancelBtn)
        pauseBtn.visibility = View.VISIBLE

        when (t.status) {
            Downloader.Status.RUNNING -> {
                pauseBtn.setImageResource(R.drawable.ic_pause)
                pauseBtn.isEnabled = !t.stopping
                pauseBtn.setOnClickListener { Downloader.pause(t.id) }
                cancelBtn.setImageResource(R.drawable.ic_close)
                cancelBtn.setOnClickListener { Downloader.cancel(t.id) }
            }
            Downloader.Status.QUEUED -> {
                pauseBtn.setImageResource(R.drawable.ic_pause)
                pauseBtn.isEnabled = true
                pauseBtn.setOnClickListener { Downloader.pause(t.id) }
                cancelBtn.setImageResource(R.drawable.ic_close)
                cancelBtn.setOnClickListener { Downloader.cancel(t.id) }
            }
            Downloader.Status.PAUSED -> {
                pauseBtn.setImageResource(R.drawable.ic_play)
                pauseBtn.isEnabled = true
                pauseBtn.setOnClickListener { Downloader.resume(t.id) }
                cancelBtn.setImageResource(R.drawable.ic_close)
                cancelBtn.setOnClickListener { Downloader.cancel(t.id) }
            }
            Downloader.Status.DONE -> {
                pauseBtn.visibility = View.GONE
                cancelBtn.setImageResource(R.drawable.ic_close)
                cancelBtn.setOnClickListener { Downloader.remove(t.id) }
            }
            Downloader.Status.FAILED -> {
                pauseBtn.setImageResource(R.drawable.ic_refresh)
                pauseBtn.isEnabled = true
                pauseBtn.setOnClickListener { Downloader.retry(t.id) }
                cancelBtn.setImageResource(R.drawable.ic_close)
                cancelBtn.setOnClickListener { Downloader.remove(t.id) }
            }
        }
        return v
    }
}
