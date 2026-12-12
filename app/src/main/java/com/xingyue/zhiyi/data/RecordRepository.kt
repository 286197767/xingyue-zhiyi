package com.xingyue.zhiyi.data

import android.content.Context
import com.xingyue.zhiyi.dict.WordEntry
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * 数据访问的统一入口。所有数据库操作都切到 IO 线程，
 * 调用方（Service / Activity）直接 suspend 调用即可，不用关心线程。
 */
class RecordRepository(context: Context) {

    private val db = AppDatabase.get(context)

    // ---------- 历史 ----------

    suspend fun addHistory(source: String, translated: String, kind: QueryKind) =
        withContext(Dispatchers.IO) {
            db.insertHistory(source, translated, kind.name)
        }

    suspend fun history(): List<HistoryItem> = withContext(Dispatchers.IO) {
        db.queryHistory()
    }

    suspend fun deleteHistory(id: Long) = withContext(Dispatchers.IO) {
        db.deleteHistory(id)
    }

    suspend fun clearHistory() = withContext(Dispatchers.IO) {
        db.clearHistory()
    }

    // ---------- 生词本 ----------

    /** @return false 表示已存在 */
    suspend fun addWord(entry: WordEntry): Boolean = withContext(Dispatchers.IO) {
        db.insertWord(entry.word, entry.primaryMeaning, entry.phonetic)
    }

    suspend fun words(): List<VocabularyItem> = withContext(Dispatchers.IO) {
        db.queryWords()
    }

    suspend fun deleteWord(id: Long) = withContext(Dispatchers.IO) {
        db.deleteWord(id)
    }
}

/** 查询类型，历史里用来分类展示 */
enum class QueryKind {
    /** 整屏翻译 */
    FULL_SCREEN,

    /** 框选翻译 */
    REGION,

    /** 单词查询 */
    WORD
}
