package com.example.ytdl

import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.view.View
import android.widget.EditText
import android.widget.ImageButton
import android.widget.ListView
import android.widget.Spinner
import android.widget.TextView
import android.widget.Toast
import androidx.fragment.app.Fragment
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import kotlinx.coroutines.launch

/** تبويب الرئيسية: الصق الرابط واختار الجودة، وتحتيه التحميلات الجارية */
class HomeFragment : Fragment(R.layout.fragment_home) {

    private lateinit var urlInput: EditText
    private lateinit var summaryText: TextView
    private lateinit var emptyState: View
    private lateinit var taskAdapter: TaskAdapter
    private lateinit var picker: FormatBar

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)

        val taskList = view.findViewById<ListView>(R.id.taskList)
        val header = layoutInflater.inflate(R.layout.header_main, taskList, false)
        taskList.addHeaderView(header, null, false)
        val adapter = TaskAdapter(layoutInflater)
        taskList.adapter = adapter
        taskAdapter = adapter

        urlInput = header.findViewById(R.id.urlInput)
        summaryText = header.findViewById(R.id.summaryText)
        emptyState = header.findViewById(R.id.emptyState)
        picker = FormatBar(
            requireContext(),
            header.findViewById(R.id.typeVideo),
            header.findViewById(R.id.typeAudio),
            header.findViewById(R.id.qualityRow),
            header.findViewById(R.id.codecGroup),
            header.findViewById<Spinner>(R.id.codecSpinner)
        )
        picker.restore(
            AppSettings.lastVideo(requireContext()),
            AppSettings.lastQuality(requireContext()),
            AppSettings.lastCodec(requireContext())
        )

        header.findViewById<View>(R.id.addBtn).setOnClickListener { addDownload() }
        header.findViewById<View>(R.id.pasteBtn).setOnClickListener { pasteFromClipboard() }
        header.findViewById<View>(R.id.historyLink).setOnClickListener {
            (activity as? MainActivity)?.selectTab(MainActivity.TAB_HISTORY)
        }
        header.findViewById<ImageButton>(R.id.playlistBtn).setOnClickListener {
            startActivity(Intent(requireContext(), PlaylistActivity::class.java))
        }
        header.findViewById<ImageButton>(R.id.settingsBtn).setOnClickListener {
            (activity as? MainActivity)?.selectTab(MainActivity.TAB_SETTINGS)
        }

        viewLifecycleOwner.lifecycleScope.launch {
            viewLifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                Downloader.tasks.collect { taskAdapter.submit(it); renderSummary(it) }
            }
        }
    }

    private fun pasteFromClipboard() {
        val cm = requireContext().getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
        val text = cm?.primaryClip?.takeIf { it.itemCount > 0 }?.getItemAt(0)
            ?.coerceToText(requireContext())?.toString().orEmpty()
        val url = Regex("https?://\\S+").find(text)?.value
        if (url == null) {
            Toast.makeText(requireContext(), "مفيش رابط في الحافظة", Toast.LENGTH_SHORT).show()
            return
        }
        urlInput.setText(url)
        urlInput.setSelection(url.length)
    }

    private fun addDownload() {
        val url = Regex("https?://\\S+").find(urlInput.text.toString())?.value
        if (url == null) {
            Toast.makeText(requireContext(), "الصق رابط صحيح الأول", Toast.LENGTH_SHORT).show()
            return
        }
        if (url.contains("/playlist?")) {
            startActivity(Intent(requireContext(), PlaylistActivity::class.java).putExtra("url", url))
            return
        }
        picker.save()
        Downloader.enqueue(url, picker.isVideo, picker.qualityIndex, picker.codecIndex)
        urlInput.setText("")
        Toast.makeText(requireContext(), "تمت الإضافة ✅ — تابعها تحت", Toast.LENGTH_SHORT).show()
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
