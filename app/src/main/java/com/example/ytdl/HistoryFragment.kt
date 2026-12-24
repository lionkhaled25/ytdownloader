package com.example.ytdl

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.view.View
import android.view.ViewGroup
import android.widget.ArrayAdapter
import android.widget.ListView
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.fragment.app.Fragment
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class HistoryFragment : Fragment(R.layout.activity_history) {

    private lateinit var listView: ListView
    private lateinit var emptyText: TextView
    private lateinit var adapter: ArrayAdapter<HistoryItem>
    private val items = mutableListOf<HistoryItem>()
    private val fmt = SimpleDateFormat("yyyy/MM/dd  HH:mm", Locale.getDefault())

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)

        listView = view.findViewById(R.id.historyList)
        emptyText = view.findViewById(R.id.emptyText)

        adapter = object : ArrayAdapter<HistoryItem>(
            requireContext(), R.layout.item_history, R.id.hTitle, items
        ) {
            override fun getView(position: Int, convertView: View?, parent: ViewGroup): View {
                val v = super.getView(position, convertView, parent)
                val item = getItem(position)!!
                v.findViewById<TextView>(R.id.hTitle).text =
                    (if (item.isVideo) "🎬 " else "🎵 ") + item.name
                v.findViewById<TextView>(R.id.hSub).text = fmt.format(Date(item.time)) +
                    (if (item.size > 0) "  •  " + formatSize(item.size) else "")
                v.findViewById<View>(R.id.hDelete).setOnClickListener { confirmDelete(item) }
                return v
            }
        }
        listView.adapter = adapter
        listView.setOnItemClickListener { _, _, pos, _ -> openItem(items[pos]) }
        listView.setOnItemLongClickListener { _, _, pos, _ -> showMenu(items[pos]); true }
    }

    override fun onResume() {
        super.onResume()
        reload()
    }

    private fun exists(uri: Uri): Boolean = try {
        requireContext().contentResolver.openAssetFileDescriptor(uri, "r")?.use { true } ?: false
    } catch (_: Exception) {
        false
    }

    private fun reload() {
        viewLifecycleOwner.lifecycleScope.launch {
            val all = History.load(requireContext())
            // فحص وجود الملفات I/O على كل عنصر، فبيحصل في الخلفية عشان الشاشة متهنجش
            val alive = withContext(Dispatchers.IO) { all.filter { exists(Uri.parse(it.uri)) } }
            all.filter { it !in alive }.forEach { History.remove(requireContext(), it.uri) }
            items.clear()
            items.addAll(alive)
            adapter.notifyDataSetChanged()
            emptyText.visibility = if (items.isEmpty()) View.VISIBLE else View.GONE
        }
    }

    private fun openItem(item: HistoryItem) {
        try {
            startActivity(
                Intent(Intent.ACTION_VIEW)
                    .setDataAndType(Uri.parse(item.uri), item.mime)
                    .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            )
        } catch (_: Exception) {
            Toast.makeText(requireContext(), "مفيش تطبيق يقدر يفتح الملف ده", Toast.LENGTH_SHORT).show()
        }
    }

    private fun deleteFile(item: HistoryItem): Boolean {
        val uri = Uri.parse(item.uri)
        return try {
            val cr = requireContext().contentResolver
            if (android.provider.DocumentsContract.isDocumentUri(requireContext(), uri)) {
                android.provider.DocumentsContract.deleteDocument(cr, uri)
            } else {
                cr.delete(uri, null, null) > 0
            }
        } catch (_: Exception) {
            false
        }
    }

    private fun confirmDelete(item: HistoryItem) {
        AlertDialog.Builder(requireContext())
            .setTitle("مسح الملف؟")
            .setMessage(item.name)
            .setPositiveButton("مسح الملف من الموبايل") { _, _ ->
                if (deleteFile(item)) {
                    History.remove(requireContext(), item.uri)
                    reload()
                } else {
                    Toast.makeText(requireContext(), "مقدرتش أمسح الملف، امسحه من تطبيق الملفات", Toast.LENGTH_LONG).show()
                }
            }
            .setNeutralButton("من القايمة بس") { _, _ -> History.remove(requireContext(), item.uri); reload() }
            .setNegativeButton("رجوع", null)
            .show()
    }

    private fun showMenu(item: HistoryItem) {
        AlertDialog.Builder(requireContext())
            .setTitle(item.name)
            .setItems(arrayOf("فتح", "حذف من القائمة فقط", "حذف الملف من الموبايل")) { _, which ->
                when (which) {
                    0 -> openItem(item)
                    1 -> { History.remove(requireContext(), item.uri); reload() }
                    2 -> {
                        confirmDelete(item)
                    }
                }
            }
            .show()
    }
}
