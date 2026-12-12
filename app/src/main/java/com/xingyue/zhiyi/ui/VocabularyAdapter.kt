package com.xingyue.zhiyi.ui

import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import androidx.recyclerview.widget.RecyclerView
import com.xingyue.zhiyi.R
import com.xingyue.zhiyi.data.VocabularyItem
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class VocabularyAdapter(
    private val onLongPress: (VocabularyItem) -> Unit
) : RecyclerView.Adapter<VocabularyAdapter.VH>() {

    private val items = mutableListOf<VocabularyItem>()
    private val formatter = SimpleDateFormat("MM-dd HH:mm", Locale.getDefault())

    fun submit(list: List<VocabularyItem>) {
        items.clear()
        items.addAll(list)
        notifyDataSetChanged()
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): VH {
        val view = LayoutInflater.from(parent.context)
            .inflate(R.layout.item_vocabulary, parent, false)
        return VH(view)
    }

    override fun onBindViewHolder(holder: VH, position: Int) = holder.bind(items[position])

    override fun getItemCount(): Int = items.size

    inner class VH(itemView: View) : RecyclerView.ViewHolder(itemView) {
        private val tvWord: TextView = itemView.findViewById(R.id.tvWord)
        private val tvPhonetic: TextView = itemView.findViewById(R.id.tvPhonetic)
        private val tvMeaning: TextView = itemView.findViewById(R.id.tvMeaning)
        private val tvTime: TextView = itemView.findViewById(R.id.tvTime)

        fun bind(item: VocabularyItem) {
            tvWord.text = item.word
            tvPhonetic.text = item.phonetic
            tvPhonetic.visibility = if (item.phonetic.isBlank()) View.GONE else View.VISIBLE
            tvMeaning.text = item.meaning
            tvTime.text = formatter.format(Date(item.createdAt))

            itemView.setOnLongClickListener {
                onLongPress(item)
                true
            }
        }
    }
}
