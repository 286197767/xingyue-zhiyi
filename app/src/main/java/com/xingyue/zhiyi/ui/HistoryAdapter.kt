package com.xingyue.zhiyi.ui

import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import androidx.recyclerview.widget.RecyclerView
import com.xingyue.zhiyi.R
import com.xingyue.zhiyi.data.HistoryItem
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class HistoryAdapter(
    private val onLongPress: (HistoryItem) -> Unit
) : RecyclerView.Adapter<HistoryAdapter.VH>() {

    private val items = mutableListOf<HistoryItem>()
    private val formatter = SimpleDateFormat("MM-dd HH:mm", Locale.getDefault())

    fun submit(list: List<HistoryItem>) {
        items.clear()
        items.addAll(list)
        notifyDataSetChanged()
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): VH {
        val view = LayoutInflater.from(parent.context)
            .inflate(R.layout.item_history, parent, false)
        return VH(view)
    }

    override fun onBindViewHolder(holder: VH, position: Int) = holder.bind(items[position])

    override fun getItemCount(): Int = items.size

    inner class VH(itemView: View) : RecyclerView.ViewHolder(itemView) {
        private val tvSource: TextView = itemView.findViewById(R.id.tvSource)
        private val tvTranslated: TextView = itemView.findViewById(R.id.tvTranslated)
        private val tvMeta: TextView = itemView.findViewById(R.id.tvMeta)

        fun bind(item: HistoryItem) {
            tvSource.text = item.source
            tvTranslated.text = item.translated
            tvMeta.text = "${kindLabel(item.kind)} · ${formatter.format(Date(item.createdAt))}"

            itemView.setOnLongClickListener {
                onLongPress(item)
                true
            }
        }

        private fun kindLabel(kind: String): String = when (kind) {
            "REGION" -> "框选"
            "WORD" -> "单词"
            else -> "整屏"
        }
    }
}
