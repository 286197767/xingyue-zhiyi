package com.xingyue.zhiyi

import android.os.Bundle
import android.view.View
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.LinearLayoutManager
import com.xingyue.zhiyi.data.RecordRepository
import com.xingyue.zhiyi.databinding.ActivityVocabularyBinding
import com.xingyue.zhiyi.ui.VocabularyAdapter
import kotlinx.coroutines.launch

class VocabularyActivity : AppCompatActivity() {

    private lateinit var binding: ActivityVocabularyBinding
    private val repository by lazy { RecordRepository(this) }
    private lateinit var adapter: VocabularyAdapter

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityVocabularyBinding.inflate(layoutInflater)
        setContentView(binding.root)

        setSupportActionBar(binding.toolbar)
        binding.toolbar.setNavigationOnClickListener { finish() }

        adapter = VocabularyAdapter(onLongPress = { item -> confirmDelete(item.id, item.word) })
        binding.rvVocabulary.layoutManager = LinearLayoutManager(this)
        binding.rvVocabulary.adapter = adapter
    }

    override fun onResume() {
        super.onResume()
        load()
    }

    private fun load() {
        lifecycleScope.launch {
            val list = repository.words()
            adapter.submit(list)
            binding.tvEmpty.visibility = if (list.isEmpty()) View.VISIBLE else View.GONE
        }
    }

    private fun confirmDelete(id: Long, word: String) {
        AlertDialog.Builder(this)
            .setMessage("把「$word」移出生词本？")
            .setNegativeButton(android.R.string.cancel, null)
            .setPositiveButton(R.string.action_delete) { _, _ ->
                lifecycleScope.launch {
                    repository.deleteWord(id)
                    load()
                }
            }
            .show()
    }
}
