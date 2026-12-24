package com.example.ytdl

import android.os.Bundle
import android.view.View
import android.view.ViewGroup
import android.widget.BaseAdapter
import android.widget.Button
import android.widget.ListView
import android.widget.ProgressBar
import android.widget.TextView
import androidx.appcompat.app.AlertDialog
import androidx.fragment.app.Fragment
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import kotlinx.coroutines.launch

class DownloadsFragment : Fragment(R.layout.activity_queue) {

    private lateinit var adapter: TaskAdapter
    private lateinit var emptyText: TextView

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)

        emptyText = view.findViewById(R.id.emptyText)
        val list = view.findViewById<ListView>(R.id.taskList)
        adapter = TaskAdapter(layoutInflater)
        list.adapter = adapter

        view.findViewById<Button>(R.id.pauseAllBtn).setOnClickListener { Downloader.pauseAll() }
        view.findViewById<Button>(R.id.resumeAllBtn).setOnClickListener { Downloader.resumeAll() }
        view.findViewById<Button>(R.id.clearBtn).setOnClickListener { Downloader.clearFinished() }
        view.findViewById<Button>(R.id.cancelAllBtn).setOnClickListener {
            AlertDialog.Builder(requireContext())
                .setTitle("إلغاء كل التحميلات؟")
                .setMessage("هيتمسح اللي شغّال واللي في الانتظار واللي متوقف.")
                .setPositiveButton("إلغاء الكل") { _, _ -> Downloader.cancelAll() }
                .setNegativeButton("رجوع", null)
                .show()
        }

        viewLifecycleOwner.lifecycleScope.launch {
            viewLifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                Downloader.tasks.collect {
                    adapter.submit(it)
                    emptyText.visibility = if (it.isEmpty()) View.VISIBLE else View.GONE
                }
            }
        }
    }
}
